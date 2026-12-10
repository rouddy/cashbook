//! 월별 요약: 이번 달 지출/예정/평균 비교, 카테고리·결제수단·구성원별 합계, 지출계획 대비 월잔액.
//!
//! 스프레드시트의 월 시트 요약과 같은 기준을 쓴다.
//! - 소비(spending) = 지출 카테고리(와 미분류) 합계
//! - 장부 이체는 소비·수입이 아니다. 장부를 정한 요약에서는 보낸 이체·받은 이체로 따로 모으고,
//!   전체 장부 합계에서는 장부 사이에서만 오가는 돈이라 넣지 않는다
//! - 월잔액 = 수입(정기수익·기타수익) + 받은 이체 − 소비 − 보낸 이체 − 배분(저축 등)
//! - 구성원 용돈(송화 용돈)은 월잔액에서 빼지 않고 구성원 표시 지출과 비교만 한다

use std::collections::{BTreeMap, HashMap};

use async_graphql::SimpleObject;
use chrono::{Datelike, NaiveDate};

use super::dates::YearMonth;
use crate::entity::{
    category,
    enums::{CategoryKind, PlanItemKind, TxStatus},
    payment_method, plan_item, transaction,
};

pub const UNCATEGORIZED: &str = "미분류";

/// 거래가 월 합계에서 어디에 속하는지.
#[derive(Copy, Clone, Debug, PartialEq, Eq)]
pub enum Flow {
    Spending { fixed: bool },
    Income,
    /// 다른 장부에서 받은 이체
    TransferIn,
    /// 다른 장부로 보낸 이체
    TransferOut,
    /// 전체 장부 합계에서의 장부 이체 (장부 사이에서만 오가므로 어느 합계에도 넣지 않는다)
    Internal,
}

/// `ledger_id` 장부(None이면 전체 장부) 기준으로 거래를 나눈다.
pub fn classify(tx: &transaction::Model, categories: &HashMap<i32, category::Model>, ledger_id: Option<i32>) -> Flow {
    if let Some(to) = tx.transfer_ledger_id {
        return match ledger_id {
            Some(l) if l == to => Flow::TransferIn,
            Some(l) if l == tx.ledger_id => Flow::TransferOut,
            _ => Flow::Internal,
        };
    }
    match tx.category_id.and_then(|id| categories.get(&id)) {
        Some(c) if c.kind == CategoryKind::Income => Flow::Income,
        Some(c) => Flow::Spending { fixed: c.is_fixed },
        None => Flow::Spending { fixed: false },
    }
}

/// 돈이 나간 방향 기준 금액 (지출 +, 수입 −). 결제수단 사용액·카드 청구액에 쓴다.
/// 장부 이체는 결제가 아니므로 0.
pub fn outflow(tx: &transaction::Model, categories: &HashMap<i32, category::Model>) -> i64 {
    match classify(tx, categories, None) {
        Flow::Income => -tx.amount,
        Flow::Internal | Flow::TransferIn | Flow::TransferOut => 0,
        Flow::Spending { .. } => tx.amount,
    }
}

/// 사람·AI가 읽는 거래 한 건의 성격. 합계 계산은 [`classify`]를 쓰고, 이것은 표시용이다.
#[derive(Copy, Clone, Debug, PartialEq, Eq)]
pub enum TxKind {
    /// 지출 카테고리(와 미분류)의 + 금액
    Spending,
    /// 카드 결제의 − 금액: 결제 취소·환불
    Refund,
    /// 카드가 아닌 결제수단(현금·계좌이체 등, 결제수단 없음 포함)의 − 금액:
    /// 다른 사람 몫을 대신 내거나 회사 물건을 사고 돌려받은 돈
    Reimbursement,
    Income,
    TransferIn,
    TransferOut,
    /// 장부를 정하지 않은 조회의 장부 이체
    Transfer,
}

impl TxKind {
    pub fn label(self) -> &'static str {
        match self {
            TxKind::Spending => "지출",
            TxKind::Refund => "환불",
            TxKind::Reimbursement => "정산",
            TxKind::Income => "수입",
            TxKind::TransferIn => "받은 이체",
            TxKind::TransferOut => "보낸 이체",
            TxKind::Transfer => "장부 이체",
        }
    }
}

/// 지출 카테고리의 − 금액은 계산에서는 모두 소비를 줄이지만(카드는 실적도), 카드면 환불, 카드가 아니면 정산으로 본다.
pub fn tx_kind(
    tx: &transaction::Model,
    categories: &HashMap<i32, category::Model>,
    payment_methods: &HashMap<i32, payment_method::Model>,
    ledger_id: Option<i32>,
) -> TxKind {
    match classify(tx, categories, ledger_id) {
        Flow::TransferIn => TxKind::TransferIn,
        Flow::TransferOut => TxKind::TransferOut,
        Flow::Internal => TxKind::Transfer,
        Flow::Income => TxKind::Income,
        Flow::Spending { .. } if tx.amount >= 0 => TxKind::Spending,
        Flow::Spending { .. } => match tx.payment_method_id.and_then(|id| payment_methods.get(&id)) {
            Some(pm) if pm.kind.is_card() => TxKind::Refund,
            _ => TxKind::Reimbursement,
        },
    }
}

#[derive(SimpleObject, Clone, Debug, PartialEq)]
pub struct CategorySummary {
    pub category_id: Option<i32>,
    pub ledger_id: Option<i32>,
    pub name: String,
    pub kind: CategoryKind,
    pub is_fixed: bool,
    pub confirmed: i64,
    pub planned: i64,
    pub count: i32,
    /// 비교 기간 월평균 (확정 기준)
    pub average: f64,
    pub budget: Option<i64>,
}

#[derive(SimpleObject, Clone, Debug, PartialEq)]
pub struct PaymentMethodSummary {
    pub payment_method_id: Option<i32>,
    pub name: String,
    pub confirmed: i64,
    pub planned: i64,
    pub count: i32,
}

/// 상대 장부·방향별 장부 이체 합계
#[derive(SimpleObject, Clone, Debug, PartialEq)]
pub struct TransferSummary {
    /// 상대 장부 (받은 이체면 보낸 장부, 보낸 이체면 받은 장부)
    pub ledger_id: i32,
    /// 받은 이체인지 (아니면 보낸 이체)
    pub incoming: bool,
    pub confirmed: i64,
    pub planned: i64,
    pub count: i32,
}

#[derive(SimpleObject, Clone, Debug, PartialEq)]
pub struct MemberSummary {
    pub member: String,
    /// 구성원 표시 지출 (확정)
    pub spending: i64,
    pub planned: i64,
    /// 지출계획의 구성원 용돈
    pub allowance: Option<i64>,
    pub remaining: Option<i64>,
}

#[derive(SimpleObject, Clone, Debug, PartialEq)]
pub struct DailyPoint {
    pub day: i32,
    pub date: NaiveDate,
    pub spending: i64,
    pub cumulative: i64,
    /// 예정 포함 누적
    pub projected_cumulative: i64,
    /// 비교 기간의 같은 날짜까지 평균 누적
    pub average_cumulative: f64,
}

#[derive(SimpleObject, Clone, Copy, Debug, Default, PartialEq)]
pub struct DailyAmounts {
    pub spending: i64,
    pub planned: i64,
    /// 비교 기간의 같은 날짜 확정 소비 합계 (평균으로 나누기 전).
    pub comparison_spending: i64,
}

#[derive(SimpleObject, Clone, Debug, PartialEq)]
pub struct DailyCategorySpending {
    pub category_id: Option<i32>,
    pub days: Vec<DailyAmounts>,
}

#[derive(SimpleObject, Clone, Debug, PartialEq)]
pub struct CategorySpending {
    pub category_id: Option<i32>,
    pub spending: i64,
}

#[derive(SimpleObject, Clone, Debug, PartialEq)]
pub struct MonthPoint {
    pub month: YearMonth,
    pub spending: i64,
    pub planned_spending: i64,
    pub income: i64,
    pub fixed_spending: i64,
    /// 지출 카테고리와 미분류의 월별 확정 순소비
    pub category_spending: Vec<CategorySpending>,
    /// 지출 카테고리와 미분류의 월별 예정 순소비
    pub planned_category_spending: Vec<CategorySpending>,
}

#[derive(SimpleObject, Clone, Debug, PartialEq)]
pub struct PlanSummary {
    /// 배분 합계 (저축 등)
    pub allocations: i64,
    pub member_allowances: i64,
    pub items: Vec<plan_item::Model>,
}

#[derive(SimpleObject, Clone, Debug, PartialEq)]
pub struct MonthlySummary {
    pub month: YearMonth,
    pub ledger_id: Option<i32>,
    pub average_months: i32,
    /// 평균 계산에 실제로 쓴 달 수 (거래가 있는 달만)
    pub average_months_used: i32,
    /// 이번 달 확정 소비
    pub spending: i64,
    /// 이번 달 남은 예정 소비
    pub planned_spending: i64,
    pub fixed_spending: i64,
    pub variable_spending: i64,
    /// 수입 카테고리 합계 (확정)
    pub income: i64,
    pub planned_income: i64,
    /// 다른 장부에서 받은 이체 (확정, 장부를 정했을 때만)
    pub transfer_in: i64,
    pub planned_transfer_in: i64,
    /// 다른 장부로 보낸 이체 (확정, 장부를 정했을 때만)
    pub transfer_out: i64,
    pub planned_transfer_out: i64,
    pub average_spending: f64,
    pub average_fixed_spending: f64,
    pub average_variable_spending: f64,
    pub budget_total: Option<i64>,
    pub plan: Option<PlanSummary>,
    /// 월잔액 = 수입 + 받은 이체 − 소비 − 보낸 이체 − 배분 (확정 거래 기준)
    pub balance: Option<i64>,
    /// 예정 거래까지 반영한 월잔액
    pub projected_balance: Option<i64>,
    pub categories: Vec<CategorySummary>,
    pub payment_methods: Vec<PaymentMethodSummary>,
    /// 장부 이체 (상대 장부별, 장부를 정했을 때만)
    pub transfers: Vec<TransferSummary>,
    pub members: Vec<MemberSummary>,
    pub daily: Vec<DailyPoint>,
    pub daily_by_category: Vec<DailyCategorySpending>,
    pub history: Vec<MonthPoint>,
}

pub struct SummaryContext<'a> {
    pub categories: &'a HashMap<i32, category::Model>,
    pub payment_methods: &'a HashMap<i32, payment_method::Model>,
    pub ledger_id: Option<i32>,
    /// `ledger_id`가 있을 때 그 장부의 계획 항목
    pub plan_items: &'a [plan_item::Model],
}

#[derive(Default, Clone, Copy)]
struct Totals {
    spending: i64,
    fixed: i64,
    income: i64,
    transfer_in: i64,
    transfer_out: i64,
}

impl Totals {
    fn add(&mut self, flow: Flow, amount: i64) {
        match flow {
            Flow::Spending { fixed } => {
                self.spending += amount;
                if fixed {
                    self.fixed += amount;
                }
            }
            Flow::Income => self.income += amount,
            Flow::TransferIn => self.transfer_in += amount,
            Flow::TransferOut => self.transfer_out += amount,
            Flow::Internal => {}
        }
    }

    /// 월잔액에 더해지는 몫 (배분 빼기 전)
    fn net(&self) -> i64 {
        self.income + self.transfer_in - self.spending - self.transfer_out
    }
}

/// 이번 달 요약을 계산한다.
/// `txs`: 장부 범위로 걸러진(그 장부의 거래와 그 장부로 받은 이체), `month - max(average_months, history_months)`부터
/// `month` 말일까지의 거래.
pub fn monthly_summary(
    ctx: &SummaryContext,
    month: YearMonth,
    average_months: u32,
    history_months: u32,
    txs: &[transaction::Model],
) -> MonthlySummary {
    let mut confirmed: BTreeMap<YearMonth, Totals> = BTreeMap::new();
    let mut planned: BTreeMap<YearMonth, Totals> = BTreeMap::new();
    let mut active_months: BTreeMap<YearMonth, bool> = BTreeMap::new();
    // 월 → 카테고리별 (확정, 예정) 합계
    let mut cat_month: HashMap<YearMonth, BTreeMap<Option<i32>, (i64, i64)>> = HashMap::new();
    let mut daily_by_category: BTreeMap<Option<i32>, Vec<DailyAmounts>> = BTreeMap::new();
    let day_count = month.days() as usize;
    let comparison_start = month.add_months(-(average_months as i32));
    let mut cur_categories: HashMap<Option<i32>, (i64, i64, i32)> = HashMap::new();
    let mut cur_methods: HashMap<Option<i32>, (i64, i64, i32)> = HashMap::new();
    // (상대 장부, 받은 이체인지) → (확정, 예정, 건수)
    let mut cur_transfers: BTreeMap<(i32, bool), (i64, i64, i32)> = BTreeMap::new();
    let mut cur_members: BTreeMap<String, (i64, i64)> = BTreeMap::new();

    for tx in txs {
        if tx.status == TxStatus::Skipped {
            continue;
        }
        let ym = YearMonth::of(tx.date);
        let flow = classify(tx, ctx.categories, ctx.ledger_id);
        let is_confirmed = tx.status == TxStatus::Confirmed;
        let is_transfer = tx.transfer_ledger_id.is_some();
        if is_confirmed {
            confirmed.entry(ym).or_default().add(flow, tx.amount);
            active_months.insert(ym, true);
        } else {
            planned.entry(ym).or_default().add(flow, tx.amount);
        }
        if !is_transfer {
            let amounts = cat_month.entry(ym).or_default().entry(tx.category_id).or_default();
            if is_confirmed {
                amounts.0 += tx.amount;
            } else {
                amounts.1 += tx.amount;
            }
        }
        let day_index = tx.date.day0() as usize;
        if matches!(flow, Flow::Spending { .. })
            && day_index < day_count
            && (ym == month || (is_confirmed && (comparison_start..month).contains(&ym)))
        {
            let days = daily_by_category.entry(tx.category_id).or_insert_with(|| vec![DailyAmounts::default(); day_count]);
            let day = &mut days[day_index];
            if ym != month {
                day.comparison_spending += tx.amount;
            } else if is_confirmed {
                day.spending += tx.amount;
            } else {
                day.planned += tx.amount;
            }
        }
        if ym != month {
            continue;
        }
        if is_transfer {
            let key = match flow {
                Flow::TransferIn => (tx.ledger_id, true),
                Flow::TransferOut => (tx.transfer_ledger_id.unwrap_or_default(), false),
                _ => continue,
            };
            let t = cur_transfers.entry(key).or_default();
            if is_confirmed {
                t.0 += tx.amount;
            } else {
                t.1 += tx.amount;
            }
            t.2 += 1;
            continue;
        }
        let c = cur_categories.entry(tx.category_id).or_default();
        let m = cur_methods.entry(tx.payment_method_id).or_default();
        let out = outflow(tx, ctx.categories);
        if is_confirmed {
            c.0 += tx.amount;
            m.0 += out;
        } else {
            c.1 += tx.amount;
            m.1 += out;
        }
        c.2 += 1;
        m.2 += 1;
        if let Some(member) = tx.member.as_ref().filter(|m| !m.is_empty())
            && matches!(flow, Flow::Spending { .. }) {
                let e = cur_members.entry(member.clone()).or_default();
                if is_confirmed {
                    e.0 += tx.amount;
                } else {
                    e.1 += tx.amount;
                }
            }
    }

    // 평균: 이번 달 이전 average_months개월 중 확정 거래가 있는 달만
    let avg_range: Vec<YearMonth> = (1..=average_months as i32).map(|i| month.add_months(-i)).collect();
    let used: Vec<YearMonth> = avg_range.iter().copied().filter(|m| active_months.contains_key(m)).collect();
    let n = used.len() as f64;
    let avg = |f: &dyn Fn(&Totals) -> i64| -> f64 {
        if used.is_empty() {
            0.0
        } else {
            used.iter().map(|m| confirmed.get(m).map_or(0, f)).sum::<i64>() as f64 / n
        }
    };
    let average_spending = avg(&|t| t.spending);
    let average_fixed = avg(&|t| t.fixed);

    let cur = confirmed.get(&month).copied().unwrap_or_default();
    let cur_planned = planned.get(&month).copied().unwrap_or_default();

    // 카테고리 목록: 장부 범위의 카테고리 + 이번 달/평균에 금액이 있는 카테고리
    let mut cats: Vec<&category::Model> = ctx
        .categories
        .values()
        .filter(|c| ctx.ledger_id.is_none_or(|l| c.ledger_id == l))
        .collect();
    cats.sort_by_key(|c| (c.ledger_id, c.sort_order, c.id));
    let mut categories = Vec::new();
    let mut push_category = |cid: Option<i32>, c: Option<&category::Model>| {
        let (conf, plan, count) = cur_categories.get(&cid).copied().unwrap_or_default();
        let average = if used.is_empty() {
            0.0
        } else {
            used.iter().filter_map(|m| cat_month.get(m)?.get(&cid)).map(|(confirmed, _)| confirmed).sum::<i64>() as f64 / n
        };
        // 보관된 카테고리와 미분류는 금액이 있을 때만 보여준다.
        let has_activity = conf != 0 || plan != 0 || count != 0 || average != 0.0;
        if !has_activity && c.is_none_or(|c| c.archived) {
            return;
        }
        categories.push(CategorySummary {
            category_id: cid,
            ledger_id: c.map(|c| c.ledger_id),
            name: c.map_or_else(|| UNCATEGORIZED.to_string(), |c| c.name.clone()),
            kind: c.map_or(CategoryKind::Expense, |c| c.kind),
            is_fixed: c.is_some_and(|c| c.is_fixed),
            confirmed: conf,
            planned: plan,
            count,
            average,
            budget: c.and_then(|c| c.monthly_budget),
        });
    };
    for c in &cats {
        push_category(Some(c.id), Some(c));
    }
    push_category(None, None);
    // 다른 장부 카테고리로 잘못 분류된 거래도 빠뜨리지 않는다
    let listed: Vec<Option<i32>> = categories.iter().map(|c| c.category_id).collect();
    for (cid, (conf, plan, count)) in &cur_categories {
        if listed.contains(cid) {
            continue;
        }
        let c = cid.and_then(|id| ctx.categories.get(&id));
        categories.push(CategorySummary {
            category_id: *cid,
            ledger_id: c.map(|c| c.ledger_id),
            name: c.map_or_else(|| UNCATEGORIZED.to_string(), |c| c.name.clone()),
            kind: c.map_or(CategoryKind::Expense, |c| c.kind),
            is_fixed: c.is_some_and(|c| c.is_fixed),
            confirmed: *conf,
            planned: *plan,
            count: *count,
            average: 0.0,
            budget: c.and_then(|c| c.monthly_budget),
        });
    }

    let budget_total = {
        let budgets: Vec<i64> = categories
            .iter()
            .filter(|c| c.kind == CategoryKind::Expense)
            .filter_map(|c| c.budget)
            .collect();
        (!budgets.is_empty()).then(|| budgets.iter().sum())
    };

    let mut payment_methods: Vec<PaymentMethodSummary> = cur_methods
        .iter()
        .map(|(pid, (conf, plan, count))| PaymentMethodSummary {
            payment_method_id: *pid,
            name: pid
                .and_then(|id| ctx.payment_methods.get(&id))
                .map_or_else(|| "미지정".to_string(), |p| p.name.clone()),
            confirmed: *conf,
            planned: *plan,
            count: *count,
        })
        .collect();
    payment_methods.sort_by(|a, b| (b.confirmed + b.planned).cmp(&(a.confirmed + a.planned)).then(a.name.cmp(&b.name)));

    // 지출계획
    let plan = ctx.ledger_id.map(|_| {
        let sum = |k: PlanItemKind| ctx.plan_items.iter().filter(|p| p.kind == k).map(|p| p.amount).sum::<i64>();
        let mut items = ctx.plan_items.to_vec();
        items.sort_by_key(|p| (p.sort_order, p.id));
        PlanSummary {
            allocations: sum(PlanItemKind::Allocation),
            member_allowances: sum(PlanItemKind::MemberAllowance),
            items,
        }
    });
    let balance = plan.as_ref().map(|p| cur.net() - p.allocations);
    let projected_balance = balance.map(|b| b + cur_planned.net());
    let transfers = cur_transfers
        .into_iter()
        .map(|((ledger_id, incoming), (confirmed, planned, count))| TransferSummary { ledger_id, incoming, confirmed, planned, count })
        .collect();

    // 구성원
    let mut members: Vec<MemberSummary> = Vec::new();
    for (member, (spent, plan_amt)) in &cur_members {
        members.push(MemberSummary { member: member.clone(), spending: *spent, planned: *plan_amt, allowance: None, remaining: None });
    }
    for item in ctx.plan_items.iter().filter(|p| p.kind == PlanItemKind::MemberAllowance) {
        let Some(member) = item.member.clone().filter(|m| !m.is_empty()) else { continue };
        match members.iter_mut().find(|m| m.member == member) {
            Some(m) => m.allowance = Some(m.allowance.unwrap_or(0) + item.amount),
            None => members.push(MemberSummary { member, spending: 0, planned: 0, allowance: Some(item.amount), remaining: None }),
        }
    }
    for m in &mut members {
        m.remaining = m.allowance.map(|a| a - m.spending);
    }

    // 이전 달이 더 짧으면 이후 날짜의 증가분은 0이므로 마지막 날 누적이 유지된다.
    let mut daily_totals = vec![DailyAmounts::default(); day_count];
    for days in daily_by_category.values() {
        for (total, day) in daily_totals.iter_mut().zip(days) {
            total.spending += day.spending;
            total.planned += day.planned;
            total.comparison_spending += day.comparison_spending;
        }
    }
    let (mut cumulative, mut projected, mut comparison) = (0, 0, 0);
    let daily = daily_totals
        .into_iter()
        .enumerate()
        .map(|(i, amounts)| {
            cumulative += amounts.spending;
            projected += amounts.spending + amounts.planned;
            comparison += amounts.comparison_spending;
            let day = i as u32 + 1;
            DailyPoint {
                day: day as i32,
                date: month.day(day),
                spending: amounts.spending,
                cumulative,
                projected_cumulative: projected,
                average_cumulative: if used.is_empty() { 0.0 } else { comparison as f64 / n },
            }
        })
        .collect();
    let daily_by_category = daily_by_category
        .into_iter()
        .map(|(category_id, days)| DailyCategorySpending { category_id, days })
        .collect();

    let history = (0..history_months.max(1) as i32)
        .rev()
        .map(|i| month.add_months(-i))
        .map(|m| {
            let c = confirmed.get(&m).copied().unwrap_or_default();
            let p = planned.get(&m).copied().unwrap_or_default();
            let mut category_spending = Vec::new();
            let mut planned_category_spending = Vec::new();
            for (&category_id, &(confirmed, planned)) in cat_month.get(&m).into_iter().flatten() {
                let category = category_id.and_then(|id| ctx.categories.get(&id));
                if category.is_some_and(|c| c.kind == CategoryKind::Income) {
                    continue;
                }
                if confirmed != 0 {
                    category_spending.push(CategorySpending { category_id, spending: confirmed });
                }
                if planned != 0 {
                    planned_category_spending.push(CategorySpending { category_id, spending: planned });
                }
            }
            MonthPoint {
                month: m,
                spending: c.spending,
                planned_spending: p.spending,
                income: c.income,
                fixed_spending: c.fixed,
                category_spending,
                planned_category_spending,
            }
        })
        .collect();

    MonthlySummary {
        month,
        ledger_id: ctx.ledger_id,
        average_months: average_months as i32,
        average_months_used: used.len() as i32,
        spending: cur.spending,
        planned_spending: cur_planned.spending,
        fixed_spending: cur.fixed,
        variable_spending: cur.spending - cur.fixed,
        income: cur.income,
        planned_income: cur_planned.income,
        transfer_in: cur.transfer_in,
        planned_transfer_in: cur_planned.transfer_in,
        transfer_out: cur.transfer_out,
        planned_transfer_out: cur_planned.transfer_out,
        average_spending,
        average_fixed_spending: average_fixed,
        average_variable_spending: average_spending - average_fixed,
        budget_total,
        plan,
        balance,
        projected_balance,
        categories,
        payment_methods,
        transfers,
        members,
        daily,
        daily_by_category,
        history,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::entity::enums::TxSource;
    use chrono::Utc;

    fn cat(id: i32, name: &str, kind: CategoryKind, fixed: bool, budget: Option<i64>) -> category::Model {
        category::Model {
            id,
            user_id: 1,
            ledger_id: 1,
            name: name.into(),
            kind,
            monthly_budget: budget,
            is_fixed: fixed,
            color: None,
            sort_order: id,
            archived: false,
        }
    }

    fn tx(id: i32, date: (i32, u32, u32), amount: i64, cat: Option<i32>, status: TxStatus, member: Option<&str>) -> transaction::Model {
        transaction::Model {
            id,
            user_id: 1,
            ledger_id: 1,
            date: NaiveDate::from_ymd_opt(date.0, date.1, date.2).unwrap(),
            amount,
            category_id: cat,
            payment_method_id: Some(1),
            description: format!("t{id}"),
            memo: None,
            member: member.map(str::to_string),
            status,
            installment_months: 1,
            exclude_from_performance: false,
            recurring_rule_id: None,
            recurring_month: None,
            source: TxSource::Manual,
            external_id: None,
            raw_text: None,
            split_parent_id: None,
            transfer_ledger_id: None,
            created_at: Utc::now(),
            updated_at: Utc::now(),
        }
    }

    /// `from` 장부에서 `to` 장부로 보내는 이체
    fn transfer(id: i32, date: (i32, u32, u32), amount: i64, from: i32, to: i32, status: TxStatus) -> transaction::Model {
        let mut t = tx(id, date, amount, None, status, None);
        t.ledger_id = from;
        t.transfer_ledger_id = Some(to);
        t.payment_method_id = None;
        t
    }

    fn pm(id: i32, kind: crate::entity::enums::PaymentKind) -> payment_method::Model {
        payment_method::Model {
            id,
            user_id: 1,
            name: format!("p{id}"),
            kind,
            issuer: None,
            last4: None,
            aliases: None,
            account_id: None,
            payment_day: None,
            closing_day: None,
            closing_month_offset: None,
            expires_on: None,
            color: None,
            memo: None,
            sort_order: id,
            archived: false,
            parent_id: None,
            card_product_id: None,
            created_at: Utc::now(),
        }
    }

    #[test]
    fn negative_spending_is_refund_on_card_and_reimbursement_otherwise() {
        use crate::entity::enums::PaymentKind;
        let categories: HashMap<i32, category::Model> =
            [cat(1, "외식", CategoryKind::Expense, false, None), cat(2, "월급", CategoryKind::Income, false, None)]
                .into_iter()
                .map(|c| (c.id, c))
                .collect();
        let pms: HashMap<i32, payment_method::Model> =
            [pm(1, PaymentKind::CreditCard), pm(2, PaymentKind::CheckCard), pm(3, PaymentKind::Cash), pm(4, PaymentKind::BankTransfer)]
                .into_iter()
                .map(|p| (p.id, p))
                .collect();
        let with_pm = |amount: i64, cat: Option<i32>, pm: Option<i32>| {
            let mut t = tx(1, (2026, 11, 1), amount, cat, TxStatus::Confirmed, None);
            t.payment_method_id = pm;
            t
        };
        let kind = |t: &transaction::Model, ledger: Option<i32>| tx_kind(t, &categories, &pms, ledger);
        assert_eq!(kind(&with_pm(5000, Some(1), Some(1)), None), TxKind::Spending);
        assert_eq!(kind(&with_pm(-5000, Some(1), Some(1)), None), TxKind::Refund);
        assert_eq!(kind(&with_pm(-5000, Some(1), Some(2)), None), TxKind::Refund, "체크카드도 카드");
        assert_eq!(kind(&with_pm(-5000, Some(1), Some(3)), None), TxKind::Reimbursement);
        assert_eq!(kind(&with_pm(-5000, Some(1), Some(4)), None), TxKind::Reimbursement);
        assert_eq!(kind(&with_pm(-5000, None, None), None), TxKind::Reimbursement, "미분류·결제수단 없음");
        assert_eq!(kind(&with_pm(-5000, Some(2), Some(1)), None), TxKind::Income, "수입 카테고리는 부호와 무관");
        let t = transfer(2, (2026, 11, 1), 100_000, 1, 2, TxStatus::Confirmed);
        assert_eq!(kind(&t, None), TxKind::Transfer);
        assert_eq!(kind(&t, Some(1)), TxKind::TransferOut);
        assert_eq!(kind(&t, Some(2)), TxKind::TransferIn);
    }

    #[test]
    fn summary_matches_sheet_rules() {
        let categories: HashMap<i32, category::Model> = [
            cat(1, "외식", CategoryKind::Expense, false, Some(500_000)),
            cat(2, "비용", CategoryKind::Expense, true, Some(2_500_000)),
            cat(3, "정기수익", CategoryKind::Income, false, None),
            cat(4, "기타수익", CategoryKind::Income, false, None),
        ]
        .into_iter()
        .map(|c| (c.id, c))
        .collect();
        let pms = HashMap::new();
        let plan_items = vec![
            plan_item::Model { id: 2, user_id: 1, ledger_id: 1, kind: PlanItemKind::Allocation, name: "저축".into(), amount: 100_000, member: None, sort_order: 1 },
            plan_item::Model { id: 3, user_id: 1, ledger_id: 1, kind: PlanItemKind::MemberAllowance, name: "송화 용돈".into(), amount: 500_000, member: Some("송화".into()), sort_order: 2 },
        ];
        let ctx = SummaryContext { categories: &categories, payment_methods: &pms, ledger_id: Some(1), plan_items: &plan_items };
        let txs = vec![
            // 지난 두 달
            tx(1, (2026, 8, 3), 100_000, Some(1), TxStatus::Confirmed, None),
            tx(2, (2026, 8, 10), 1_000_000, Some(2), TxStatus::Confirmed, None),
            tx(3, (2026, 7, 3), 300_000, Some(1), TxStatus::Confirmed, None),
            // 이번 달
            tx(4, (2026, 10, 1), 50_000, Some(1), TxStatus::Confirmed, Some("송화")),
            tx(5, (2026, 10, 2), 20_000, Some(1), TxStatus::Confirmed, None),
            tx(6, (2026, 10, 10), 1_000_000, Some(2), TxStatus::Planned, None),
            tx(7, (2026, 10, 10), 4_500_000, Some(3), TxStatus::Planned, None),
            tx(8, (2026, 10, 6), 30_000, Some(4), TxStatus::Confirmed, None),
            tx(9, (2026, 10, 7), 99_999, Some(1), TxStatus::Skipped, None),
            // 여행 장부(2)로 보낸 이체, 3번 장부에서 받은 이체
            transfer(10, (2026, 10, 1), 250_000, 1, 2, TxStatus::Confirmed),
            transfer(11, (2026, 10, 1), 200_000, 1, 2, TxStatus::Planned),
            transfer(12, (2026, 10, 3), 50_000, 3, 1, TxStatus::Confirmed),
        ];
        let s = monthly_summary(&ctx, YearMonth::new(2026, 10).unwrap(), 6, 3, &txs);
        assert_eq!(s.spending, 70_000);
        assert_eq!(s.planned_spending, 1_000_000);
        assert_eq!((s.income, s.planned_income), (30_000, 4_500_000));
        assert_eq!((s.transfer_out, s.planned_transfer_out, s.transfer_in, s.planned_transfer_in), (250_000, 200_000, 50_000, 0));
        assert_eq!(s.average_months_used, 2);
        assert_eq!(s.average_spending, 700_000.0); // (1,100,000 + 300,000) / 2
        assert_eq!(s.average_fixed_spending, 500_000.0);
        assert_eq!(s.budget_total, Some(3_000_000));
        // 수입 + 받은 이체 − 소비 − 보낸 이체 − 배분
        assert_eq!(s.balance, Some(30_000 + 50_000 - 70_000 - 250_000 - 100_000));
        assert_eq!(s.projected_balance, Some(-340_000 + 4_500_000 - 1_000_000 - 200_000));
        assert_eq!(
            s.transfers,
            vec![
                TransferSummary { ledger_id: 2, incoming: false, confirmed: 250_000, planned: 200_000, count: 2 },
                TransferSummary { ledger_id: 3, incoming: true, confirmed: 50_000, planned: 0, count: 1 },
            ]
        );
        // 이체는 항목·결제수단 합계에 '미분류'·'미지정'으로 섞이지 않는다
        assert!(s.categories.iter().all(|c| c.category_id.is_some()), "{:?}", s.categories);
        assert!(s.payment_methods.iter().all(|p| p.payment_method_id.is_some()));
        let food = s.categories.iter().find(|c| c.name == "외식").unwrap();
        assert_eq!((food.confirmed, food.planned, food.average), (70_000, 0, 200_000.0));
        let songhwa = s.members.iter().find(|m| m.member == "송화").unwrap();
        assert_eq!((songhwa.spending, songhwa.allowance, songhwa.remaining), (50_000, Some(500_000), Some(450_000)));
        assert_eq!(s.daily.len(), 31);
        assert_eq!(s.daily[1].cumulative, 70_000);
        assert_eq!(s.daily[9].projected_cumulative, 1_070_000);
        // 8월 3일까지 평균 누적: (100,000 + 300,000) / 2
        assert_eq!(s.daily[2].average_cumulative, 200_000.0);
        assert_eq!(s.daily_by_category.iter().map(|c| c.category_id).collect::<Vec<_>>(), vec![Some(1), Some(2)]);
        let food_days = &s.daily_by_category[0].days;
        assert_eq!(food_days[0].spending, 50_000);
        assert_eq!(food_days[2].comparison_spending, 400_000);
        let fixed_days = &s.daily_by_category[1].days;
        assert_eq!(fixed_days[9], DailyAmounts { spending: 0, planned: 1_000_000, comparison_spending: 1_000_000 });
        assert_eq!(s.history.iter().map(|h| h.spending).collect::<Vec<_>>(), vec![1_100_000, 0, 70_000]);

        // 전체 장부 합계에서는 이체가 장부 사이에서만 오가므로 어디에도 넣지 않는다
        let all = SummaryContext { ledger_id: None, plan_items: &[], ..ctx };
        let s = monthly_summary(&all, YearMonth::new(2026, 10).unwrap(), 6, 3, &txs);
        assert_eq!((s.spending, s.income, s.transfer_in, s.transfer_out), (70_000, 30_000, 0, 0));
        assert!(s.transfers.is_empty() && s.balance.is_none());
    }

    #[test]
    fn history_breaks_down_confirmed_and_planned_spending_by_category() {
        let archived = category::Model { archived: true, ..cat(1, "예전 항목", CategoryKind::Expense, false, None) };
        let categories = HashMap::from([
            (1, archived),
            (2, cat(2, "수입", CategoryKind::Income, false, None)),
            (3, cat(3, "식비", CategoryKind::Expense, false, None)),
        ]);
        let ctx = SummaryContext {
            categories: &categories,
            payment_methods: &HashMap::new(),
            ledger_id: Some(1),
            plan_items: &[],
        };
        let txs = [
            tx(1, (2026, 8, 14), 5000, Some(1), TxStatus::Confirmed, None),
            tx(2, (2026, 8, 17), -2000, Some(1), TxStatus::Confirmed, None),
            tx(3, (2026, 8, 22), 9000, Some(2), TxStatus::Confirmed, None),
            tx(4, (2026, 10, 1), 1000, None, TxStatus::Confirmed, None),
            tx(5, (2026, 10, 2), -1500, Some(3), TxStatus::Confirmed, None),
            tx(6, (2026, 10, 3), 7000, Some(3), TxStatus::Planned, None),
            tx(7, (2026, 10, 4), 8000, Some(3), TxStatus::Skipped, None),
            transfer(8, (2026, 10, 5), 10_000, 2, 1, TxStatus::Confirmed),
            tx(9, (2026, 9, 1), 2000, None, TxStatus::Planned, None),
            tx(10, (2026, 10, 6), 4000, Some(2), TxStatus::Planned, None),
            transfer(11, (2026, 10, 7), 5000, 1, 2, TxStatus::Planned),
            tx(12, (2026, 10, 8), -500, Some(3), TxStatus::Planned, None),
        ];
        let s = monthly_summary(&ctx, YearMonth::new(2026, 10).unwrap(), 1, 3, &txs);
        assert_eq!(s.history[0].category_spending, vec![CategorySpending { category_id: Some(1), spending: 3000 }]);
        assert!(s.history[1].category_spending.is_empty());
        assert_eq!(
            s.history[2].category_spending,
            vec![CategorySpending { category_id: None, spending: 1000 }, CategorySpending { category_id: Some(3), spending: -1500 }]
        );
        assert!(s.history[0].planned_category_spending.is_empty());
        assert_eq!(s.history[1].planned_category_spending, vec![CategorySpending { category_id: None, spending: 2000 }]);
        assert_eq!(s.history[2].planned_category_spending, vec![CategorySpending { category_id: Some(3), spending: 6500 }]);
        for h in &s.history {
            assert_eq!(h.category_spending.iter().map(|c| c.spending).sum::<i64>(), h.spending);
            assert_eq!(h.planned_category_spending.iter().map(|c| c.spending).sum::<i64>(), h.planned_spending);
        }
    }

    #[test]
    fn transfers_are_not_payments() {
        let categories = HashMap::new();
        let t = transfer(1, (2026, 10, 1), 250_000, 1, 2, TxStatus::Confirmed);
        assert_eq!(outflow(&t, &categories), 0);
        assert_eq!(classify(&t, &categories, Some(1)), Flow::TransferOut);
        assert_eq!(classify(&t, &categories, Some(2)), Flow::TransferIn);
        assert_eq!(classify(&t, &categories, None), Flow::Internal);
    }
}

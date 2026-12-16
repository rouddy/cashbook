import { useState } from 'react'

import type { RefMaps } from '../../api/hooks'
import type { MonthlySummary } from '../../api/types'
import { useHiddenCategories } from '../../lib/dashboardPreferences'
import { compactWon, won } from '../../lib/format'
import { monthLabel, shortMonthLabel } from '../../lib/month'
import ColumnChart from '../charts/ColumnChart'
import { Panel } from '../Common'
import CategoryFilter from './CategoryFilter'

const COLORS = [
  'var(--accent)', '#228269', '#b66518', '#8b55b1', '#bc4f69', '#207d97',
  '#83832c', '#6d6056', '#5364be', '#ab4e2c', '#63814d', '#a3528f',
]

export default function SpendingHistory({ summary, refMaps, onSelect, userId }: {
  summary: MonthlySummary
  refMaps: RefMaps
  onSelect: (month: string) => void
  userId: number
}) {
  const [asTable, setAsTable] = useState(false)
  const { history, month, ledgerId } = summary
  const [hidden, setHidden] = useHiddenCategories(userId, 'history', ledgerId)
  const totals = history.map((h) => {
    const total = new Map(h.categorySpending.map((c) => [c.categoryId, c.spending]))
    for (const { categoryId, spending } of h.plannedCategorySpending) {
      total.set(categoryId, (total.get(categoryId) ?? 0) + spending)
    }
    return total
  })
  const categoryIds = [...new Set(totals.flatMap((total) => [...total.keys()]))]
    .sort((a, b) => (a ?? Number.MAX_SAFE_INTEGER) - (b ?? Number.MAX_SAFE_INTEGER))
  const categories = categoryIds.map((id, i) => {
    const category = id == null ? undefined : refMaps.categoryById.get(id)
    const ledger = ledgerId == null && category ? refMaps.ledgerById.get(category.ledgerId) : undefined
    const name = category?.name ?? '미분류'
    // 팔레트가 모자라면 인접한 색을 떨어뜨리도록 색상환을 황금각 간격으로 돈다.
    const color = COLORS[i] ?? `hsl(${(i * 137.5) % 360} 58% 43%)`
    return { id, name: ledger ? `${ledger.name} · ${name}` : name, color }
  })
  const selected = categories.filter((c) => !hidden.has(c.id))
  const allSelected = selected.length === categories.length
  const columns = history.map((h, i) => {
    const segments = selected
      .map(({ id, name, color }) => ({ name, color, value: totals[i].get(id) ?? 0 }))
      .filter(({ value }) => value !== 0)
    const detail = [`확정 고정비 ${compactWon(h.fixedSpending)}`]
    if (h.plannedSpending) detail.push(`예정분 ${compactWon(h.plannedSpending)}`)
    return {
      label: shortMonthLabel(h.month),
      title: monthLabel(h.month),
      total: segments.reduce((sum, s) => sum + s.value, 0),
      segments,
      detail: allSelected ? detail.join(' · ') : undefined,
    }
  })
  const nonzeroTotals = columns.map((c) => c.total).filter((total) => total !== 0)
  const reference = nonzeroTotals.length
    ? { value: nonzeroTotals.reduce((sum, total) => sum + total, 0) / nonzeroTotals.length, label: '12개월 평균' }
    : undefined

  return (
    <Panel
      title="월별 소비 추이"
      sub="최근 12개월 소비 (예정 포함) · 월을 누르면 그 달로 이동"
      actions={categories.length > 0 && (
        <div className="category-filter-actions">
          <CategoryFilter categories={categories} hidden={hidden} onChange={setHidden} />
          <button type="button" className="btn sm ghost" onClick={() => setAsTable((v) => !v)}>
            {asTable ? '차트로 보기' : '표로 보기'}
          </button>
        </div>
      )}
    >
      {selected.length === 0 ? (
        <div className="empty">{categories.length ? '표시할 카테고리를 선택하세요.' : '이 기간에 표시할 소비가 없습니다.'}</div>
      ) : asTable ? (
        <div className="table-wrap">
          <table className="table" aria-label="최근 12개월 카테고리별 소비 (예정 포함, 원)">
            <thead>
              <tr>
                <th scope="col">카테고리</th>
                {history.map((h, i) => (
                  <th key={h.month} className="num" scope="col">
                    <button type="button" className="btn sm ghost" aria-current={h.month === month ? 'date' : undefined} onClick={() => onSelect(h.month)}>
                      {columns[i].title}
                    </button>
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {selected.map(({ id, name }) => (
                <tr key={id ?? 'uncategorized'}>
                  <th scope="row" className="nowrap">{name}</th>
                  {totals.map((total, i) => <td key={history[i].month} className="num">{won(total.get(id) ?? 0)}</td>)}
                </tr>
              ))}
            </tbody>
            <tfoot>
              <tr>
                <th scope="row">합계</th>
                {columns.map((c) => <td key={c.title} className="num"><strong>{won(c.total)}</strong></td>)}
              </tr>
            </tfoot>
          </table>
        </div>
      ) : (
        <>
          <div className="legend history-legend">
            {selected.map(({ id, name, color }) => (
              <span key={id ?? 'uncategorized'}>
                <i className="swatch" aria-hidden="true" style={{ background: color }} />
                {name}
              </span>
            ))}
          </div>
          <ColumnChart
            columns={columns}
            highlight={history.findIndex((h) => h.month === month)}
            reference={reference}
            onSelect={(i) => onSelect(history[i].month)}
            ariaLabel="최근 12개월 카테고리별 소비 누적 막대 차트 (예정 포함)"
          />
        </>
      )}
    </Panel>
  )
}

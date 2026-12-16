use async_graphql::{ComplexObject, Context, InputObject, Object, Result, SimpleObject};
use sea_orm::sea_query::{Expr, ExprTrait, OnConflict};
use sea_orm::{ColumnTrait, Condition, EntityTrait, QueryFilter, QueryOrder, QuerySelect, Select, Set};

use crate::entity::app_rule::{AppRuleDefinition, AppRuleParseMode, AppRuleSource, Column, Entity, Model};
use crate::entity::{OfUser, app_rule};

use super::{current_user, db, uid, user_error};

const PAGE_SIZE: usize = 30;

#[ComplexObject]
impl Model {
    async fn owner_id(&self, ctx: &Context<'_>) -> Result<Option<i32>> {
        let viewer = current_user(ctx)?;
        Ok(self.user_id.filter(|id| viewer.is_admin || *id == viewer.id))
    }
}

#[derive(InputObject)]
struct AppRuleInput {
    source: AppRuleSource,
    name: String,
    definition: AppRuleDefinition,
}

#[derive(SimpleObject)]
struct AppRulePage {
    rules: Vec<Model>,
    has_more: bool,
}

fn require_admin(ctx: &Context<'_>) -> Result<()> {
    if !current_user(ctx)?.is_admin {
        return Err(user_error("관리자만 규칙을 관리할 수 있습니다"));
    }
    Ok(())
}

fn valid_id(id: &str) -> bool {
    id.len() == 36
        && id.bytes().enumerate().all(|(index, byte)| match index {
            8 | 13 | 18 | 23 => byte == b'-',
            _ => matches!(byte, b'0'..=b'9' | b'a'..=b'f'),
        })
}

fn valid_name(source: AppRuleSource, name: &str) -> bool {
    !name.is_empty()
        && name.chars().count() <= 255
        && match source {
            AppRuleSource::Sms => !name.chars().any(char::is_control),
            AppRuleSource::Notification => name
                .split('.')
                .all(|part| !part.is_empty() && part.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_')),
        }
}

async fn page(ctx: &Context<'_>, query: Select<Entity>, offset: u32) -> Result<AppRulePage> {
    let mut rules = query
        .order_by_asc(Column::Source)
        .order_by_asc(Column::Name)
        .order_by_asc(Column::Id)
        .offset(u64::from(offset))
        .limit((PAGE_SIZE + 1) as u64)
        .all(db(ctx))
        .await?;
    let has_more = rules.len() > PAGE_SIZE;
    rules.truncate(PAGE_SIZE);
    Ok(AppRulePage { rules, has_more })
}

#[derive(Default)]
pub struct AppRuleQuery;

#[Object]
impl AppRuleQuery {
    async fn app_rules(
        &self,
        ctx: &Context<'_>,
        source: AppRuleSource,
        name: String,
        #[graphql(default)] offset: u32,
    ) -> Result<AppRulePage> {
        let user_id = uid(ctx)?;
        let name = name.trim();
        if !valid_name(source, name) {
            return Err(user_error("규칙 이름 또는 앱 패키지 ID를 확인하세요"));
        }
        let query = Entity::find()
            .filter(Column::Source.eq(source))
            .filter(Condition::any().add(Column::UserId.eq(user_id)).add(Column::Globalized.eq(true)));
        let query = match source {
            // 앱 패키지 ID는 MySQL의 기본 정렬 규칙과 관계없이 대소문자까지 일치해야 한다.
            AppRuleSource::Notification => query
                .filter(Column::Name.eq(name))
                .filter(Expr::cust_with_exprs("HEX(?) = HEX(?)", [Expr::col(Column::Name), Expr::val(name)])),
            AppRuleSource::Sms => query.filter(Expr::cust_with_exprs(
                "INSTR(LOWER(?), LOWER(?)) > 0",
                [Expr::col(Column::Name), Expr::val(name)],
            )),
        };
        page(ctx, query, offset).await
    }

    async fn admin_app_rules(&self, ctx: &Context<'_>, #[graphql(default)] offset: u32) -> Result<AppRulePage> {
        require_admin(ctx)?;
        page(ctx, Entity::find(), offset).await
    }
}

#[derive(Default)]
pub struct AppRuleMutation;

#[Object]
impl AppRuleMutation {
    async fn save_app_rule(&self, ctx: &Context<'_>, id: String, input: AppRuleInput, owner_id: Option<i32>) -> Result<Model> {
        let user_id = uid(ctx)?;
        let name = input.name.trim().to_owned();
        let mut definition = input.definition;
        if !valid_id(&id) || !valid_name(input.source, &name) {
            return Err(user_error("규칙 이름 또는 앱 패키지 ID를 확인하세요"));
        }
        if owner_id.is_some_and(|owner| owner != user_id) {
            return Err(user_error("이 규칙을 올린 계정의 API 토큰을 사용하세요"));
        }
        match input.source {
            AppRuleSource::Sms => definition.title_contains.clear(),
            AppRuleSource::Notification => definition.senders.clear(),
        }
        if (definition.parse_mode != AppRuleParseMode::Server && definition.format.trim().is_empty())
            || definition.format.len() > 32_768
            || definition.keywords.len() > 4_096
            || definition.title_contains.len() > 4_096
            || definition.senders.len() > 100
            || definition.senders.iter().any(|sender| sender.len() > 128)
        {
            return Err(user_error("규칙의 발신 조건 또는 형식을 확인하세요"));
        }

        let conn = db(ctx);
        if owner_id.is_none() {
            // 요청이 재전송돼도 같은 행을 쓰며, 이미 연결이 해제된 행을 다시 가져오지 않는다.
            Entity::insert(app_rule::ActiveModel {
                id: Set(id.clone()),
                user_id: Set(Some(user_id)),
                source: Set(input.source),
                name: Set(name.clone()),
                definition: Set(definition.clone()),
                ..Default::default()
            })
            .on_conflict(OnConflict::column(Column::Id).do_nothing_on([Column::Id]).to_owned())
            .exec_without_returning(conn)
            .await?;
        }
        let current = Entity::find_by_id(id.clone())
            .of_user(user_id)
            .one(conn)
            .await?
            .ok_or_else(|| user_error("연결된 규칙을 찾을 수 없습니다"))?;
        if current.source != input.source {
            return Err(user_error("규칙 종류는 바꿀 수 없습니다"));
        }
        if current.name == name && current.definition == definition {
            return Ok(current);
        }
        // 관리자 검토 후 공개한 형식이 바뀌면 다시 검토할 수 있게 비공개로 돌린다.
        let changed = Entity::update_many()
            .col_expr(Column::Name, Expr::val(name.clone()))
            .col_expr(Column::Definition, Expr::val(definition.clone()))
            .col_expr(Column::Globalized, Expr::val(false))
            .col_expr(Column::Revision, Expr::col(Column::Revision).add(1))
            .filter(Column::Id.eq(id))
            .filter(Column::Revision.eq(current.revision))
            .of_user(user_id)
            .exec(conn)
            .await?;
        if changed.rows_affected == 0 {
            return Err(user_error("규칙이 변경되었습니다. 다시 시도하세요"));
        }
        Ok(Model {
            name,
            definition,
            globalized: false,
            revision: current.revision + 1,
            ..current
        })
    }

    /// 기기의 규칙을 삭제한 업로더만 자신의 연결을 해제할 수 있다. 재시도해도 결과는 같다.
    async fn release_app_rules(&self, ctx: &Context<'_>, ids: Vec<String>, owner_id: i32) -> Result<bool> {
        let user_id = uid(ctx)?;
        if owner_id != user_id {
            return Ok(false);
        }
        if ids.len() > 30 || ids.iter().any(|id| !valid_id(id)) {
            return Err(user_error("규칙 ID를 확인하세요"));
        }
        if !ids.is_empty() {
            Entity::update_many()
                .col_expr(Column::UserId, Expr::val(Option::<i32>::None))
                .filter(Column::Id.is_in(ids))
                .of_user(user_id)
                .exec(db(ctx))
                .await?;
        }
        Ok(true)
    }

    async fn set_app_rule_globalized(&self, ctx: &Context<'_>, id: String, revision: i32, globalized: bool) -> Result<bool> {
        require_admin(ctx)?;
        let result = Entity::update_many()
            .col_expr(Column::Globalized, Expr::val(globalized))
            .col_expr(Column::Revision, Expr::col(Column::Revision).add(1))
            .filter(Column::Id.eq(id))
            .filter(Column::Revision.eq(revision))
            .exec(db(ctx))
            .await?;
        if result.rows_affected == 0 {
            return Err(user_error("규칙이 변경되었습니다. 목록을 새로고침하세요"));
        }
        Ok(true)
    }

    async fn delete_orphan_app_rule(&self, ctx: &Context<'_>, id: String) -> Result<bool> {
        require_admin(ctx)?;
        let result = Entity::delete_many()
            .filter(Column::Id.eq(id))
            .filter(Column::UserId.is_null())
            .exec(db(ctx))
            .await?;
        if result.rows_affected == 0 {
            return Err(user_error("업로더 연결이 해제된 규칙만 삭제할 수 있습니다"));
        }
        Ok(true)
    }
}

#[cfg(test)]
mod tests {
    use chrono::Utc;
    use sea_orm::ActiveModelTrait;
    use serde_json::Value;

    use super::*;
    use crate::config::AppConfig;
    use crate::entity::user;
    use crate::graphql::{CashbookSchema, as_user, build_schema};

    const NOTIFICATION: &str = "00000000-0000-4000-8000-000000000001";
    const SMS: &str = "00000000-0000-4000-8000-000000000002";
    const FIELDS: &str = "id ownerId name globalized revision definition { senders titleContains format }";

    async fn data(schema: &CashbookSchema, user_id: i32, query: &str) -> Value {
        let response = schema.execute(as_user(query, user_id)).await;
        assert!(response.errors.is_empty(), "{query}: {:?}", response.errors);
        response.data.into_json().unwrap()
    }

    async fn denied(schema: &CashbookSchema, user_id: i32, query: &str) {
        let response = schema.execute(as_user(query, user_id)).await;
        assert_eq!(response.errors.len(), 1, "{query}: {response:?}");
    }

    fn save(id: &str, source: &str, name: &str, format: &str, owner_id: Option<i32>) -> String {
        let owner = owner_id.map_or(String::new(), |id| format!(", ownerId: {id}"));
        format!(
            r#"mutation {{ saveAppRule(id: "{id}"{owner}, input: {{
                source: {source}, name: "{name}", definition: {{
                    senders: ["15881234"], titleContains: "카드", keywords: "승인", parseMode: TEMPLATE,
                    format: "{format}", sendRawIfUnmatched: false, cancel: false
                }}
            }}) {{ {FIELDS} }} }}"#
        )
    }

    async fn search(schema: &CashbookSchema, user: i32, source: &str, name: &str) -> Vec<Value> {
        data(
            schema,
            user,
            &format!(r#"{{ appRules(source: {source}, name: "{name}", offset: 0) {{ rules {{ {FIELDS} }} }} }}"#),
        )
        .await["appRules"]["rules"]
            .as_array()
            .unwrap()
            .clone()
    }

    #[tokio::test]
    async fn app_rule_sharing_and_removal_respect_ownership() {
        let db = crate::db::connect_in_memory().await;
        let uploader = user::ActiveModel {
            created_at: Set(Utc::now()),
            ..Default::default()
        }
        .insert(&db)
        .await
        .unwrap()
        .id;
        let reader = user::ActiveModel {
            created_at: Set(Utc::now()),
            ..Default::default()
        }
        .insert(&db)
        .await
        .unwrap()
        .id;
        let schema = build_schema(db.clone(), AppConfig::for_tests());
        let setup = save(NOTIFICATION, "NOTIFICATION", "com.example.Pay", "결제 {금액}원", None);
        let saved = data(&schema, uploader, &setup).await["saveAppRule"].clone();
        assert_eq!(saved["ownerId"], uploader);
        assert_eq!(saved["name"], "com.example.Pay");
        assert_eq!(saved["definition"]["senders"], serde_json::json!([]));
        assert_eq!(data(&schema, uploader, &setup).await["saveAppRule"], saved);
        denied(&schema, reader, &setup).await;
        assert_eq!(search(&schema, uploader, "NOTIFICATION", "com.example.Pay").await, vec![saved]);
        assert!(search(&schema, uploader, "NOTIFICATION", "com.example.pay").await.is_empty());
        assert!(search(&schema, uploader, "NOTIFICATION", "com.example").await.is_empty());
        assert!(search(&schema, reader, "NOTIFICATION", "com.example.Pay").await.is_empty());
        denied(&schema, reader, "{ adminAppRules { rules { id } } }").await;

        let publish =
            |revision| format!(r#"mutation {{ setAppRuleGlobalized(id: "{NOTIFICATION}", revision: {revision}, globalized: true) }}"#);
        let delete = format!(r#"mutation {{ deleteOrphanAppRule(id: "{NOTIFICATION}") }}"#);
        denied(&schema, uploader, &publish(1)).await;
        denied(&schema, 1, &delete).await;
        data(&schema, 1, &publish(1)).await;
        let public = search(&schema, reader, "NOTIFICATION", "com.example.Pay").await;
        assert_eq!(public.len(), 1);
        assert_eq!(public[0]["ownerId"], Value::Null);
        assert_eq!(public[0]["globalized"], true);
        assert_eq!(data(&schema, uploader, &setup).await["saveAppRule"]["globalized"], true);

        let edit = save(NOTIFICATION, "NOTIFICATION", "com.example.Pay", "승인 {금액}원", Some(uploader));
        denied(&schema, reader, &edit).await;
        let updated = data(&schema, uploader, &edit).await["saveAppRule"].clone();
        assert_eq!(updated["definition"]["format"], "승인 {금액}원");
        assert_eq!(updated["globalized"], false);
        denied(&schema, 1, &publish(2)).await;
        data(&schema, 1, &publish(3)).await;

        let release = format!(r#"mutation {{ releaseAppRules(ids: ["{NOTIFICATION}"], ownerId: {uploader}) }}"#);
        assert_eq!(data(&schema, reader, &release).await["releaseAppRules"], false);
        denied(&schema, 1, &delete).await;
        for _ in 0..2 {
            assert_eq!(data(&schema, uploader, &release).await["releaseAppRules"], true);
        }
        assert_eq!(search(&schema, reader, "NOTIFICATION", "com.example.Pay").await.len(), 1);
        let admin = data(&schema, 1, "{ adminAppRules { rules { ownerId globalized } } }").await;
        assert_eq!(admin["adminAppRules"]["rules"][0]["ownerId"], Value::Null);
        denied(&schema, uploader, &setup).await;
        data(
            &schema,
            1,
            &format!(r#"mutation {{ setAppRuleGlobalized(id: "{NOTIFICATION}", revision: 4, globalized: false) }}"#),
        )
        .await;
        assert!(search(&schema, reader, "NOTIFICATION", "com.example.Pay").await.is_empty());
        data(&schema, 1, &delete).await;
        assert!(Entity::find_by_id(NOTIFICATION).one(&db).await.unwrap().is_none());

        let sms = save(SMS, "SMS", "카드 SMS 승인", "승인 {금액}원", None);
        data(&schema, uploader, &sms).await;
        let results = search(&schema, uploader, "SMS", "sms 승").await;
        assert_eq!(results.len(), 1);
        assert_eq!(results[0]["definition"]["titleContains"], "");
        assert_eq!(results[0]["definition"]["senders"], serde_json::json!(["15881234"]));
        assert!(search(&schema, uploader, "SMS", "%").await.is_empty());
        user::Entity::delete_by_id(uploader).exec(&db).await.unwrap();
        assert_eq!(Entity::find_by_id(SMS).one(&db).await.unwrap().unwrap().user_id, None);
    }
}

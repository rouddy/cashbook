use sea_orm::entity::prelude::*;
use serde::{Deserialize, Serialize};

#[derive(Copy, Clone, Debug, PartialEq, Eq, EnumIter, DeriveActiveEnum, async_graphql::Enum)]
#[sea_orm(rs_type = "String", db_type = "String(StringLen::N(16))")]
pub enum AppRuleSource {
    #[sea_orm(string_value = "SMS")]
    Sms,
    #[sea_orm(string_value = "NOTIFICATION")]
    Notification,
}

#[derive(Copy, Clone, Debug, PartialEq, Eq, async_graphql::Enum, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum AppRuleParseMode {
    Template,
    Regex,
    Server,
}

/// 기기나 장부에 독립적인 발신 조건과 파싱 형식.
#[derive(
    Clone, Debug, PartialEq, Eq, Serialize, Deserialize, FromJsonQueryResult, async_graphql::InputObject, async_graphql::SimpleObject,
)]
#[graphql(input_name = "AppRuleDefinitionInput")]
#[serde(rename_all = "camelCase")]
pub struct AppRuleDefinition {
    pub senders: Vec<String>,
    pub title_contains: String,
    pub keywords: String,
    pub parse_mode: AppRuleParseMode,
    pub format: String,
    pub send_raw_if_unmatched: bool,
    pub cancel: bool,
}

#[derive(Clone, Debug, PartialEq, Eq, DeriveEntityModel, async_graphql::SimpleObject)]
#[sea_orm(table_name = "app_rules")]
#[graphql(name = "AppRule", complex)]
pub struct Model {
    /// 기기에서 생성한 UUID. 같은 업로드를 재시도할 때도 그대로 쓴다.
    #[sea_orm(primary_key, auto_increment = false)]
    pub id: String,
    #[graphql(skip)]
    pub user_id: Option<i32>,
    pub source: AppRuleSource,
    /// 문자 규칙 이름 또는 앱 알림의 패키지 ID.
    pub name: String,
    pub definition: AppRuleDefinition,
    pub globalized: bool,
    pub revision: i32,
}

#[derive(Copy, Clone, Debug, EnumIter, DeriveRelation)]
pub enum Relation {
    #[sea_orm(
        belongs_to = "super::user::Entity",
        from = "Column::UserId",
        to = "super::user::Column::Id",
        on_update = "Cascade",
        on_delete = "SetNull"
    )]
    User,
}

impl Related<super::user::Entity> for Entity {
    fn to() -> RelationDef {
        Relation::User.def()
    }
}

impl ActiveModelBehavior for ActiveModel {}

impl super::UserOwned for Entity {
    fn user_column() -> Column {
        Column::UserId
    }
}

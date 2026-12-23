//! 같은 리프레시 토큰을 동시에 보낸 요청끼리만 한 번의 교체 결과를 공유한다.

use std::collections::HashMap;
use std::sync::{Arc, Mutex, Weak};

use chrono::{DateTime, Duration, Utc};
use rocket::http::Status;
use sea_orm::sea_query::Expr;
use sea_orm::{ColumnTrait, DatabaseConnection, DbErr, EntityTrait, QueryFilter};
use serde_json::Value;
use tokio::sync::Mutex as AsyncMutex;

use super::{
    ACCESS_MINUTES, Diagnostic, IssuedTokens, REFRESH_DAYS, SCOPE, TokenError, canonical_resource, mcp_resource, new_tokens, token_body,
};
use crate::auth::sha256_hex;
use crate::entity::OfUser;
use crate::entity::oauth_grant::{Column, Entity, Model};

/// 대기 중인 요청만 토큰 원문을 잠시 소유한다. 서버 상태에는 약한 참조만 둔다.
#[derive(Default)]
pub struct RefreshStore(Mutex<HashMap<String, Weak<PendingRefresh>>>);

pub(super) struct PendingRefresh {
    hash: String,
    issued: AsyncMutex<Option<IssuedTokens>>,
}

impl RefreshStore {
    /// 클라이언트 인증 쿼리 도중 다른 요청이 교체를 끝내도 함께 처리할 수 있게 첫 await 전에 참여한다.
    pub(super) fn join(&self, token: &str) -> Arc<PendingRefresh> {
        let hash = sha256_hex(token);
        let mut pending = self.0.lock().unwrap();
        // 인증 실패나 요청 취소로 끝난 항목도 정리한다.
        pending.retain(|_, entry| entry.strong_count() > 0);
        if let Some(current) = pending.get(&hash).and_then(Weak::upgrade) {
            return current;
        }
        let request = Arc::new(PendingRefresh { hash: hash.clone(), issued: AsyncMutex::new(None) });
        pending.insert(hash, Arc::downgrade(&request));
        request
    }

    pub(super) async fn refresh(
        &self,
        db: &DatabaseConnection,
        request: &PendingRefresh,
        base: &str,
        client_id: i32,
        resource: Option<&str>,
        log: Diagnostic,
    ) -> Result<Value, TokenError> {
        // 토큰별로만 직렬화한다. 대기한 요청도 새 토큰이 아직 유효한지와 클라이언트·리소스를 직접 검사한다.
        let mut issued = request.issued.lock().await;
        let hash = issued.as_ref().map(|t| sha256_hex(&t.refresh)).unwrap_or_else(|| request.hash.clone());
        let grant = Entity::find()
            .filter(Column::RefreshHash.eq(hash))
            .one(db)
            .await
            .map_err(|_| log.db_error())?
            .ok_or_else(|| log.reject("invalid_grant", "unknown_or_revoked", "연결이 끊겼거나 리프레시 토큰이 맞지 않습니다"))?;
        if grant.oauth_client_id != client_id {
            return Err(log.reject("invalid_grant", "client_mismatch", "다른 클라이언트의 리프레시 토큰입니다"));
        }
        let log = log.grant(grant.id);
        let now = Utc::now();
        if grant.refresh_expires_at <= now {
            Entity::delete_many()
                .of_user(grant.user_id)
                .filter(Column::Id.eq(grant.id))
                .filter(Column::RefreshHash.eq(&grant.refresh_hash))
                .filter(Column::RefreshExpiresAt.lte(now))
                .exec(db)
                .await
                .map_err(|_| log.db_error())?;
            return Err(log.reject("invalid_grant", "expired", "오래 쓰지 않아 연결이 만료됐습니다. 다시 연결하세요"));
        }
        if grant.resource != mcp_resource(base) || resource.is_some_and(|r| canonical_resource(base, r).as_deref() != Some(&grant.resource)) {
            return Err(log.reject("invalid_target", "resource_mismatch", "승인한 리소스와 다릅니다"));
        }
        if !grant.scope.split(' ').any(|s| s == SCOPE) {
            return Err(log.reject("invalid_grant", "scope_mismatch", "승인한 범위가 맞지 않습니다"));
        }
        if let Some(tokens) = issued.as_ref() {
            log.write(Status::Ok, "joined", None);
            return Ok(token_body(tokens));
        }

        let tokens = new_tokens();
        if !rotate(db, &grant, now, &tokens).await.map_err(|_| log.db_error())? {
            return Err(log.reject("invalid_grant", "changed_or_revoked", "이미 갱신되었거나 연결이 끊겼습니다"));
        }
        // 성공 즉시 새 참여를 막는다. 이 뒤에 이전 토큰으로 온 요청은 DB에서 거절된다.
        self.0.lock().unwrap().remove(&request.hash);
        let body = token_body(&tokens);
        *issued = Some(tokens);
        log.write(Status::Ok, "rotated", None);
        Ok(body)
    }
}

/// 조회 뒤 다른 요청이 교체·해제한 연결을 덮어쓰지 않도록 DB에서도 이전 토큰을 조건에 넣는다.
async fn rotate(db: &DatabaseConnection, grant: &Model, now: DateTime<Utc>, tokens: &IssuedTokens) -> Result<bool, DbErr> {
    let result = Entity::update_many()
        .of_user(grant.user_id)
        .filter(Column::Id.eq(grant.id))
        .filter(Column::OauthClientId.eq(grant.oauth_client_id))
        .filter(Column::RefreshHash.eq(&grant.refresh_hash))
        .filter(Column::RefreshExpiresAt.gt(now))
        .col_expr(Column::AccessHash, Expr::val(sha256_hex(&tokens.access)))
        .col_expr(Column::AccessExpiresAt, Expr::val(now + Duration::minutes(ACCESS_MINUTES)))
        .col_expr(Column::RefreshHash, Expr::val(sha256_hex(&tokens.refresh)))
        .col_expr(Column::RefreshExpiresAt, Expr::val(now + Duration::days(REFRESH_DAYS)))
        .exec(db)
        .await?;
    Ok(result.rows_affected == 1)
}

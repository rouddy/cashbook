//! MCP OAuth 진단용 한 줄 JSON. 요청·응답, DB 오류 문자열, 외부에서 정한 이름은 기록하지 않는다.

use chrono::{SecondsFormat, Utc};
use rocket::http::Status;
use serde_json::{Value, json};

use super::TokenError;

#[derive(Clone, Copy, Default)]
pub(super) struct Diagnostic {
    operation: &'static str,
    client_db_id: Option<i32>,
    client: Option<&'static str>,
    grant_id: Option<i32>,
}

impl Diagnostic {
    pub(super) fn new(operation: &'static str) -> Self {
        Self { operation, ..Default::default() }
    }

    pub(super) fn client(mut self, id: i32, name: &str) -> Self {
        self.client_db_id = Some(id);
        // 동적 등록 이름은 임의 문자열이다. 앱 구분을 돕는 힌트로만 쓴다.
        let known = ["ChatGPT", "Codex", "Google", "Gemini", "OpenAI Dots", "Claude"];
        self.client = Some(known.into_iter().find(|label| name.eq_ignore_ascii_case(label)).unwrap_or("other"));
        self
    }

    pub(super) fn grant(mut self, id: i32) -> Self {
        self.grant_id = Some(id);
        self
    }

    fn entry(self, status: Status, reason: &'static str, error: Option<&'static str>) -> Value {
        json!({
            "event": "mcp_oauth",
            "at": Utc::now().to_rfc3339_opts(SecondsFormat::Millis, true),
            "operation": self.operation,
            "client_db_id": self.client_db_id,
            "client": self.client,
            "grant_id": self.grant_id,
            "status": status.code,
            "reason": reason,
            "error": error,
        })
    }

    pub(super) fn write(self, status: Status, reason: &'static str, error: Option<&'static str>) {
        eprintln!("{}", self.entry(status, reason, error));
    }

    pub(super) fn reject(self, error: &'static str, reason: &'static str, description: &'static str) -> TokenError {
        let status = match error {
            "invalid_client" => Status::Unauthorized,
            "server_error" => Status::InternalServerError,
            "not_found" => Status::NotFound,
            _ => Status::BadRequest,
        };
        self.write(status, reason, Some(error));
        TokenError { status, error, description }
    }

    pub(super) fn db_error(self) -> TokenError {
        self.reject("server_error", "database_error", "토큰 처리 중 오류가 발생했습니다")
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn entries_only_contain_fixed_labels_and_internal_ids() {
        let log = Diagnostic::new("refresh_token").client(3, "Google\nmalicious@example.com cbr_secret").grant(9);
        let event = log.entry(Status::BadRequest, "expired", Some("invalid_grant"));
        assert_eq!(event["client"], "other");
        assert_eq!(event["client_db_id"], 3);
        assert_eq!(event["grant_id"], 9);
        assert_eq!(event["status"], 400);
        assert_eq!(event["error"], "invalid_grant");
        assert_eq!(event["reason"], "expired");
        assert!(!event.to_string().contains("malicious") && !event.to_string().contains("cbr_"));
        let known = log.client(4, "cOdEx").entry(Status::Ok, "rotated", None);
        assert_eq!(known["client"], "Codex");
        assert!(known["error"].is_null());
    }
}

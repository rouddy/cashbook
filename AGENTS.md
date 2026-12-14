# AGENTS.md

이 저장소에서 작업할 때의 안내. 사용자 문서는 `README.md`.

## 작업 관리

- 할 일 목록, 진행 상황, 다음 작업을 확인할 때는 `monday_com` MCP로 Cashbook 워크스페이스의 `Tasks` 보드(ID `5032842173`)를 먼저 조회한다. 다음 작업을 고를 때는 상태, 우선순위, 일정을 확인한다.
- 특정 작업을 시작하기 전에 항목 링크나 ID가 있으면 해당 항목을 조회하고, 없으면 `Tasks` 보드에서 제목이나 키워드로 찾는다. 일치하는 항목이 있으면 상태, 메모, 최근 업데이트를 확인해 작업 범위에 반영한다.
- 진행 중 새 작업이 필요해지면 같은 보드에서 기존 항목을 먼저 검색한다. 찾은 항목은 링크를 공유하고, 없으면 새 작업 후보로 보고한다. 사용자가 등록을 요청하면 보드에 항목을 추가한다.
- 조회 결과를 공유할 때는 항목 제목, 상태, 링크를 포함한다. MCP 조회에 실패하면 확인할 수 없었던 내용을 알린다.

## 구성

- `server/` — Rust 2024, Rocket 0.5 + async-graphql 7 + SeaORM 2 + SQLite 또는 MySQL(`DATABASE_URL`). 바이너리 이름 `cashbook`.
- `web/` — React 19 + TypeScript + Vite. `npm run build` 결과(`web/dist`)를 Rocket이 `/`에서 서빙(SPA fallback).
- `tools/` — 스프레드시트 xlsx → `import/normalized.json` 변환(Python, openpyxl). `import/`는 개인 금융 데이터라 git 제외.
- `k8s/` — 서버 이미지(`docker/`, 저장소 루트 컨텍스트 + 허용 목록 dockerignore, Docker Hub `rouddy/cashbook`에 `docker/build_and_push.sh`로 amd64+arm64 푸시 — 태그는 master면 Cargo `version`, 그 밖은 `version-<short sha>`), 앱 kustomization(`app/`), 데이터 PVC(`setup/`, 앱과 분리), 웹 빌드 PVC 업로드·DB 백업/복원 스크립트. SQLite라 replicas 1 + Recreate 고정. 공개 주소 `https://cashbook.ster.pe.kr`(Traefik Ingress + cert-manager Let's Encrypt, `app/traefik` 컴포넌트가 HTTP→HTTPS). 사용법은 `k8s/README.md`.
- `.circleci/config.yml` — master 푸시에서만 병렬로 서버 이미지를 빌드하고(태그 규칙 `k8s/docker/image_tag.sh`, Docker Hub에 태그가 있으면 건너뜀, amd64·arm64 네이티브 빌드 → digest를 태그 하나로 묶음), 서명한 Play AAB·문자 포함 APK, 웹 dist ZIP(`cashbook_web_<package.json version>.zip`), Cashbook MCP 제출 포털용 ZIP(`cashbook_mcp_<plugin.json version>_submission.zip`)을 아티팩트로 저장한다.
- `android/` — 결제 앱 알림과 직접 배포판의 카드 승인 문자를 규칙(보내는 번호/앱 + 형식 템플릿)으로 골라 `/api/ingest`로 올리는 앱 + 하단 메뉴의 대시보드·수동 입력·최근 내역(가계부 GraphQL, 자동 입력과 같은 토큰)·설정(API 토큰/권한/규칙/업로드 기록 탭). API 요청은 `https://cashbook.ster.pe.kr`로 보낸다. Kotlin + Compose, AGP 9(내장 Kotlin, KGP는 루트에서 `kotlin-android` apply false로 버전 고정), DataStore(JSON) + WorkManager, 화면 선택 상태는 SharedPreferences(`UiPrefs`). 구조·형식 문법은 `android/README.md`.

## 명령

```bash
cd server && cargo run                          # 127.0.0.1:8000, server 디렉터리에서 실행 (DB·web 기본 경로 기준)
cd server && cargo run -- import <json> [--replace]
cd server && cargo run -- copy-db <원본 URL> <대상 URL>   # SQLite ↔ MySQL 데이터 복사 (대상은 빈 DB)
cd server && cargo test
cd web && npm run dev | npm run build | npx tsc -b | npx oxlint
cd web && npm run e2e                           # 테스트용 DB 사본 서버(8001) 필요 — README 참고, 실제 DB로 돌리지 말 것
cd android && ./gradlew testPlayDebugUnitTest lintPlayDebug assemblePlayDebug   # 에뮬레이터에서 테스트 계정으로 시험하는 방법은 android/README.md
```

## 서버 구조

- `entity/` — 테이블당 하나의 SeaORM 엔티티(DeriveEntityModel). 대부분 `async_graphql::SimpleObject`를 같이 derive해서 GraphQL 타입으로 그대로 노출하고, 관계/계산 필드는 `graphql/*.rs`의 `#[ComplexObject] impl entity::Model`에 둔다. 문자열 enum은 `entity/enums.rs`(DeriveActiveEnum + graphql Enum).
- `db/migration.rs` — 손으로 쓴 마이그레이션. **스키마를 바꾸면 기존 마이그레이션을 고치지 말고 새 마이그레이션을 추가하고 엔티티도 맞춘다** (타입 매핑: i64→big_integer, NaiveDate→date, DateTimeUtc→timestamp_with_time_zone, Option→*_null). SQLite·MySQL 둘 다 돌아야 한다: `string()`은 MySQL varchar(255)라 긴 글은 `text_null`.
- `domain/` — GraphQL과 분리된 계산·처리. 순수 함수 위주이고 단위 테스트가 같이 있다.
  - `billing.rs` 카드 정산 주기(결제월 M 청구서의 마감일 = (M+offset)월 closing_day, 결제일 주말 보정, 할부 분할)
  - `benefits.rs` / `card_report.rs` 전월실적·혜택(건별 → 항목 월한도 → 통합한도 날짜순 누적)
  - `summary.rs` 월 요약(시트와 같은 소비·월잔액 규칙), `funds.rs` 여유자금, `recurring.rs` 예정 거래 생성
  - `ingest.rs` 자동 입력(중복 방지 → 결제수단 해석 → 분류 추천 → 예정 매칭), `sms.rs` 승인 문자 파서
  - `import.rs` 정규화 JSON 가져오기
  - `split.rs` 거래 분할(한 결제를 두 장부에 — 자식이 `split_parent_id`로 부모를 가리킴, 결제 속성 동기화·금액 재분배·합치기)
  - `legacy_plan.rs` 예전 지출계획(월 수입·배분·합계 제외)을 정기수익 반복 수입·장부 이체 반복·장부로 옮기는 규칙 (마이그레이션 `m20261120_000007`과 `import.rs`가 공용)
- `mcp/` — AI용 MCP 서버 `/api/mcp`(조회 전용 도구 7개, 세션 없는 JSON-RPC). `tools.rs`는 요청 계정으로 GraphQL 문서를 그대로 실행해 이름·`kind`를 붙여 돌려준다(규칙을 다시 만들지 않는다). `auth.rs`는 OpenAI Dots·ChatGPT용 OAuth 2.1 인가 서버(동적 등록·`/oauth/authorize` 승인 화면·PKCE S256·리프레시 교체, `oauth_clients`·`oauth_grants`, 인가 코드는 메모리)와 `/api/mcp` 인증을 맡는다. 로컬에서도 API와 같은 계정별 토큰을 검증한다(`Auth::from_api_token`). OAuth 토큰은 MCP에만 쓰인다.
- `graphql/` — 도메인별 Query/Mutation을 `MergedObject`로 합침. 요청마다 `Lookup`(작은 테이블 캐시)을 `request.data`로 넣는다. 뮤테이션 후엔 `lookup(ctx).invalidate()`.
- `routes.rs` — `/api/graphql`(POST JSON), `/api/ingest`(JSON·text/plain) — 둘 다 `Auth` 가드, `/api/ingest/options`(GET, `Auth` — 안드로이드 규칙의 장부·카테고리·결제수단 선택 목록, 이름만), `/api/session`·`/api/logout`, Google 로그인 `/api/auth/google`(state·PKCE를 암호화 쿠키 `cashbook_oauth`, SameSite=Lax) → `/api/auth/google/callback`(코드 교환·userinfo는 `oauth.rs`, 계정 찾기·만들기는 `domain/users.rs`), SPA 서빙. `auth.rs` — 세션(암호화 쿠키 `v2:계정id:시각`, SameSite=Strict) + API 토큰(SHA-256 해시, 계정마다, 자동 입력·GraphQL 모두). `Auth` 가드는 계정 id와 관리자 여부(`CASHBOOK_ADMIN_EMAILS`·`CASHBOOK_OWNER_EMAIL`)를 돌려주고, Origin≠Host 요청을 403으로 막는다. Google 로그인 설정(`CASHBOOK_GOOGLE_CLIENT_ID`·`_SECRET`·`CASHBOOK_PUBLIC_URL`)이 없으면 인증을 끄고 계정 id 1(관리자)로 동작하며 localhost Host만 받고, 비루프백 주소로는 시작을 거부한다. `CASHBOOK_OWNER_EMAIL` 계정이 처음 로그인하면 계정 id 1(기존 데이터)을 넘겨받고, 다른 계정은 새로 만들어 기본 장부·항목을 넣는다. 403 사유는 `ForbiddenReason`으로 요청 캐시에 남겨 catcher가 JSON으로 돌려준다.

## 놓치기 쉬운 것

- 계정: 계정별 테이블(장부·카테고리·지출계획·계좌·결제수단·반복 규칙·거래·API 토큰·MCP 연결 `oauth_grants`)은 `user_id`(users 외래 키)를 갖고, 조회·수정·삭제는 항상 `.of_user(uid)`(`entity::OfUser`)로 한정한다. GraphQL 리졸버는 `graphql::uid(ctx)`, 모델의 하위 필드는 `self.user_id`, `Lookup`은 요청 계정 것만 담는다. 입력으로 받은 id(장부·카테고리·결제수단·계좌)도 그 계정 것인지 확인한다. 새 행에는 `user_id`를 꼭 넣는다(빠지면 `before_save`가 거절하고, DB 기본값 0은 외래 키 오류). 예정 거래 생성(`ensure_planned`)만 모든 계정의 규칙을 돌고 만든 거래는 규칙의 계정 것이다. 이름 유일성(장부·결제수단)과 자동 입력 중복 방지 키는 계정 안에서만. id 1은 계정 기능 이전 데이터의 계정이고 인증 없는 로컬 실행도 이 계정이다. SQLite 테이블을 다시 만드는 마이그레이션은 외래 키를 끄고 한 트랜잭션으로(`db::connect`가 SQLite 마이그레이션을 연결 하나로 돌린다, `m20261123_000013_users` 참고).
- 금액 부호: 지출 카테고리는 +지출/−환불, 수입 카테고리는 +수입. 지출 카테고리의 − 금액은 카드면 환불, 카드가 아닌 결제수단(현금·계좌이체 등)이면 정산(대신 내고 돌려받은 돈)으로 표시한다(`summary::tx_kind`, 계산은 같다). 카드 청구·결제수단 합계는 `summary::outflow()`(수입이면 부호 반전, 장부 이체는 0)를 쓴다.
- 장부 이체: `transfer_ledger_id`가 있는 거래 한 행 = `ledger_id`에서 그 장부로 옮긴 돈(항목·결제수단 없음, 반복 규칙도 같은 컬럼). 소비·수입이 아니라 `summary::classify(tx, cats, ledger_id)`가 보는 장부 기준으로 받은/보낸 이체로 나누고, 전체 장부 합계·카드·여유자금·추천(`ingest::history`)에서는 뺀다. 장부를 정한 조회(`transactions` 필터, `monthlySummary`, `recurringRules`)는 받은 이체(`transfer_ledger_id = 장부`)도 함께 가져온다 — 장부별로 거래를 읽는 경로를 새로 만들면 받은 이체를 빠뜨리지 않는다. 월잔액 = 수입 + 받은 이체 − 소비 − 보낸 이체 − 배분. 지출계획의 월 수입(`INCOME`)과 카테고리 '합계 제외'는 없어졌다(정기수익 반복 수입, 장부 분리로 대체). 웹 표시는 `lib/transfer.ts`.
- 반복 규칙이 이번 달 이후에 만든 항목은 상태와 관계없이 삭제하면 SKIPPED로 남긴다(유니크 `(recurring_rule_id, recurring_month)` 자리를 비우면 `ensure_planned`가 다시 만든다). 규칙 수정 시 이번 달 이후 PLANNED만 다시 만든다.
- 사용 중인 카테고리/결제수단 삭제는 보관(archived) 처리. 결제수단 보관 시 그 결제수단의 반복 규칙을 끄고 이번 달 이후 예정분을 지운다.
- 여유자금은 결제 계좌가 여유자금 제외 계좌인 카드의 대금·예정 출금을 빼지 않는다(`CardDue.counted`). 혜택 환불은 그 달에 받은 혜택까지만 되돌린다.
- 거래 분할: 부모 + 자식(`split_parent_id`) 금액의 합이 실제 결제. 확정 거래만 나눈다(예정은 반복 규칙이 지우고 다시 만들어 짝이 깨짐). 묶음의 날짜·결제수단·할부·실적 제외·상태는 `split::sync_payment_fields`로 맞추고, 금액을 고치면 짝이 차액을 맡는다(`split::rebalance`). 혜택 지정은 부모에 두고(`benefit_owner`), 카드 실적·혜택은 묶음을 한 건으로 계산한다(`card_report::card_txs`). 묶음 거래는 장부 이동·상태 변경을 막고, 삭제는 합친 뒤 결제 전체를 지운다 — 거래를 지우거나 상태를 바꾸는 경로를 새로 만들면 분할 묶음을 먼저 처리한다. 웹의 분할 판단·합계·금액 규칙은 `lib/split.ts`(서버 `split::check_part`와 같게).
- 카드 상품: 전월실적 목표·구간·혜택·연회비는 계정 공통인 `card_products`에 있고(혜택·구간은 `card_product_id`), 카드(`payment_methods.card_product_id`)가 상품을 고른다. 누구나 만들고, 고치기·지우기는 만든 계정(`created_by`)과 관리자만(`card_product::can_edit`), 고른 카드가 있으면 못 지운다. 상품을 고치면 그 상품을 쓰는 모든 계정의 실적·혜택이 바뀌고 지운 혜택은 모든 계정의 거래·반복 규칙에서 빠진다. GraphQL `PaymentMethod`의 `productName`/`monthlyTarget`/`annualFee`/`benefits`/`tiers`는 상품 값을 돌려주는 계산 필드(안드로이드가 그대로 쓴다). 카드의 상품을 바꾸면 `prune_foreign_benefits`로 다른 상품 혜택 지정을 지운다. 카드 혜택을 검증하는 경로를 새로 만들면 결제수단의 `card_product_id`로 찾는다.
- 가족카드: `payment_methods.parent_id`가 본인 카드. 카드 상품(혜택·구간·실적 목표)은 본인 카드 것을 복사해 두고(`sync_family`), 실적·혜택은 본인 카드+가족카드 거래를 합쳐 계산하되 리포트의 `spending`·건수는 카드별(`card_report`의 `group_ids`). `cardsMonthly`는 기본으로 가족카드를 빼고(대시보드·안드로이드 전월실적), `includeFamily`일 때만 넣는다. 종류·결제 계좌·정산 일정·카드 상품은 서버가 본인 카드 값으로 덮어쓰고 본인 카드 수정 시 `sync_family`로 맞춘다. 가족카드 대금은 본인 카드로 청구: 본인 카드의 `statements`/`nextPayment`/`statementLines`는 가족카드 거래까지(`statement_card_ids`), 가족카드는 자기 이용분만, 여유자금(`funds::compute`)은 가족카드 거래를 본인 카드에 합치고 가족카드 `CardDue`는 만들지 않는다 — 청구서 함수(`card_statements` 등)는 넘겨받은 거래를 모두 넣으므로 호출하는 쪽에서 카드를 골라 넘긴다. 가족카드 아래 가족카드 금지, 가족카드가 있는 카드는 가족카드·비카드 종류로 못 바꾸고 삭제 대신 가족카드와 함께 보관. 본인 카드가 바뀌면 `prune_foreign_benefits`로 쓸 수 없는 혜택 지정을 지운다.
- 카드 혜택: 거래에 고른 혜택은 모두 더하고, `stackable`이 아닌 혜택은 거래당 하나만(`benefits::stacking_conflict`, UI는 `lib/benefits.ts`의 `toggleBenefit`). 혜택액은 `kind` 단위(할인 원·포인트 P·마일리지 마일)라 종류별로 합친다(`discountTotal`/`pointTotal`/`mileageTotal`, `benefitTotal` = 할인+포인트). 통합 한도 사용은 `limitUsed`(한도 없는·별도 한도 혜택 제외). 반복 규칙도 혜택을 고를 수 있고(`recurring_rule_benefits`, 검증은 거래와 같은 `card_benefits_of`), `ensure_planned`가 예정 거래의 `transaction_benefits`로 옮긴다. 규칙·거래 모두 결제수단이 바뀌면 다른 카드 혜택을 버린다.
- 프론트는 뮤테이션 성공 시 `queryClient.invalidateQueries()`로 전부 다시 읽는다(`api/hooks.ts`의 `useMutate`). `run()`은 실패해도 던지지 않고 토스트 후 `undefined`를 돌려주므로, 성공해야 하는 후속 동작은 결과를 확인한다.
- URL 쿼리 상태(`lib/month.ts`의 `useMonthParam`/`useQueryParam`)는 한 핸들러에서 여러 개를 바꿀 수 있게 항상 `window.location.search`에서 시작해 갱신한다.
- 가계부 그리드 편집은 blur로 끝나면 포커스를 옮기지 않는다(다른 칸을 누른 사용자 입력을 뺏지 않기). Enter/Tab/Esc일 때만 다음 칸으로 이동.
- MCP 도구(`mcp/tools.rs`)는 GraphQL 문서를 문자열로 들고 있다 — 그 도구가 쓰는 GraphQL 필드(월 요약·카드 실적·여유자금·거래 필터·청구서·반복 규칙)를 바꾸면 도구도 맞추고 `cargo test mcp::`로 확인한다.
- 안드로이드 앱의 대시보드·수동 입력·최근 내역은 GraphQL 문서를 `android/.../book/Queries.kt`에, 응답 모양을 `BookModels.kt`에 따로 둔다 — 서버 GraphQL에서 그 필드(월 요약·카드 실적·여유자금·거래·`createTransaction` 입력·`updateTransaction`의 `TransactionPatch`)를 바꾸면 앱도 맞춘다. 최근 내역 고치기(`TxEditRules`)는 바뀐 필드만 보낸다. 장부를 바꾸면 그 장부의 같은 이름·종류의 항목을 고르고 없으면 미분류로 둔다. 장부 이체는 메모만, 분할 거래는 장부 이동 없이 결제수단을 묶음 단위로 바꿀 수 있다. 예전 데이터에는 서버가 거절하는 중복 불가 혜택 조합이 있을 수 있어 메모만 고칠 때는 혜택을 보내지 않는다. 수동 입력 검증(`EntryRules.toInput`)은 서버 `create_one`과 같게, 혜택 고르기는 웹 `toggleBenefit`과 같게 둔다. 차트 색은 웹 토큰 값을 `ui/BookUi.kt`의 `ChartColors`에 고정(기기 테마 색과 무관).
- 안드로이드 앱은 서버 `ingest`에 `text`(원문)를 항상 보내고 형식에서 뽑은 값만 명시 필드로 넣는다(서버 중복 방지는 원문 해시). 템플릿 문법을 바꾸면 `MessageFormatTest`와 `android/README.md` 표를 같이 고친다. 보낼 `card`는 `RuleMatcher.cardChoice`(카드별 결제수단 → 규칙 결제수단 → `{끝자리}` → `{카드}`) 한 곳에서 정한다. `/api/ingest/options` 응답 모양을 바꾸면 앱의 `ServerOptions`와 `CashbookApiTest.parseOptions`도 맞춘다.
- DB 이식성: `Expr::cust` SQL은 두 DB 공통 함수만, 나머지는 `db::sql`(`char_length`, `sum_i64` — MySQL SUM은 DECIMAL). ORDER BY 없는 순서는 DB마다 다르므로 결과 순서가 보이면 정렬을 명시(LIMIT 앞은 동점까지). 테스트는 인메모리 SQLite라 MySQL 차이는 잡지 못한다 — 쿼리를 바꾸면 MySQL에서도 확인.
- 차트 색은 dataviz 기준(이번 달=accent 파랑, 비교 맥락=회색, 2px 선, 툴팁·표 보기). 새 차트도 같은 규칙을 따른다.

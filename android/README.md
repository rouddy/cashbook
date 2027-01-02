# 가계부 자동 입력 (Android)

결제 앱의 **푸시 알림**에서 규칙에 맞는 원문을 골라 가계부 서버(`POST /api/ingest`)에 올리는 안드로이드 앱입니다. 직접 배포하는 문자 포함판은 카드 승인 SMS·장문(LMS/MMS)도 처리합니다.
휴대폰에서 바로 보는 **대시보드**, 지출·수입·장부 이체를 넣는 **수동 입력**, 들어온 거래를 이어서 보는 **최근 내역**도 있습니다
(가계부 GraphQL `POST /api/graphql`, 자동 입력과 같은 토큰).

- Kotlin · Jetpack Compose(Material3) · WorkManager · DataStore · kotlinx.serialization
- minSdk 29 (Android 10), target/compile SDK 37, AGP 9.5 · Gradle 9.6 · Kotlin 2.4

## 빌드·설치

| Flavor | 앱 ID | 자동 입력 |
|---|---|---|
| `play` (Google Play, 기본) | `com.rouddy.cashbook.relay` | 앱 알림. 기본 문자 앱과 SMS 배달 수신기를 등록한 앱은 알림 선택·수집 대상에서 제외 |
| `withSms` (원스토어·직접 배포) | `com.rouddy.cashbook.relay` | 앱 알림, SMS·MMS 수신, 받은 문자에서 번호·샘플 선택 |

Android는 앱 ID가 같은 두 판을 하나의 앱으로 인식합니다. 서명 키가 같고 버전 코드가 기존 설치 이상이면 기존 앱을 교체하고 API 토큰·규칙·기기 내 기록을 이어서 사용할 수 있습니다.

```bash
cd android
./gradlew assembleDebug                             # 기본 Play판 APK
./gradlew :app:installPlayDebug                     # 연결된 기기에 Play판 설치
./gradlew :app:testPlayDebugUnitTest :app:lintPlayDebug
./gradlew :app:bundlePlayRelease                    # Play Console 제출용 AAB
./gradlew -PenableSmsFlavor=true :app:assembleWithSmsRelease
./gradlew -PenableSmsFlavor=true :app:testWithSmsDebugUnitTest :app:lintWithSmsDebug
```

AAB는 `app/build/outputs/bundle/playRelease/app-play-release.aab`, APK는 `app/build/outputs/apk/<flavor>/<debug|release>/cashbook_<flavor>_<versionName>_<versionCode>.apk`에 생깁니다.
`ANDROID_HOME` 또는 `local.properties`의 `sdk.dir`로 Android SDK를 지정합니다. Android Studio에서 `android/`를 열면 기본 변형은 `playDebug`입니다. 문자 포함판도 선택하려면 로컬 Gradle 속성에 `enableSmsFlavor=true`를 설정하고 동기화한 뒤 **Build Variants**에서 `withSmsDebug`를 선택하세요.

릴리스 서명은 환경 변수 또는 `~/.gradle/gradle.properties`의 `CASHBOOK_KEYSTORE_FILE`, `CASHBOOK_KEYSTORE_PASSWORD`, `CASHBOOK_KEY_ALIAS`, `CASHBOOK_KEY_PASSWORD`로 설정합니다. 키를 생략하면 서명 없는 결과물이 생성됩니다.
CircleCI의 `android-apk` 작업은 설정한 키로 서명한 Play AAB(`bundle/`)와 문자 포함 APK(`apk/`)를 보관합니다.
원스토어에 출시할 때는 `master` 빌드의 `android-apk` → **Artifacts**에서 `apk/cashbook_withSms_<versionName>_<versionCode>.apk`를 내려받습니다. ONEconsole의 상품 화면에서 APK를 등록하고 검증을 요청합니다. [ONEconsole](https://dev.onestore.net/) · [상품 등록 및 업데이트 안내](https://onestore-dev.gitbook.io/dev/help/faq/apps)

## Google Play 출시 준비

1. Play Console에서 Play판 앱 ID를 확인하고 Play 앱 서명을 설정합니다. 업로드 키로 서명한 `app-play-release.aab`를 내부 테스트 트랙에 올리세요. 다음 번들부터는 `android/app/build.gradle.kts`의 `versionCode`를 이전 업로드보다 높입니다. [앱 서명](https://developer.android.com/studio/publish/app-signing?hl=ko) · [출시 준비](https://support.google.com/googleplay/android-developer/answer/9859348?hl=ko)
2. 설정 → 권한 → **알림 사용**에서 사용자가 안내에 동의한 뒤 시스템 알림 접근을 켭니다. 두 조건이 갖춰져야 제목·본문을 읽습니다. **동의 철회**는 새 알림 수집을 중지하고 메모리의 최근 샘플을 비웁니다. 대시보드·수동 입력은 동의 없이 사용할 수 있습니다. [고지와 동의](https://support.google.com/googleplay/android-developer/answer/11150561?hl=ko)
   설정 → API 토큰에서 개인정보처리방침과 이용약관을 브라우저로 열 수 있습니다. Play Console에 등록할 개인정보처리방침 URL은 `https://cashbook.ster.pe.kr/privacy.html`이며, 이용약관 URL은 `https://cashbook.ster.pe.kr/terms.html`입니다. 웹 배포 후 로그인하지 않은 브라우저에서 두 주소를 확인합니다.
3. 현재 권한 화면은 배터리 최적화 예외를 직접 요청합니다. Play판은 WorkManager 재시도와 일반 배터리 설정으로 충분한지 먼저 시험하고, 충분하면 직접 요청 권한과 동작을 제거하세요. [Doze와 앱 대기](https://developer.android.com/training/monitoring-device-state/doze-standby?hl=ko)
4. 실제 서버 전송과 저장을 기준으로 **데이터 보안** 및 **금융 기능** 양식을 작성하세요. 앱에서 계정 생성을 제공하거나 웹 가입으로 연결하는 경우 앱 안과 웹에 계정·관련 데이터 삭제 요청 경로도 준비합니다. [데이터 보안](https://support.google.com/googleplay/android-developer/answer/10787469?hl=ko) · [금융 기능 신고](https://support.google.com/googleplay/android-developer/answer/13849271?hl=ko) · [계정 삭제](https://support.google.com/googleplay/android-developer/answer/13327111?hl=ko)
5. 스토어 설명·스크린샷에는 Play판의 앱 알림 기반 자동 입력과 수동 입력을 보여 주세요. **앱 액세스 권한**에는 가상 거래가 들어 있는 심사용 계정의 API 토큰과 앱에 저장하는 순서를 제공하세요. 콘텐츠 등급·대상 연령·광고 여부도 작성합니다. 2023년 11월 13일 이후 개설한 개인 개발자 계정은 테스터 12명 이상이 연속 14일 비공개 테스트에 참여한 뒤 프로덕션 액세스를 신청합니다. [심사 준비](https://support.google.com/googleplay/android-developer/answer/9859455?hl=ko) · [개인 계정 테스트 요건](https://support.google.com/googleplay/android-developer/answer/14151465?hl=ko)

## 화면

하단 메뉴로 네 화면을 오갑니다. 화면마다 스크롤·입력 중인 값은 다른 화면에 다녀와도 남습니다.

| 화면 | 내용 |
|---|---|
| **대시보드** | 월 선택(◀ ▶)을 공유하는 가계부·카드 탭. 가계부 탭에서 장부와 3·6·12개월 평균 기간을 선택하고, 소비·수입·월잔액(예정 반영 값 포함), 예상 소비와 예산 비교, 일별 누적 소비(차트·표), 예정 거래(지난 미확정 + 앞으로 7일, 확정·건너뛰기), 카테고리별 소비를 봅니다. 월별 소비 추이는 최근 12개월의 확정·예정 소비를 합산하며 카테고리 필터와 표 보기를 지원합니다. 카드 탭에는 선택한 달의 카드 실적(목표·혜택·한도)과 오늘 기준 여유자금·다가오는 카드 결제가 표시됩니다. |
| **수동 입력** | 지출 / 수입 / 장부 이체. 금액(지출은 환불·취소), 내용(과거 내용을 고르면 장부·항목·결제수단·혜택을 채움), 날짜, 장부(이체는 보내는·받는 장부), 항목, 결제수단, 할부(신용카드), 카드 혜택·전월실적 제외(카드), 구성원, 메모, 확정/예정 |
| **최근 내역** | 확정 거래를 날짜 최신순으로 30건씩 이어서 불러옵니다(끝 가까이 내리면 다음 쪽). 맨 위 체크 **자동 입력만**(입력 경로가 자동 입력 API인 거래)·**미분류만**(항목이 없는 거래, 장부 이체 제외. 항목을 정하면 목록에서 빠짐)은 함께 걸 수 있고 마지막 상태를 기기(SharedPreferences)에 둡니다. 거래를 누르면 원문을 확인하고 **장부·항목·결제수단·카드 혜택·메모**를 수정할 수 있습니다. 장부를 바꾸면 같은 이름과 종류의 항목을 고르고, 없으면 미분류로 둡니다. 결제수단은 비울 수 있고, 바꾸면 새 결제수단에서 쓸 수 있는 혜택만 남습니다. 수입 항목에는 혜택을 지정할 수 없습니다. 분할 결제의 결제수단과 혜택은 묶음 전체에 적용되며 장부는 고정됩니다. 장부 이체는 메모만 수정할 수 있습니다. 저장하지 않고 닫으면 수정한 내용이 취소됩니다. |
| **설정** | 탭 **API 토큰** / **권한** / **규칙**(자동 업로드 스위치·규칙 목록) / **업로드 기록**. 토큰 미등록·필요한 권한 없음·업로드 실패가 있으면 하단 메뉴와 탭에 표시 |

대시보드·수동 입력·최근 내역은 화면이 다시 보일 때와, 이 앱에서 거래를 넣거나 자동 입력 업로드가 성공했을 때 다시 읽습니다(아래로 당겨 새로 고침도 됨).

## 처음 설정

1. **API 토큰**(설정 → API 토큰): `https://cashbook.ster.pe.kr`의 웹 설정 → API 토큰에서 발급한 토큰을 저장합니다.
   자동 입력과 대시보드·수동 입력·최근 내역은 이 주소에 연결하고 같은 토큰을 씁니다. **토큰 확인**은 자동 입력 규칙에 필요한 목록을 읽어 인증을 확인합니다.
   업데이트 전에 같은 서버에 연결했다면 토큰을 그대로 쓸 수 있습니다. 다른 서버를 사용했다면 고정 서버에서 발급한 토큰을 등록하세요.
2. **권한**(설정 → 권한): 필요한 것만 허용합니다.
   | 항목 | 필요한 경우 |
   |---|---|
   | 문자 받기 (`RECEIVE_SMS`) | 문자 포함판의 문자 규칙 |
   | 문자 읽기 (`READ_SMS`, `RECEIVE_MMS`) | 문자 포함판의 장문(LMS) 승인 문자, "받은 문자에서 번호 고르기", 샘플 가져오기 |
   | 알림 접근 | 앱 알림 규칙 |
   | 배터리 최적화 제외 | 권장 (제조사 절전으로 알림 서비스가 멈추는 것 방지) |
   | 알림 표시 | 업로드 실패 알림 (선택) |

   Android 13 이상에서 APK를 직접 설치하면 알림 접근·문자 권한이 "제한된 설정"으로 막힐 수 있습니다.
   **앱 정보 → ⋮ → 제한된 설정 허용** 후 다시 허용하세요(adb로 설치하면 해당 없음).
3. **규칙 추가**(설정 → 규칙의 오른쪽 아래 버튼) → 앱 알림 규칙을 만듭니다. 문자 포함판에서는 문자 규칙도 고를 수 있습니다.

## 규칙

설정 → 규칙 탭의 목록이 규칙 목록입니다. 각 출처(앱 알림, 문자 포함판의 문자)에서 **위에서부터** 맞춰 보아 처음 맞는 규칙을 씁니다
(⋮ → 위로/아래로). 스위치로 규칙마다 켜고 끕니다.

새 규칙은 발신 조건과 형식을 가계부 서버에 저장합니다. 앱 알림은 설치된 앱을 고르면 패키지 ID로 서버 규칙을 조회합니다.
문자 포함판에서는 **이름으로 서버 규칙 찾기**를 사용합니다. 내 규칙과 관리자가 공개한 규칙을 찾아 **가져오기**를 누른 뒤
**기기에 저장**을 누르거나, **새 규칙 만들기**로 직접 작성해 **서버에 저장**합니다.

규칙을 켜거나 끈 상태, 적용 순서, 시험 샘플, 장부·카테고리·결제수단 지정은 기기에 저장합니다.
업데이트 후 기존 앱 알림 규칙은 유효한 API 토큰과 네트워크 연결이 있으면 자동으로 서버에 올라갑니다.
기존 문자 규칙은 기기에 남으며 규칙 편집 화면에서 이름을 지정해 서버에 저장할 수 있습니다. 기기에서 내가 올린 규칙을 삭제하면
서버의 업로더 연결이 해제됩니다. 관리자는 웹 **설정 → 자동 입력 규칙 → 규칙 관리**에서 공개 여부를 바꾸고 연결이 해제된 규칙을 삭제할 수 있습니다.

| 항목 | 문자 규칙 | 앱 알림 규칙 |
|---|---|---|
| 대상 | 보내는 번호 여러 개 (비우면 모든 번호). 직접 입력하거나 **받은 문자의 번호 목록**에서 고름 | **설치된 앱 목록**에서 고름 (최근 알림이 온 앱이 위에) |
| 추가 조건 | 본문에 포함할 단어 (쉼표로 여러 개, 하나라도 있으면) | 알림 제목에 포함할 글자 (카카오톡처럼 여러 곳의 알림이 오는 앱) + 포함할 단어 |
| 맞춰 볼 원문 | 문자 본문 (`[Web발신]`은 무시) | `제목\n본문` |

### 형식

- **템플릿** — 샘플을 붙여 넣고 바뀌는 부분을 항목으로 바꿉니다. 칩을 누르면 커서 위치에 들어갑니다.

  | 항목 | 맞는 값 | 서버로 보내는 필드 |
  |---|---|---|
  | `{금액}` | `12,500`, `12500` | `amount` |
  | `{가맹점}` | 한 줄 안의 글자 (마지막 항목이거나 `{*}` 앞이면 줄 끝까지) | `merchant` |
  | `{날짜}` | `10/23`, `10.23`, `2026-10-23`, `26.10.23`, `10월 23일` (연도가 없으면 올해, 일주일 넘게 미래면 작년) | `date` |
  | `{시각}` | `12:34`, `12:34:56` | (보내지 않음, 시험 화면에만 표시) |
  | `{할부}` | `일시불`, `03개월` | `installmentMonths` |
  | `{카드}` | 한 줄 안의 글자 | `card` (카드별 결제수단·규칙의 결제수단·숫자로 된 `{끝자리}`가 없을 때) |
  | `{끝자리}` | 숫자 또는 `*`로 된 4자리 (`1234`, `1*2*` 등) | 숫자 4자리만 `card`의 자동 후보로 사용. 가려진 값은 카드별 결제수단을 고르는 데 사용 |
  | `{*}` | 아무 글자나 건너뜀 (줄바꿈 포함) | — |

  항목 밖의 글자는 그대로 맞춰 보고, 공백·줄바꿈은 있어도 없어도 맞습니다. 원문의 일부만 맞아도 됩니다.
  예: `{카드}({끝자리})승인 {*} {금액}원({할부}){날짜} {시각} {가맹점} 누적{*}`
  → `신한카드(1234)승인 홍*동 12,500원(일시불)10/23 12:34 스타벅스 누적1,234,567원`
- **정규식** — Java 정규식의 이름 있는 그룹 `(?<amount>…)`, `merchant`, `date`, `time`, `installment`, `card`, `last4`.
- **서버 해석** — 원문만 보내고 서버의 카드 승인 문자 해석(`server/src/domain/sms.rs`)을 씁니다. 광고 문자도 금액이 있으면 거래가 되므로 "포함할 단어"(예: `승인`)로 거르세요.

옵션
- **형식이 맞지 않아도 원문 보내기**: 끄면(기본) 대상 번호/앱에서 왔지만 형식이 맞지 않는 메시지는 보내지 않고 기록에 "건너뜀"으로 남깁니다. 기록에서 "원문 보내기"로 따로 보낼 수 있습니다.
- **취소/환불 문자 형식**: 이 규칙으로 보내면 `cancel: true`(음수 금액). 승인 규칙보다 위에 두세요. (서버도 원문에서 "승인취소" 같은 말을 찾아 취소로 봅니다.)
- **서버로 보낼 값**: 결제수단, 장부, 카테고리. 가계부 서버에서 받은 목록(`GET /api/ingest/options`, 보관한 항목 제외)에서 고릅니다.
  비우면 서버가 원문·과거 내역으로 찾습니다. 목록은 규칙 화면을 열 때마다 새로 받고(⟳로 다시 받기), 마지막으로 받은 목록을 기기에 두어
  서버에 연결되지 않을 때 씁니다. 목록을 한 번도 받지 못했으면 이름을 직접 입력합니다.
  기본 장부가 아닌 장부의 카테고리를 고르면 장부도 같이 정해지고, 장부를 바꾸면 그 장부에 없는 카테고리는 비워집니다.
- **카드별 결제수단**: 한 규칙으로 같은 카드사의 여러 카드 알림을 받을 때, 형식에서 뽑은 `{카드}`·`{끝자리}` 값에 따라 결제수단을 고릅니다.
  줄마다 "카드 값"과 결제수단을 정하고, 뽑은 값에 카드 값이 들어 있으면(공백·대소문자 무시) 그 결제수단을 보냅니다.
  여러 줄이 맞으면 더 긴 카드 값의 줄을 쓰므로 순서는 상관없습니다(예: `신한` → A, `Deep Dream` → B면 `신한카드 Deep Dream`은 B).
  `1*2*`처럼 가려진 끝자리는 별표까지 카드 값에 그대로 입력합니다. 맞는 줄이 없으면 위의 결제수단(비었으면 숫자 4자리인 `{끝자리}` → `{카드}`)을 씁니다.
  시험 샘플에서 뽑힌 값은 "샘플의 '…' 추가"로 바로 줄을 만들 수 있고,
  시험 결과에 어떤 줄로 결제수단이 정해졌는지 보입니다. 서버 해석 방식에는 뽑은 값이 없어 쓰지 않습니다.

규칙 화면 아래 **시험**에 샘플을 넣으면(또는 받은 문자/최근 알림에서 가져오면) 뽑히는 값과 실제로 보낼 JSON을 바로 보여 줍니다.

### 서버로 보내는 내용

```json
{"text": "<받은 원문>", "amount": 12500, "merchant": "스타벅스", "date": "2026-10-23",
 "installmentMonths": 1, "card": "1234", "cancel": true, "ledger": "…", "category": "…"}
```

`text`는 항상 보내고 나머지는 형식에서 뽑힌 값·규칙에 적은 값만 넣습니다. 서버는 명시 필드를 먼저 쓰고 빠진 값은 원문에서 찾으며,
같은 원문은 해시로 중복을 막습니다(`duplicate: true` → 기록에 "중복"). 같은 결제를 문자와 앱 알림 두 규칙으로 함께 받으면 원문이 달라 두 건이 되니 한쪽만 쓰세요.

## 동작

```
SMS_RECEIVED ─────────┐
WAP_PUSH(장문) → MmsWorker(받은편지함에서 본문 읽기) ─┤
NotificationListenerService ──┘
        → RuleMatcher(규칙·형식) → 기록(history.json, 원문 중복 무시) → UploadWorker → POST /api/ingest
```

- **문자 포함판의 장문(LMS)**: `[Web발신]` 승인 문자는 길면 LMS(MMS)로 와서 SMS 방송이 없습니다. 장문 도착 신호(WAP push)를 받으면
  기본 문자 앱이 내려받아 저장한 본문을 문자 저장소에서 읽습니다(`READ_SMS` 필요). 처음 허용할 때 그 전 메시지는 건너뜁니다.
- **RCS(채팅+)** 메시지는 문자 저장소·방송으로 오지 않습니다. 문자 포함판에서는 문자 앱(삼성 메시지·Google 메시지)을 **앱 알림 규칙**으로 고르고 제목에 보낸 사람을 넣으세요.
- **업로드**: WorkManager가 네트워크가 있을 때 바로(긴급 작업) 보냅니다. 네트워크·서버 오류(5xx·408·429)는 30초부터 늘려 가며 10번까지 다시 시도하고,
  401·403·404·422 같은 오류는 바로 "실패"로 두고 알림을 띄웁니다. 설정 → 업로드 기록 탭에서 결과(입력된 금액·카테고리·결제수단·경고)와 원문·보낸 JSON을 보고 다시 보낼 수 있습니다.
- **기록**은 최근 300건(건너뜀은 30건)만 기기에 둡니다. 최근 알림 목록(샘플용)은 메모리에만 두고 앱이 다시 시작되면 지워집니다.
- **보안**: HTTPS만 허용합니다(`res/xml/network_security_config.xml`).
  토큰·기록은 앱 저장소에만 두고 백업·기기 이전에서 제외합니다. 요청에 `Origin`을 보내지 않으므로 서버의 교차 사이트 차단에 걸리지 않습니다.

### 배터리 최적화 예외 없이 자동 입력 검증

1. Play판에 테스트 계정의 API 토큰을 저장하고 Android 배터리 설정을 기본 **최적화** 상태로 둡니다. 알림 이용에 동의하고 알림 접근을 허용합니다.
2. 가상 결제 알림을 보내는 테스트 앱을 규칙으로 선택합니다. 제목을 `카드 결제 안내`, 본문을 `커피 테스트 결제 42원`, 템플릿을 `결제 {금액}원`으로 맞춥니다. 실행마다 ‘테스트’ 부분에 새 가맹점 이름을 써서 이전 실행과 구분합니다.
3. Wi-Fi와 모바일 데이터를 끄고 가계부 앱을 백그라운드에 둡니다. 화면이 꺼지고 기기가 절전 상태에 들어간 뒤 같은 알림을 두 번 보냅니다. 재연결 전에 업로드 기록에는 **대기** 한 건, 서버에는 해당 거래가 0건이어야 합니다.
4. 화면을 끈 채 네트워크를 복구합니다. WorkManager가 실행될 수 있도록 절전 유지보수 구간 또는 절전 해제를 기다립니다. 앱을 다시 열거나 ‘다시 보내기’를 누르기 전에 서버에 42원 거래가 정확히 한 건 생기는지 확인합니다. 같은 알림을 다시 보낸 뒤에도 한 건이어야 합니다.

Android 15 에뮬레이터에서 강제 Doze와 네트워크 단절·복구를 조합해 위 결과를 확인했습니다. 일부 테스트 문구는 Android가 민감 알림으로 분류해 본문을 가렸습니다. 실기기에서는 결제 알림 본문이 전달되는지 먼저 확인한 뒤 기종과 절전 설정을 함께 기록하세요. [Android 알림 보호](https://developer.android.com/about/versions/15/behavior-changes-all?hl=ko) · [Doze 시험 방법](https://developer.android.com/training/monitoring-device-state/doze-standby?hl=ko)

## 코드 구조

```
app/src/main/java/com/rouddy/cashbook/relay/
  RelayApp.kt              Application, Graph(Store·코루틴 범위)
  MainActivity.kt
  data/Models.kt, Store.kt 규칙·설정(config.json), 업로드 기록(history.json) — DataStore + JSON
  parse/MessageFormat.kt   템플릿/정규식 → 값 추출, 날짜·할부 해석
  parse/PhoneNumber.kt     발신 번호 정리(+82, 대표번호)
  ingest/RuleMatcher.kt    규칙 맞추기, 요청 JSON 만들기, 시험
  ingest/Ingestor.kt       받은 메시지 처리·다시 보내기
  ingest/UploadWorker.kt   서버 전송·재시도
  ingest/CashbookApi.kt    /api/ingest, 연결 확인, 응답 해석
  source/                  NotificationCaptureService
  # src/withSms/java/.../source/ 에 SmsReceiver, MmsReceiver, MmsWorker, MessageReader가 있다.
  data/UiPrefs.kt          화면 선택 상태(SharedPreferences): 최근 내역 "자동 입력만"·"미분류만", 대시보드 장부·평균 기간
  book/                    가계부 GraphQL: Queries(문서), BookModels(응답), BookApi(해석·오류 종류·BookRepository),
                           EntryForm(수동 입력 규칙·요청 JSON), TxEdit(최근 내역 고치기 — 바뀐 값만 보내는 patch), BookFormat(금액·날짜·이체 표시)
  ui/                      AppNav(하단 메뉴), DashboardScreen·DailyChart·BookUi(막대·차트 색), EntryScreen, RecentScreen,
                           SettingsScreen(탭: API 토큰) + PermissionsPane·RulesPane·HistoryPane, 규칙 편집, 앱/번호/샘플 선택
```

## 에뮬레이터로 시험

업로드를 시험할 때는 `https://cashbook.ster.pe.kr`의 테스트 계정에서 발급한 API 토큰을 사용합니다. 샘플 문자·알림이 거래로 등록될 수 있습니다.

```bash
# 1) 에뮬레이터에 Play판 설치 후 설정 → API 토큰에서 테스트 계정의 토큰 저장
cd android
./gradlew :app:assemblePlayDebug
adb -s emulator-5554 install -r app/build/outputs/apk/play/debug/cashbook_play_*.apk

# 2) 문자 수신도 시험할 때는 문자 포함판에 토큰을 저장하고 문자 규칙(15447200)을 설정
./gradlew -PenableSmsFlavor=true :app:assembleWithSmsDebug
adb -s emulator-5554 install -r app/build/outputs/apk/withSms/debug/cashbook_withSms_*.apk
adb -s emulator-5554 emu sms send 15447200 "신한카드(1234)승인 홍*동 12,500원(일시불)10/23 12:34 스타벅스 누적1,234,567원"

# 3) 알림 보내기 (앱 알림 규칙의 앱을 com.android.shell로)
adb -s emulator-5554 shell cmd notification post -t "카카오페이" test-tag "스타벅스 4,500원 결제 완료"
```

앱에서 알림 이용에 동의한 뒤, 두 판의 시스템 알림 접근은 `adb -s emulator-5554 shell cmd notification allow_listener com.rouddy.cashbook.relay/com.rouddy.cashbook.relay.source.NotificationCaptureService`로도 허용할 수 있습니다.
문자 포함판의 문자 권한은 `adb -s emulator-5554 shell pm grant com.rouddy.cashbook.relay android.permission.RECEIVE_SMS`로 허용합니다(`READ_SMS`·`RECEIVE_MMS` 동일).

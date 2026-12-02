# Cashbook 연결과 Cashbook MCP

**Cashbook 연결**로 가계부 조회 권한을 설정하고, **Cashbook MCP**에서 그 연결을 사용해 전월 카드 실적, 이번 달 남은 혜택, 다음 달 혜택 구간까지 부족한 실적을 조회합니다. ChatGPT 웹에서 연결을 등록합니다. 설치 후 사용 가능한 환경은 계정, 워크스페이스 권한, 플러그인 지원 범위에 따라 달라집니다.

## 소스 구성

| 폴더 | 내용 |
| --- | --- |
| [`cashbook-connection/`](cashbook-connection/) | **Cashbook 연결**의 매니페스트, 앱 참조 템플릿, OAuth 등록값 |
| [`cashbook-mcp/`](cashbook-mcp/) | **Cashbook MCP**의 매니페스트, 앱 참조 템플릿, 아이콘과 [카드 실적·혜택 브리핑 스킬](cashbook-mcp/skills/card-benefit-briefing/SKILL.md) |

두 폴더의 `.app.json.example`은 설치하는 사람이 자기 계정에서 만든 **동일한 Cashbook 앱 ID**를 참조하도록 구성되어 있습니다. OAuth로 승인한 읽기 권한은 해당 계정에 저장됩니다.

## 1. Cashbook MCP 서버 수동 등록 및 확인

[`cashbook-connection/registration.json`](cashbook-connection/registration.json)의 값을 ChatGPT 등록 화면에 입력합니다. 이 파일에는 서버 주소, 인증 방식, 읽기 권한 범위가 들어 있습니다.

1. [ChatGPT 웹의 플러그인 페이지](https://chatgpt.com/plugins)에서 **추가 → 사용자 지정 MCP 서버 추가**를 선택합니다. 이 메뉴는 커스텀 MCP 연결 권한이 있는 계정에 표시됩니다.
2. 이름은 `Cashbook 연결`, 서버 URL은 `https://cashbook.ster.pe.kr/api/mcp`, 인증 방식은 **OAuth**로 설정합니다. 직접 운영하는 Cashbook 서버를 이용한다면 해당 서버의 `/api/mcp` 주소를 입력합니다.
3. **고급 OAuth 설정**에서 등록 방식은 **동적 클라이언트 등록(DCR)**, 필수 권한 범위는 `cashbook:read`로 설정합니다. 화면의 안내를 확인하고 동의한 뒤 **플러그인으로 생성**을 누릅니다.
4. **Cashbook 연결로 계속**을 누르고, 조회할 가계부의 Google 계정으로 로그인해 읽기 권한을 허용합니다.
5. 플러그인 목록에서 방금 만든 **Cashbook 연결**의 상세 페이지를 열고 주소를 복사합니다. 이 주소는 `https://chatgpt.com/plugins/plugin_asdk_app_…` 형태입니다.
6. 새 채팅에서 `@Cashbook 연결`을 선택하고 **“이번 달 가계부를 요약해 줘”**라고 요청하면 연결 자체를 확인할 수 있습니다.

[Cashbook README의 OAuth 연결 안내](https://github.com/rouddy/cashbook/blob/master/README.md#ai-연결-mcp) · [ChatGPT 커스텀 MCP 연결 및 권한 안내](https://help.openai.com/en/articles/12584461-connecting-custom-mcp-servers-in-chatgpt)

### 이미 Cashbook MCP 서버를 수동으로 등록한 경우

같은 ChatGPT 계정과 워크스페이스에서 기존 연결을 재사용할 수 있습니다. `cashbook-connection/`의 소스나 ZIP 설치는 필요 없습니다.

1. 기존 연결에 OAuth 로그인을 완료하고, 새 채팅에서 등록할 때 지정한 이름(예: `@가계부`)을 선택해 **“이번 달 가계부를 요약해 줘”**라고 요청합니다. 가계부 조회만 필요하면 이 연결을 그대로 사용합니다.
2. 카드 실적·혜택 브리핑 스킬도 사용하려면 기존 연결의 플러그인 상세 URL을 복사하고 2단계로 이동합니다. 아래의 **Cashbook 연결**은 등록할 때 지정한 이름으로 읽으면 됩니다. ZIP으로 가져오는 경우에는 이 URL에서 가져온 `asdk_app_…` ID를 `cashbook-mcp/.app.json`에 넣습니다.

## 2. Cashbook 연결을 사용하는 브리핑 플러그인 가져오기

ChatGPT 웹의 Work 모드에서 `@Plugin Creator`를 선택하고 아래 요청을 보냅니다. GitHub 저장소 주소와 신규 또는 기존 연결의 **플러그인 상세 주소**를 넣습니다. Plugin Creator가 저장소를 열 수 있도록 필요한 경우 GitHub를 연결합니다.

> 이 GitHub 저장소 `<GitHub 저장소 URL>`의 `GPTPlugin/cashbook-mcp/`를 가져와 내 계정에 **Cashbook MCP**라는 비공개 클라우드 플러그인으로 저장해 줘. 의존하는 **Cashbook 연결**은 이미 내 계정에 등록했고, 상세 주소는 `<내 Cashbook 연결 상세 URL>`이야. 주소의 `plugin_asdk_app_…`에서 맨 앞 `plugin_`을 뗀 `asdk_app_…` ID를 `cashbook-mcp/.app.json.example`에 채워 `.app.json`으로 저장해 줘. 두 매니페스트에서 이 앱 파일을 참조하고, 기존 스킬과 아이콘을 포함해 줘.

생성된 플러그인 상세 페이지에서 등록한 **Cashbook 연결**(또는 직접 지정한 이름)과 `card-benefit-briefing` 스킬이 보이는지 확인하고 **플러그인 설치**를 누릅니다.

[등록된 MCP 연결을 참조하는 플러그인 패키징 안내](https://developers.openai.com/plugins/build/plugins)

### ZIP 파일로 직접 가져오기

워크스페이스의 플러그인 ZIP 업로드 권한이 있다면 ChatGPT 웹에서 다음 절차로 가져올 수 있습니다. 아래 파일 경로와 명령은 저장소 루트 기준입니다.

1. `GPTPlugin/cashbook-mcp/.app.json.example`을 같은 폴더에 `.app.json`이라는 이름으로 복사합니다.
2. `.app.json`의 `<YOUR_ASDK_APP_ID>`를 내 **Cashbook 연결** URL에서 가져온 `asdk_app_…` 값으로 바꿉니다. 파일의 `cashbook` 키와 `required` 값은 그대로 둡니다.
3. 저장소 최상위 폴더를 기준으로 아래 명령을 실행합니다. ZIP의 최상위에는 `plugin.json`과 `.app.json`이 들어갑니다.

   ```sh
   cd GPTPlugin/cashbook-mcp
   zip -r -X ../cashbook-mcp.zip plugin.json .codex-plugin/plugin.json .app.json skills assets
   ```

4. ChatGPT 웹에서 **관리 콘솔 → 대상 워크스페이스 → Plugins → Add → Upload plugin**으로 이동해 `GPTPlugin/cashbook-mcp.zip`을 업로드하고 설치합니다. 이 ZIP은 등록한 앱 ID를 참조하며, 사용하려면 해당 앱에 접근할 수 있어야 합니다.

[ChatGPT 플러그인 ZIP 업로드 안내](https://help.openai.com/en/articles/20001256-plugins-in-chatgpt)

### Cashbook 연결 소스를 ZIP으로 보관하는 경우

1단계에서 **Cashbook 연결**이 바로 생성되므로, 일반 설치에는 이 ZIP이 필요 없습니다. 등록된 앱을 참조하는 연결 패키지 자체를 보관하려면 `cashbook-connection/.app.json.example`을 `.app.json`으로 복사한 후 같은 `asdk_app_…` ID를 넣고 저장소 루트에서 아래 명령을 실행합니다. ZIP에는 앱 참조가 들어가며, 다른 계정의 OAuth 등록은 1단계에서 진행합니다.

```sh
cd GPTPlugin/cashbook-connection
zip -X ../cashbook-connection.zip plugin.json .codex-plugin/plugin.json .app.json
```

## 3. 설치 후 확인

같은 ChatGPT 계정과 워크스페이스에서 새 웹 채팅을 열고 `@Cashbook MCP`를 선택한 뒤 아래처럼 요청합니다.

> 이번 달 남은 카드 혜택과 다음 달 혜택 구간까지 부족한 실적을 알려줘.

플러그인이 연결을 요청하면 등록한 Cashbook 연결의 OAuth 승인을 완료합니다. 플러그인 상세 페이지에서 올바른 연결이 앱으로 표시되는지 확인합니다. 모바일에서 `@Cashbook MCP`를 선택할 수 있으면 같은 요청으로 동작을 확인합니다. **데스크톱 전용**으로 표시된 플러그인은 ChatGPT 데스크톱 앱에서 사용합니다.

[ChatGPT 플러그인과 모바일 지원 안내](https://learn.chatgpt.com/docs/plugins)

## GitHub에 올릴 때

두 폴더의 `.app.json.example`과 `cashbook-connection/registration.json`을 포함해 소스를 커밋합니다. 계정별로 생성하는 두 `.app.json` 파일과 두 ZIP은 `.gitignore`에 등록되어 있습니다. OAuth 토큰이나 Cashbook API 토큰은 소스, ZIP, README, 채팅 입력에 넣지 않습니다. 설치하는 사람은 각자 자신의 Cashbook 계정으로 로그인합니다.

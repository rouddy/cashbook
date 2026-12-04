# Cashbook MCP

Cashbook MCP는 가계부 읽기 전용 연결과 [카드 실적·혜택 브리핑 스킬](cashbook-mcp/skills/card-benefit-briefing/SKILL.md)을 한 플러그인에서 제공합니다. 연결할 때 조회할 가계부의 Google 계정으로 로그인하고 읽기 권한을 승인합니다.

## ChatGPT에서 비공개로 사용하기

1. [ChatGPT 플러그인 페이지](https://chatgpt.com/plugins)에서 **추가 → 사용자 지정 MCP 서버 추가**를 선택합니다. 이미 등록한 Cashbook 플러그인이 있으면 3단계에서 해당 플러그인을 선택합니다.
2. 이름은 `Cashbook MCP`, 서버 URL은 `https://cashbook.ster.pe.kr/api/mcp`, 인증 방식은 **OAuth**로 설정합니다. 고급 설정에서 **동적 클라이언트 등록(DCR)**과 필수 범위 `cashbook:read`를 지정합니다. **플러그인으로 생성**을 누르고 연결 화면에서 Google 로그인과 읽기 권한 승인을 완료합니다. 자체 호스팅 환경에서는 해당 서버의 `/api/mcp` 주소를 사용합니다.
3. ChatGPT Work에서 `@Plugin Creator`에 아래처럼 요청해 방금 생성했거나 이미 쓰고 있는 플러그인에 스킬을 추가합니다. 같은 이름의 플러그인이 있으면 커스텀 MCP로 만든 플러그인의 상세 주소를 함께 전달합니다.

   > 내가 등록한 Cashbook 커스텀 MCP 플러그인을 업데이트해 줘. `<GitHub 저장소 URL>`의 `GPTPlugin/cashbook-mcp/skills/card-benefit-briefing/SKILL.md`를 기존 플러그인의 스킬로 추가하고, 현재 MCP 연결을 그대로 사용해 줘.

4. 새 대화에서 해당 플러그인을 선택하고 “이번 달 남은 카드 혜택과 다음 달 혜택 구간까지 부족한 실적을 알려줘”라고 요청합니다. 연결이 필요한 경우 **연결**을 눌러 OAuth를 완료합니다.

이 경로에서는 ChatGPT가 커스텀 MCP를 등록할 때 플러그인 하나를 생성합니다. Plugin Creator가 그 플러그인에 스킬을 추가할 수 있으므로, 브리핑을 위한 플러그인을 따로 설치할 필요가 없습니다. 계정 또는 관리형 워크스페이스에서 커스텀 MCP 등록과 Plugin Creator 사용을 허용해야 합니다.

이전에 가져온 `Cashbook MCP`의 `.app.json`이 `Cashbook 연결`을 가리키는 경우, 가계부 조회는 그 등록에 의존합니다. 두 항목을 쓰던 계정에서도 기존 커스텀 MCP 플러그인에 스킬을 추가해 조회와 브리핑을 한 항목에서 사용할 수 있습니다.

[ChatGPT 커스텀 MCP 연결 안내](https://help.openai.com/en/articles/12584461-connecting-custom-mcp-servers-in-chatgpt) · [ChatGPT 플러그인 설치와 앱 연결](https://help.openai.com/en/articles/20001256-plugins-in-chatgpt)

## 디렉터리 배포용 패키지

[`cashbook-mcp/`](cashbook-mcp/)의 `plugin.json`, [`mcp.json`](cashbook-mcp/mcp.json), 스킬과 아이콘을 하나의 ZIP에 담습니다. `mcp.json`은 서버 URL과 OAuth 방식, DCR, `cashbook:read` 범위를 선언합니다. Cashbook 서버가 OAuth 메타데이터를 제공하므로 엔드포인트는 자동으로 검색됩니다.

`master` 푸시 후 CircleCI의 `cashbook-mcp-zip` 작업에서 **Artifacts → `mcp/cashbook_mcp_<버전>.zip`**을 내려받을 수 있습니다. 파일명의 버전은 `plugin.json`을 따릅니다. 로컬에서 ZIP을 만들려면 저장소 루트에서 아래 명령을 실행합니다.

```sh
cd GPTPlugin/cashbook-mcp
zip -X -FS ../cashbook-mcp.zip plugin.json mcp.json assets/cashbook.svg skills/card-benefit-briefing/SKILL.md
```

다른 개인 계정의 사용자가 별도 서버 등록 없이 **플러그인 설치 → 연결 → Google 로그인 및 승인**으로 진행하게 하려면 OpenAI Platform의 제출 포털에서 **With MCP**로 검토를 거쳐 디렉터리에 게시합니다. 위 ZIP은 제출용 초안으로 사용할 수 있습니다. ChatGPT의 일반 비공개 ZIP 가져오기에서는 MCP 선언이 데스크톱 전용으로 처리될 수 있으므로, 비공개 ChatGPT 웹 사용은 위의 기존 연결에 스킬을 추가하는 절차를 따릅니다.

[OAuth 패키징](https://developers.openai.com/plugins/build/plugins#configure-mcp-authentication) · [MCP 플러그인 제출](https://developers.openai.com/plugins/deploy/submission#configure-authentication-for-submission) · [가져온 플러그인의 데스크톱 전용 표시](https://help.openai.com/en/articles/20001504-importing-and-syncing-plugin-marketplaces-from-github)

OAuth 설정은 OpenAI 제출 포털용 확장입니다. Agent Plugins 1.0.0 기본 스키마 및 Codex CLI 0.172.0의 로컬 MCP 파서는 이 확장을 거부합니다. [기본 MCP 스키마](https://agent-plugins.org/schemas/1.0.0/mcp.schema.json) · [Codex CLI 파서](https://github.com/openai/codex/blob/rust-v0.172.0/codex-rs/codex-mcp/src/agent_plugin_config.rs)

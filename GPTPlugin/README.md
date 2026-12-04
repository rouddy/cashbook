# Cashbook MCP

Cashbook MCP는 가계부 거래와 카드 실적·혜택을 읽기 전용으로 조회합니다.

## ChatGPT 데스크톱에서 로컬 MCP로 연결하기

1. ChatGPT 데스크톱 앱에서 **설정 → MCP 서버 → 서버 추가**를 엽니다.
2. 이름을 `cashbook`, 유형을 **Streamable HTTP**, URL을 `https://cashbook.ster.pe.kr/api/mcp`로 입력합니다. 자체 호스팅 환경에서는 해당 서버의 `/api/mcp` 주소를 사용합니다.
3. 저장하고 **재시작**합니다. 서버 목록에서 `cashbook`의 **인증(Authenticate)**을 눌러 가계부의 Google 계정으로 로그인하고 읽기 권한을 승인합니다.
4. 새 Codex 대화에서 `/mcp`를 입력해 `cashbook` 연결을 확인합니다. “Cashbook에서 이번 달 가계부를 요약해 줘”라고 요청해 조회를 확인합니다.

Cashbook 서버가 OAuth 등록 주소와 `cashbook:read` 범위를 제공하므로 데스크톱에서는 이름, 유형, URL만 입력하면 됩니다. [ChatGPT 데스크톱 MCP 설정 안내](https://learn.chatgpt.com/docs/extend/mcp#configure-in-the-chatgpt-desktop-app)

## ChatGPT 웹에서 비공개 플러그인으로 사용하기

ChatGPT 웹에서 **Cashbook MCP**를 선택해 가계부를 조회하고 [카드 실적·혜택 브리핑 스킬](cashbook-mcp/skills/card-benefit-briefing/SKILL.md)을 쓰려면 커스텀 MCP 플러그인으로 등록합니다.

1. [ChatGPT 플러그인 페이지](https://chatgpt.com/plugins)에서 **추가 → 사용자 지정 MCP 서버 추가**를 선택합니다. 이미 커스텀 MCP 서버로 직접 등록한 **Cashbook MCP**가 있으면 3단계로 이동합니다.
2. 이름은 `Cashbook MCP`, 서버 URL은 `https://cashbook.ster.pe.kr/api/mcp`로 설정합니다. 인증 방식 항목이 표시되면 **OAuth**를 선택합니다. 고급 설정에 등록 방식과 범위 항목이 있으면 **동적 클라이언트 등록(DCR)**과 `cashbook:read`를 지정합니다. **플러그인으로 생성**을 누르고 연결 화면에서 Google 로그인과 읽기 권한 승인을 완료합니다. 자체 호스팅 환경에서는 해당 서버의 `/api/mcp` 주소를 사용합니다.
3. ChatGPT Work에서 `@Plugin Creator`에 아래처럼 요청해 방금 생성했거나 이미 쓰고 있는 플러그인에 스킬을 추가합니다. 같은 이름의 플러그인이 있으면 커스텀 MCP로 만든 플러그인의 상세 주소를 함께 전달합니다.

   > 내가 등록한 Cashbook 커스텀 MCP 플러그인을 업데이트해 줘. `<GitHub 저장소 URL>`의 `GPTPlugin/cashbook-mcp/skills/card-benefit-briefing/SKILL.md`를 기존 플러그인의 스킬로 추가하고, 현재 MCP 연결을 그대로 사용해 줘.

4. 새 대화에서 해당 플러그인을 선택하고 “이번 달 남은 카드 혜택과 다음 달 혜택 구간까지 부족한 실적을 알려줘”라고 요청합니다. 연결이 필요한 경우 **연결**을 눌러 OAuth를 완료합니다.

계정 또는 관리형 워크스페이스에서 커스텀 MCP 등록과 Plugin Creator 사용을 허용해야 합니다.

[ChatGPT 커스텀 MCP 연결 안내](https://help.openai.com/en/articles/12584461-connecting-custom-mcp-servers-in-chatgpt) · [ChatGPT 플러그인 설치와 앱 연결](https://help.openai.com/en/articles/20001256-plugins-in-chatgpt)

## OpenAI 제출 포털용 ZIP

[`cashbook-mcp/`](cashbook-mcp/)의 `plugin.json`, [`mcp.json`](cashbook-mcp/mcp.json), 스킬과 아이콘을 하나의 ZIP에 담습니다. `mcp.json`은 서버 URL과 OAuth 방식, DCR, `cashbook:read` 범위를 선언합니다. Cashbook 서버가 OAuth 메타데이터를 제공하므로 엔드포인트는 자동으로 검색됩니다.

`master` 푸시 후 CircleCI의 `cashbook-mcp-zip` 작업에서 **Artifacts → `mcp/cashbook_mcp_<버전>_submission.zip`**을 내려받을 수 있습니다. 파일명의 버전은 `plugin.json`을 따릅니다. 로컬에서 제출용 ZIP을 만들려면 저장소 루트에서 아래 명령을 실행합니다.

```sh
cd GPTPlugin/cashbook-mcp
zip -X -FS ../cashbook-mcp-submission.zip plugin.json mcp.json assets/cashbook.svg skills/card-benefit-briefing/SKILL.md
```

위 ZIP은 OpenAI Platform의 **With MCP** 제출용 초안입니다. 제출 포털에서 서버 연결과 검토를 거쳐 디렉터리에 게시하면 다른 개인 계정의 사용자도 **플러그인 설치 → 연결 → Google 로그인 및 승인**으로 진행할 수 있습니다. 일반 ZIP 가져오기에서는 `mcp.json`이 데스크톱 전용으로 처리될 수 있으며, 비공개 ChatGPT 웹의 OAuth 연결은 위에서 등록한 커스텀 MCP 앱을 사용합니다.

[OAuth 패키징](https://developers.openai.com/plugins/build/plugins#configure-mcp-authentication) · [MCP 플러그인 제출](https://developers.openai.com/plugins/deploy/submission#configure-authentication-for-submission) · [가져온 플러그인의 데스크톱 전용 표시](https://help.openai.com/en/articles/20001504-importing-and-syncing-plugin-marketplaces-from-github)

OAuth 설정은 OpenAI 제출 포털용 확장입니다. Agent Plugins 1.0.0 기본 스키마 및 Codex CLI 0.172.0의 로컬 MCP 파서는 이 확장을 거부합니다. [기본 MCP 스키마](https://agent-plugins.org/schemas/1.0.0/mcp.schema.json) · [Codex CLI 파서](https://github.com/openai/codex/blob/rust-v0.172.0/codex-rs/codex-mcp/src/agent_plugin_config.rs)

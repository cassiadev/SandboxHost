# SandboxHost Agent Rules
- Spec: 작업 전 docs/phase1-spec.md를 확인하고, 지시한 단계만 구현한 뒤 다음 지시를 기다린다.
- Architecture: 순정 MVI(StateFlow + Channel)만 사용하며, Orbit·Mavericks 등 외부 MVI 라이브러리는 금지한다.
- Layer Boundary: model, registry, contract, capability, presentation 패키지에 android.webkit.*, com.facebook.react.*, Context, WebView, JavaScriptReplyProxy를 절대 참조하지 않는다.
- Phase 1 Scope: React Native, Node, NDK 관련 의존성은 절대 추가하지 않는다.
- Web Security: file:// 로딩 금지(WebViewAssetLoader 사용), @JavascriptInterface 금지(WebViewCompat.addWebMessageListener 사용), 앱별 가상 Origin(https://{appId}.sandboxhost.local)을 강제한다.
- Gradle Hygiene: 기존 gradle-wrapper와 AGP·Kotlin·Compose 버전은 유지하고, libs.versions.toml 규격에 맞춰 최소 의존성만 추가한다.
- Test First: ViewModel과 Capability 로직은 순수 JVM 단위 테스트를 우선 작성하고 `./gradlew testDebugUnitTest` 통과를 확인한다.
- Device Policy: 실행 검증은 실기기(Physical Device) 기준이며, 에뮬레이터를 임의로 실행하지 않는다.
- Git Policy: 브랜치명에 AI 도구 접두사(claude/, codex/, antigravity/ 등)를 붙이지 않으며, 임의의 push나 파괴적 git 명령을 실행하지 않는다.
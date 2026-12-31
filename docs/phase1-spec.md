# SandboxHost — 확장 가능한 멀티 런타임 미니앱 호스트 사양서 (Phase 1 MVP)

## 1. 프로젝트 목표 및 확장 전략
단일 호스트 앱 안에서 여러 미니앱을 안전하게 격리·실행하고, 특정 미니앱의 통신 탈옥·데이터 유출·프로세스 크래시가 발생해도 호스트 앱이 생존하도록 만드는 Android Native MVP.

- **Phase 1 (이번 구현 범위)**: `RuntimeType.WEB_HTML` 런타임(WebView 샌드박스)만 실제 구현.
- **Phase 2 (추후 확장 예정)**: `RuntimeType.REACT_NATIVE` 런타임(Brownfield 동적 `.bundle`/`.hbc` 로딩 + TurboModule) 추가 예정.
- **주의**: Phase 1에서는 React Native, Node, NDK 관련 의존성을 절대 추가하지 말 것. 단, 아키텍처와 계약(Contract)은 Phase 2 런타임이 플러그인처럼 자연스럽게 붙을 수 있도록 런타임 중립적으로 설계할 것.

## 2. 기술 스택 및 아키텍처 제약 (필수)
- **플랫폼**: Android Native (Kotlin, Jetpack Compose, Coroutines/Flow, minSdk 29 / targetSdk 35+)
- **아키텍처**: 순정 **MVI** (`StateFlow` + `Channel` 직접 구현, Orbit/Mavericks 등 외부 MVI 라이브러리 금지)
    - 단방향 흐름: `HostIntent` -> `HostViewModel` (순수 reducer) -> `HostUiState` / `HostEffect`
    - **엄격한 의존성 경계**: `model`, `contract`, `presentation`, `registry`, `capability` 패키지 내부에는 `android.webkit.*` (및 추후 `com.facebook.react.*`) import를 일절 금지함.
    - `ViewModel`은 `WebView`, `Context`, `JavaScriptReplyProxy` 등 플랫폼/런타임 핸들을 절대 참조하지 않고, 오직 `appId`와 `requestId`(String)만 다룸.
- **Phase 1 Web 런타임 보안 금지선**:
    - `file://` 로딩 금지 -> 반드시 `WebViewAssetLoader` + 커스텀 `PathHandler` 사용
    - `@JavascriptInterface` 금지 -> 반드시 `WebViewCompat.addWebMessageListener` 사용
    - 미니앱별 Origin 격리를 위해 가상 HTTPS 도메인 사용 (`https://{appId}.sandboxhost.local/index.html`)
- **개발 및 검증 원칙**:
    - `HostViewModel`과 `Capability` 로직을 검증하는 **순수 JVM 단위 테스트를 우선 작성**
    - 동작 검증은 **실기기(Physical Device) 기준**으로 진행 (에뮬레이터 자동 실행 금지)
    - Git 브랜치 규칙 유지 (AI 도구명 접두사 금지)

## 3. 패키지 구조
com.cassiadev.sandboxhost
├── model/
│   └── MiniAppManifest.kt            # RuntimeType, MiniAppManifest, RuntimeTerminationReason
├── registry/
│   └── MiniAppRegistry.kt            # 설치/내장된 미니앱 매니페스트 조회
├── contract/
│   └── HostContract.kt               # MiniAppPhase, HostUiState, HostIntent, HostEffect
├── presentation/
│   └── HostViewModel.kt              # 런타임 무관 MVI 상태 머신
├── capability/                       # Phase 1(Web) & Phase 2(RN) 공용 네이티브 기능층
│   ├── CapabilityDispatcher.kt       # action 문자열 라우팅 및 결과 JSON 직렬화
│   ├── MediaStoreSaver.kt            # Base64 PNG -> MediaStore(IS_PENDING) 갤러리 저장
│   └── IsolatedStorage.kt            # appId 네임스페이스 강제 키-값 로컬 저장소
├── runtime/
│   ├── MiniAppRuntimeHost.kt         # 런타임 공통 계약 (reply 전달, 리소스 정리 등)
│   ├── web/                          # Phase 1: HTML WebView 런타임 카트리지
│   │   ├── SandboxPolicy.kt          # 허용 Origin, CSP 헤더, 차단 스킴 규칙
│   │   ├── SandboxWebViewClient.kt   # AssetLoader, 403 외부 통신 차단, 렌더러 크래시 감지
│   │   ├── WebMessageBridge.kt       # addWebMessageListener + requestId 응답 맵 관리
│   │   └── WebRuntimeContainer.kt    # Compose용 WebView 래퍼 및 생명주기/재생성 처리
│   └── rn/                           # Phase 2 예약 폴더 (Phase 1에서는 미구현)
└── ui/
└── HostScreen.kt                 # 미니앱 선택 바, 상태/차단 배지, runtimeType별 컨테이너 라우팅

## 4. 핵심 모델 및 MVI Contract

### 4-1. 매니페스트 모델 (`MiniAppManifest.kt`)
- `enum class RuntimeType { WEB_HTML, REACT_NATIVE }`
- `data class MiniAppManifest(val appId: String, val title: String, val runtimeType: RuntimeType, val entryPoint: String)`
- `data class RuntimeTerminationReason(val didCrash: Boolean, val detail: String)`

### 4-2. MVI Contract (`HostContract.kt`)
- `MiniAppPhase` (sealed interface):
    - `Idle`
    - `Loading(val manifest: MiniAppManifest)`
    - `Running(val manifest: MiniAppManifest)`
    - `Crashed(val manifest: MiniAppManifest, val reason: RuntimeTerminationReason)`
    - `UnsupportedRuntime(val manifest: MiniAppManifest)` (예: Phase 1에서 `REACT_NATIVE` 매니페스트 실행 시 노출)
- `HostUiState`:
    - `availableApps: List<MiniAppManifest>`
    - `phase: MiniAppPhase`
    - `blockedRequestCount: Int`
    - `isCapabilityBusy: Boolean`
- `HostIntent`:
    - `LaunchApp(val appId: String)`
    - `RuntimeReady(val appId: String)`
    - `SecurityEventBlocked(val target: String)`
    - `CapabilityRequested(val requestId: String, val action: String, val payload: String)`
    - `RuntimeTerminated(val reason: RuntimeTerminationReason)`
    - `RecoverRuntime`
- `HostEffect`:
    - `MountRuntime(val manifest: MiniAppManifest)`
    - `RemountRuntime(val manifest: MiniAppManifest)`
    - `DeliverCapabilityReply(val requestId: String, val jsonResult: String)`
    - `ShowToast(val message: String)`

## 5. 런타임 & 공용 기능 요구사항 (Phase 1)

### 5-1. 공용 Capability 계층 (`capability/`)
Phase 1에서는 `WebMessageBridge`가, Phase 2에서는 RN `TurboModule`이 동일한 JSON 프로토콜(`{"requestId", "action", "payload"}`)로 `HostIntent.CapabilityRequested`를 발행하고 `HostEffect.DeliverCapabilityReply`로 응답받음.
1. `SAVE_IMAGE`: Base64 PNG를 Android 10+ 무권한 `MediaStore`(`IS_PENDING` 1 -> 쓰기 -> 0, 예외 시 행 삭제)로 저장 후 결과 JSON 회신
2. `STORAGE_SET` / `STORAGE_GET`: 호스트가 현재 활성 `manifest.appId`를 네임스페이스 프리픽스로 강제 부여해 미니앱 간 데이터 격리 보장
3. `SHOW_TOAST`: `HostEffect.ShowToast` 발행

### 5-2. Web 런타임 샌드박스 (`runtime/web/`)
- 가상 도메인 `https://{appId}.sandboxhost.local/`로 `manifest.entryPoint` 서빙 (Path Traversal `..` 차단)
- `shouldInterceptRequest`: 허용된 가상 도메인 외 모든 외부 요청을 `403` 빈 응답으로 차단 + `SecurityEventBlocked` 발행
- 응답 헤더 `Content-Security-Policy: default-src 'self' 'unsafe-inline' data: blob:; connect-src 'none';` 적용
- `shouldOverrideUrlLoading`: 외부 URL 이동 및 `intent://`, `tel:`, `file://` 스킴 전면 차단
- `WebMessageBridge`: `SandboxHostBridge` 등록, `isMainFrame == true` 및 허용 Origin 일치 시에만 수락. `pendingReplies` 맵은 런타임 재마운트/파기 시 반드시 `clear()`
- `onRenderProcessGone`: `true` 반환 후 `RuntimeTerminated` 발행 -> `RemountRuntime` 수신 시 죽은 WebView를 부모에서 제거 후 `destroy()`, 새 인스턴스로 재마운트

### 5-3. 내장 테스트 매니페스트 및 QA 미니앱
`MiniAppRegistry`에 아래 3개 항목 등록:
1. `qa-lab` (`WEB_HTML`, `miniapps/qa-lab/index.html`):
    - 외부 유출 시도 (`fetch`, `navigator.sendBeacon`, 숨김 `img`) -> 차단 카운트 증가 검증
    - 스킴 탈옥 시도 (`intent://`, 외부 리다이렉트) -> 차단 검증
    - `STORAGE_SET` / `STORAGE_GET` -> 앱 간 격리 검증
    - 캔버스 PNG 생성 후 `SAVE_IMAGE` 호출 -> 갤러리 반영 검증
    - 메모리 폭주 버튼 (대용량 ArrayBuffer 반복 할당) -> 렌더러 크래시 및 호스트 생존·복구 검증
    - 최하단 입력창 -> Edge-to-Edge `WindowInsets` IME 키보드 가림 여부 검증
2. `qa-lab-b` (`WEB_HTML`, `miniapps/qa-lab-b/index.html`): `qa-lab`이 저장한 키 읽기 시도를 통해 네임스페이스 격리 교차 검증
3. `rn-demo-placeholder` (`REACT_NATIVE`, `bundles/demo.hbc`): Phase 1에서 선택 시 `UnsupportedRuntime` 상태와 안내 UI가 정상 동작하는지 확인용

## 6. 구현 단계 (순차 진행)
1. Gradle 의존성 세팅 (`androidx.webkit`, Compose, Coroutines, JUnit/Turbine 등) 및 패키지 구조 생성
2. `model`, `registry`, `contract`, `capability`, `presentation(HostViewModel)` 구현 + **순수 JVM 단위 테스트 작성 및 통과**
    - 필수 테스트 케이스: `WEB_HTML` 실행->로딩완료, `REACT_NATIVE` 선택 시 `UnsupportedRuntime` 전이, 외부 요청 차단 카운트 누적, 브릿지 Capability 요청->Reply Effect 발행, 크래시->`RecoverRuntime`->`RemountRuntime` 전이
3. `runtime/web/` 구현 (`SandboxPolicy`, `SandboxWebViewClient`, `WebMessageBridge`, `WebRuntimeContainer`)
4. `ui/HostScreen.kt` 구현 (상단 앱 전환/차단 카운트 바, `when (manifest.runtimeType)` 라우팅, 크래시 복구 오버레이, `WindowInsets` IME 대응)
5. `qa-lab` / `qa-lab-b` HTML 작성 및 빌드 확인
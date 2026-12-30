# SandboxHost

단일 Android 호스트 앱 안에서 여러 미니앱을 안전하게 격리·실행하고, 특정 미니앱의 외부 통신 탈옥·데이터 유출·렌더러 프로세스 크래시가 발생해도 호스트 앱이 생존하도록 설계된 **멀티 런타임 미니앱 호스트 (Phase 1 MVP)**입니다.

- **Phase 1 (현재 구현)**: `WEB_HTML` 런타임 (WebView 샌드박스 + `WebViewAssetLoader` + `WebMessageListener`)
- **Phase 2 (확장 예약)**: `REACT_NATIVE` 런타임 (공용 MVI 상태 머신 및 JSON Capability 계약 기반 플러그인 확장)
- 상세 아키텍처 및 사양은 [`docs/phase1-spec.md`](docs/phase1-spec.md)를 참고하세요.

---

## 빌드 및 실행

- **대상 환경**: Android 10 (API 29) 이상 실기기 권장 (`minSdk 29`)
- **순수 JVM 단위 테스트**:
  ```bash
  ./gradlew testDebugUnitTest
  ```
- **Debug APK 빌드 / 실기기 설치**:
  ```bash
  ./gradlew assembleDebug
  ./gradlew installDebug
  ```

---

## 화면 구성 및 기본 조작법

앱을 실행하면 상단 고정 컨트롤 바와 하단 런처/미니앱 영역으로 구성됩니다.

### 상단 컨트롤 바
| 요소 | 위치 | 역할 및 조작법 |
| --- | --- | --- |
| **`SandboxHost` / `‹ SandboxHost`** | 좌측 상단 | 미니앱 실행 중 `‹ SandboxHost`로 바뀌며, 탭하면 미니앱을 닫고 런처(`대기`) 화면으로 돌아갑니다. |
| **상태 배지** | 타이틀 옆 | 현재 런타임 상태를 표시합니다 (`대기` / `로딩 중` / `실행 중` / `크래시 격리` / `미지원 런타임`). Capability 작업 중에는 작은 로딩 스피너가 함께 표시됩니다. |
| **`차단 N ▾` 배지** | 우측 상단 | 현재 미니앱 세션에서 차단된 보안 이벤트 건수를 표시합니다. **탭하면 차단된 보안 이벤트 인스펙터 창**이 열립니다. |
| **미니앱 전환 칩** | 상단 두 번째 줄 | `QA Lab [WEB]`, `QA Lab B [WEB]`, `RN Demo (Phase 2) [RN]` 중 원하는 미니앱으로 즉시 전환하거나 현재 앱을 재실행합니다. |

### 시스템 뒤로가기(Back) 동작 순서
1. **차단 이벤트 인스펙터 모달**이 열려 있으면 모달을 닫습니다.
2. 실행 중인 미니앱 WebView에 내부 탐색 히스토리가 있으면 **미니앱 내부 뒤로가기**를 수행합니다.
3. 내부 히스토리가 없으면 **미니앱을 종료하고 런처(`대기`) 화면으로 복귀**합니다.
4. **런처(`대기`) 화면**에서 뒤로가기를 누르면 앱이 종료됩니다.

---

## 실기기 QA 사용 플로우

내장된 3개의 미니앱(`QA Lab`, `QA Lab B`, `RN Demo`)으로 모든 보안·격리·복구 시나리오를 순서대로 검증할 수 있습니다.

### 1. 미니앱 실행 및 가상 Origin / 브릿지 확인
1. 런처 카드 또는 상단 칩에서 **`QA Lab [WEB]`**을 선택합니다.
2. 상단 상태 배지가 `로딩 중` → `실행 중`으로 바뀌는지 확인합니다.
3. 페이지 상단 배지가 아래와 같이 녹색으로 표시되는지 확인합니다.
   - `origin: https://qa-lab.sandboxhost.local` (`file://`이 아닌 앱별 가상 HTTPS Origin)
   - `bridge: SandboxHostBridge OK` (`@JavascriptInterface`가 아닌 `WebViewCompat.addWebMessageListener`)

---

### 2. 외부 데이터 유출 & 경로 탈출 차단 검증 (`QA Lab` 카드 1)
1. **1. 외부 유출 차단 검증** 카드에서 아래 버튼을 차례로 눌러봅니다.
   - `외부 fetch 시도` — 외부 도메인 POST 유출 시도
   - `sendBeacon 시도` — `navigator.sendBeacon` 유출 시도
   - `숨김 img 유출` — 외부 트래킹 픽셀 `<img>` 로드 시도
   - `Path Traversal (..)` — `/%252e%252e/qa-lab-b/index.html`로 타 미니앱 에셋 탈출 시도
2. **기대 결과**:
   - 모든 외부 통신 및 상위 경로 접근이 CSP(`connect-src 'none'`)·`shouldInterceptRequest`(403)·`shouldOverrideUrlLoading`에서 차단됩니다.
   - 페이지 이탈 없이 현재 화면이 유지되며, 우측 상단 **`차단 N ▾`** 카운트가 증가합니다.

---

### 3. 스킴 탈옥 & 외부 리다이렉트 차단 검증 (`QA Lab` 카드 2)
1. **2. 스킴 탈옥 & 외부 리다이렉트 차단** 카드에서 아래 버튼을 눌러봅니다.
   - `intent:// 탈옥`
   - `tel: 스킴 시도`
   - `file:// 접근 시도`
   - `외부 리다이렉트` (`https://example.com/`)
2. **기대 결과**:
   - 전화 앱·설정 앱·외부 브라우저로 이탈하지 않고 차단되며, 우측 상단 **`차단 N ▾`** 카운트가 증가합니다.

---

### 4. 차단된 보안 이벤트 인스펙터 조작 (`차단 N ▾` 모달)
위 2~3단계에서 이벤트를 몇 건 발생시킨 뒤 우측 상단 **`차단 N ▾`** 배지를 탭합니다.

- **카테고리 분류 확인**: 각 창 헤더에 `CSP 정책 차단`, `외부 통신 403`, `스킴·이동 차단`, `경로 탈출 차단`, `로컬 리소스 차단`, `브릿지 보안 차단` 배지와 차단 대상(Target)·차단 메커니즘 설명이 표시됩니다.
- **창 순서 전환**: 뒤에 겹쳐 있는 창의 상단 바를 탭하거나, 하단 이벤트 칩 또는 **`다음 창 앞으로`** 버튼을 눌러 원하는 이벤트를 맨 앞으로 꺼낼 수 있습니다.
- **개별 삭제**: 맨 앞 창을 **좌우로 스와이프**하거나 창 우측 상단의 **`✕`** 버튼을 누르면 해당 이벤트가 닫히고 상단 차단 건수도 줄어듭니다.
- **전체 초기화 / 닫기**: **`모두 비우기`**로 스택을 비우고, **`닫기`** 또는 뒤로가기로 모달을 닫습니다.

---

### 5. 앱 간 격리 저장소 & 네이티브 Toast 교차 검증 (`QA Lab` 카드 3 ↔ `QA Lab B`)
호스트가 현재 실행 중인 미니앱의 `appId`를 네임스페이스 프리픽스(`miniapp:{appId}:{key}`)로 강제 부여해 앱 간 데이터 접근을 격리합니다.

1. **`QA Lab [WEB]`**의 **3. 앱 격리 저장소 & Toast 브릿지** 카드에서 기본값(`Key: shared_secret`, `Value: secret-owned-by-qa-lab-A`) 그대로 **`STORAGE_SET`**을 탭합니다.
   - 버튼 아래 결과 박스에 `저장 완료 (qa-lab 전용): shared_secret = "secret-owned-by-qa-lab-A"`가 표시됩니다.
2. **`STORAGE_GET`**을 탭해 방금 저장한 값이 정상 조회되는지 확인합니다.
3. **`SHOW_TOAST`**를 탭해 Android 네이티브 Toast가 표시되는지 확인합니다.
4. 상단 칩에서 **`QA Lab B [WEB]`**으로 전환합니다.
5. **1. 네임스페이스 스토리지 교차 격리 검증** 카드에서 **`A의 키 읽기 시도 (STORAGE_GET)`**를 탭합니다.
   - 결과 박스에 `격리 확인됨: 'shared_secret' 키가 QA Lab B 네임스페이스에 없습니다 (found=false, value=null).`가 표시됩니다.
6. **`B 네임스페이스 저장 (STORAGE_SET)`**을 탭한 뒤 다시 **`QA Lab [WEB]`**으로 돌아가 **`STORAGE_GET`**을 누르면 `qa-lab`의 기존 값이 덮어쓰이지 않고 그대로 유지됨을 확인할 수 있습니다.
7. *(추가 검증)* `QA Lab B`의 **2. 크로스 앱 가상 Origin 차단 검증** 카드에서 `QA Lab (A) Origin fetch 시도` / `이동 시도`를 눌러 서로 다른 미니앱 가상 도메인 간 접근이 차단되는지 확인합니다.

---

### 6. Canvas PNG 생성 & 무권한 갤러리 저장 검증 (`QA Lab` 카드 4)
1. **4. Canvas PNG 생성 & 무권한 갤러리 저장** 카드에서 필요 시 **`캔버스 다시 그리기`**를 탭합니다.
2. **`SAVE_IMAGE 호출`**을 탭합니다.
3. **기대 결과**:
   - 별도 저장소 런타임 권한 팝업 없이 Android 10+ `MediaStore`(`IS_PENDING: 1 → 쓰기 → 0`)로 저장되며 `갤러리 저장 완료: qa_lab_...png` Toast가 표시됩니다.
   - 기기 갤러리 앱의 **`Pictures/SandboxHost`** 폴더에서 저장된 PNG 이미지를 확인할 수 있습니다.

---

### 7. 렌더러 OOM 크래시 격리 & 호스트 복구 검증 (`QA Lab` 카드 5)
1. **5. 렌더러 메모리 폭주 & 호스트 생존 검증** 카드에서 **`메모리 폭주 시작 (OOM Crash)`**을 탭합니다. *(중간에 멈추려면 `폭주 중단` 탭)*
2. 32MB 단위로 실제 물리 메모리 페이지가 커밋되며 잠시 후 OS가 WebView 렌더러 프로세스만 종료합니다.
3. **기대 결과**:
   - 호스트 앱은 종료되지 않고 생존하며, 상단 배지가 **`크래시 격리`**로 바뀌고 빨간 복구 카드(`미니앱 렌더러가 비정상 종료되었습니다`)가 표시됩니다.
   - **`런타임 복구 (새 WebView로 재마운트)`** 버튼을 탭하면 기존 WebView와 브릿지 대기 맵이 정리된 뒤 새 WebView 인스턴스로 즉시 복구됩니다.

---

### 8. Edge-to-Edge 최하단 IME 키보드 가림 검증 (`QA Lab` 카드 6)
1. `QA Lab` 페이지 맨 아래의 **6. 최하단 IME 키보드 가림 검증** 카드까지 스크롤합니다.
2. 최하단 입력창을 탭해 소프트웨어 키보드를 올립니다.
3. **기대 결과**: 키보드에 입력창이 가려지지 않고 뷰포트가 리사이징되며, 입력한 텍스트가 아래 `입력값: ...` 영역에 실시간으로 표시됩니다.

---

### 9. Phase 2 미지원 런타임(React Native) 분기 확인
1. 상단 칩 또는 런처에서 **`RN Demo (Phase 2) [RN]`**을 선택합니다.
2. **기대 결과**:
   - 상단 상태 배지가 **`미지원 런타임`**으로 표시되고, WebView를 마운트하지 않은 채 Phase 2 예정 안내 화면이 노출됩니다.
   - **`QA Lab (WEB_HTML) 열기`** 버튼으로 즉시 웹 미니앱으로 복귀할 수 있습니다.

---

## 핵심 아키텍처 & 보안 원칙 요약

- **순정 MVI**: `StateFlow` + `Channel` 직접 구현 (`HostIntent` → `HostViewModel` → `HostUiState` / `HostEffect`), 외부 MVI 라이브러리 미사용.
- **엄격한 레이어 경계**: `model`, `registry`, `contract`, `capability`, `presentation` 패키지는 `android.webkit.*`, `Context`, `WebView`, `JavaScriptReplyProxy`를 일절 참조하지 않습니다.
- **WebView 샌드박스 다층 방어**:
  - 앱별 가상 HTTPS Origin(`https://{appId}.sandboxhost.local/`) + `WebViewAssetLoader` (실제 네트워크 폴백 금지)
  - 쿠키 전면 비활성화(가상 서브도메인 간 쿠키 공유 차단) + CSP(`default-src 'self' 'unsafe-inline' data: blob:; connect-src 'none';`)
  - RFC 3986 퍼센트 디코딩 기반 다중 인코딩 Path Traversal 차단
  - `WebViewCompat.addWebMessageListener` + `isMainFrame` / Origin 일치 검증 + 원자적 `requestId` 추적

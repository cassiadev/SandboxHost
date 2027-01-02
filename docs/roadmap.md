# SandboxHost Roadmap

멀티 런타임 미니앱 호스트 **SandboxHost**의 완료 이력과 향후 작업 백로그를 관리하는 단일 로드맵 문서입니다.

- **현재 기준**: `main` — Phase 1 MVP 완료 (PR `#1`)
- **참고 문서**: [Phase 1 사양서](phase1-spec.md) · [사용 및 QA 가이드](../README.md)

---

## Phase 1 — WebView 샌드박스 미니앱 호스트 MVP (완료)

- [x] **순정 MVI 코어 & 단방향 패키지 DAG** (`#1`)
  - `StateFlow` + `Channel(Channel.UNLIMITED)` 기반 `HostViewModel` / `HostReducer` (`stateLock` 스레드 동기화, `runtimeGeneration` 마운트 상태 단일화)
  - 엄격한 레이어 경계: 코어 패키지(`model`/`registry`/`contract`/`capability`/`presentation`)의 `android.webkit.*`·`Context`·`WebView`·`JavaScriptReplyProxy` 의존성 0건
- [x] **WebView 보안 샌드박스 & 메시지 브릿지** (`#1`)
  - 앱별 가상 HTTPS Origin(`https://{appId}.sandboxhost.local/`) + `WebViewAssetLoader` (네트워크 폴백 금지, `file://` 로딩 금지)
  - CSP(`default-src 'self' 'unsafe-inline' data: blob:; connect-src 'none';`), 쿠키 전면 비활성화(비PSL `.local` 간 쿠키 공유 차단), RFC 3986 다중 인코딩 Path Traversal 차단
  - `WebViewCompat.addWebMessageListener("SandboxHostBridge")` (`@JavascriptInterface` 미사용), `PendingReplyRegistry` 원자적 추적, `onRenderProcessGone` 호스트 생존 및 재마운트 복구
- [x] **공용 네이티브 Capability & 플랫폼 어댑터** (`#1`)
  - `STORAGE_SET` / `STORAGE_GET` (`miniapp:{appId}:{key}` 강제 격리, 키 128자·값 64K자 상한, `SharedPreferences.commit()` 검증)
  - `SAVE_IMAGE` (Base64 PNG 검증 + Android 10+ 무권한 `MediaStore IS_PENDING` 저장, 예외 시 행 삭제)
  - `SHOW_TOAST` 네이티브 토스트 연동
- [x] **호스트 UI · 작업 관리자형 차단 이력 인스펙터 · 내비게이션** (`#1`)
  - 상단 앱 전환 칩·상태 배지·클릭 가능한 `차단 N ▾` 배지, 겹치는 창 차단 이력 모달(`BlockedEventsDialog`, Draw 단계 `graphicsLayer` 최적화)
  - 4단계 뒤로가기 계층(인스펙터 → `WebView.canGoBack` → 런처 복귀 → 앱 종료) 및 Edge-to-Edge IME 리사이징
- [x] **QA 랩 & 자동화 테스트** (`#1`)
  - 내장 QA 미니앱(`qa-lab`, `qa-lab-b`) + Phase 2 RN 플레이스홀더(`rn-demo-placeholder`)
  - 순수 JVM 단위 테스트 60건 + 실기기(`SM-M336K`, Android 16) Compose InstrumentedTest 11건

---

## Phase 1.5 — 실기기 안정화 & 품질 보강

- [ ] **WebView 전환 깜빡임 및 라이트/다크 테마 시각 정교화**
  - Android 16(Vulkan HWUI) 실기기에서 미니앱 최초 진입 및 상단 칩 전환 시 발생하는 화면 깜빡임 원인 분석·개선 (불투명 테마 배경 고정 및 `onPageCommitVisible` 시점 커버 전환 검토)
  - 호스트 Compose 테마와 내장 QA 미니앱(`qa-lab`, `qa-lab-b`)의 라이트/다크 대비 및 `values-night` 윈도우 배경 일괄 정비
- [ ] **릴리스 빌드(R8) 실기기 검증 & 내부 탐색 QA 보강**
  - `assembleRelease`(R8 최적화 활성) 실기기 실행·기능 검증 및 `app/src/main/keepRules/rules.keep` 점검
  - `qa-lab` 내부 same-origin 서브페이지 추가로 `WebView.canGoBack()` 포함 3단 뒤로가기 흐름 실기기·자동화 테스트 보강
  - Android 10~15 구버전 기기 매트릭스 동작 점검 (가능 시)

---

## Phase 2 — React Native 런타임 카트리지 확장

- [ ] **Phase 2 사양서 작성 (`docs/phase2-spec.md`)**
  - Brownfield React Native 의존성 범위, 번들 포맷(`.bundle`/`.hbc`), TurboModule 인터페이스 및 격리 경계 명세 확정
- [ ] **`runtime/rn/` React Native 런타임 카트리지 구현**
  - `RuntimeType.REACT_NATIVE`용 동적 `.bundle`/`.hbc` 로딩 및 `MiniAppRuntimeHost` 구현
  - 공용 JSON Capability 프로토콜(`STORAGE_SET`, `STORAGE_GET`, `SAVE_IMAGE`, `SHOW_TOAST`)과 연결되는 TurboModule 브릿지 추가
  - RN JS/네이티브 예외 격리 및 호스트 크래시 복구 오버레이 연동 (`HostViewModel` 기존 `stateLock`·`HostContract` 재사용)
- [ ] **미니앱 동적 배포 & 무결성 검증**
  - `BuiltInMiniAppRegistry`를 원격 매니페스트·번들 다운로드 구조로 확장
  - 번들 SHA-256 해시 및 서명 검증, 로컬 버전 캐시·롤백 정책 도입
- [ ] **웹 미니앱 CSP 엄격화 & 호스트 테마 스타일 주입 고도화**
  - 서드파티 웹 미니앱 확장 시 `Content-Security-Policy`에서 `'unsafe-inline'` 제거 검토 (인라인 스크립트·스타일 분리 또는 nonce 도입)
  - `WebThemeSync`의 `document_start` 동적 `<style>` 삽입(`<html>` 직계 삽입 및 `'unsafe-inline'` 의존)을 `WebViewAssetLoader` 가상 스타일시트 서빙 우선 검토(또는 캐스케이드 역전 방지를 위해 `:where(html)` 특이도 0과 결합한 `document.adoptedStyleSheets`) 기반으로 전환

---

## 문서 갱신 규칙

- PR이 `main`에 머지될 때마다 완료된 항목을 `- [x]`로 갱신하고 PR 번호(`#N`)를 남깁니다.
- 실기기 QA나 코드 리뷰에서 발견된 후속 과제는 해당 Phase 섹션에 체크박스로 추가합니다.

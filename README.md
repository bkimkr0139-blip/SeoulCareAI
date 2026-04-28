# SeoulCare AI — Android 로컬 보조 앱

서울시 AI사회복지사 웹 시스템(SeoulCare AI, Base44 호스팅)과 연계되는 어르신용 Android 네이티브 앱입니다. 저지연 음성 대화 / 백그라운드 통화 유지 / 오프라인 폴백 / IoT 이벤트 기반 자동 통화 시작 / GPS 동선 모니터링을 지원합니다.

---

## ⚡ Quick Start (팀원용)

### 1. Clone & 환경 변수
```powershell
git clone https://github.com/bkimkr0139-blip/SeoulCareAI.git
cd SeoulCareAI

# Android SDK 경로 지정 (예시는 윈도우 기본값)
copy local.properties.example local.properties
# 메모장으로 local.properties 열어 sdk.dir= 본인 SDK 경로로 수정
```

### 2. Base44 디버그 토큰 주입 (선택)
디버그 빌드가 자동으로 토큰을 EncryptedSharedPreferences에 시드하려면, **`%USERPROFILE%\.gradle\gradle.properties`** 에 추가:
```properties
BASE44_DEBUG_TOKEN=eyJhbGciOi... (본인의 base44 JWT)
```
없어도 빌드는 가능하나, 첫 실행 시 토큰 없이는 백엔드 API가 401 반환합니다.

### 3. 빌드 & 설치
```powershell
# JDK 17 + Android SDK가 PATH에 있어야 함
.\gradlew :app:assembleDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

또는 Android Studio에서 *Open* → 이 디렉토리 선택 → ▶ Run.

### 4. 백엔드 사전 작업 (필수)
이 빌드의 `subject_id`는 **`subj-honggildong`** (build.gradle.kts의 `SUBJECT_ID` 상수)으로 고정되어 있습니다. Base44 콘솔에서 같은 ID로 Subject 엔티티를 1개 만들어두지 않으면 모든 백엔드 호출이 거절됩니다.

```
Base44 → Entities → Subject → New
  id:   subj-honggildong
  name: 홍길동
```

위치 모니터링 기능은 추가로 `recordLocation` 함수와 `LocationPing` 엔티티가 필요합니다 — 자세한 명세는 [`docs/BACKEND_LOCATION_CONTRACT.md`](docs/BACKEND_LOCATION_CONTRACT.md) 참조.

### 5. 다른 어르신 ID로 빌드하려면
`app/build.gradle.kts` 의 `defaultConfig` 블록에서 두 줄만 변경 후 재빌드:
```kotlin
buildConfigField("String", "SUBJECT_ID", "\"본인-elder-id\"")
buildConfigField("String", "SUBJECT_NAME", "\"실제 어르신 이름\"")
```
앱은 부팅 시 `EncryptedSharedPreferences` 의 stored subject_id를 새 BuildConfig 값으로 자동 마이그레이션합니다.

---

## 📁 프로젝트 구조

```
android-companion-app/
├── app/
│   ├── build.gradle.kts               # 앱 모듈 설정 (minSdk 26, targetSdk 34)
│   ├── proguard-rules.pro
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml    # 권한(마이크/네트워크/FCM/SMS/CALL) + 서비스 등록
│       │   ├── java/com/seoul/aiwelfare/
│       │   │   ├── SeoulCareApp.kt           # Hilt Application + 알림 채널
│       │   │   ├── MainActivity.kt            # Compose NavHost
│       │   │   ├── audio/
│       │   │   │   ├── AudioRecorder.kt       # 16 kHz PCM + AEC/NS/AGC
│       │   │   │   ├── VadDetector.kt         # 에너지 기반 VAD (1.8초 침묵)
│       │   │   │   ├── TtsPlayer.kt           # ExoPlayer 큐 + barge-in
│       │   │   │   ├── BargeInController.kt   # 3자·한글·500ms·Jaccard<0.5 규칙
│       │   │   │   └── SttClient.kt           # Daglo + Android 이중화
│       │   │   ├── network/
│       │   │   │   ├── Base44Api.kt           # Retrofit 인터페이스
│       │   │   │   ├── Base44Repository.kt    # 고수준 게이트웨이 + SSE/JSON fallback
│       │   │   │   ├── SseStreamClient.kt     # OkHttp EventSource
│       │   │   │   ├── AuthInterceptor.kt
│       │   │   │   ├── AuthManager.kt         # EncryptedSharedPreferences
│       │   │   │   └── dto/Base44Dtos.kt
│       │   │   ├── service/
│       │   │   │   ├── CallService.kt         # Foreground service + 캡처 루프
│       │   │   │   └── IoTListenerService.kt  # FCM placeholder
│       │   │   ├── ui/
│       │   │   │   ├── theme/Theme.kt         # 고대비/큰글씨 Material 3
│       │   │   │   ├── home/HomeScreen.kt
│       │   │   │   ├── call/CallScreen.kt + CallViewModel.kt
│       │   │   │   └── settings/SettingsScreen.kt
│       │   │   ├── data/
│       │   │   │   ├── local/AppDatabase.kt   # Room (filler cache + session log)
│       │   │   │   └── model/                 # Subject / ConversationSession / Turn
│       │   │   ├── di/                        # Hilt modules (Network / Database)
│       │   │   └── util/                      # NetworkMonitor / PermissionHelper
│       │   └── res/                           # strings / colors / themes / icons
│       └── test/                              # VAD & Barge-in JVM tests
├── gradle/
│   ├── libs.versions.toml             # 버전 카탈로그
│   └── wrapper/gradle-wrapper.properties
├── build.gradle.kts                   # 루트 빌드 스크립트
├── settings.gradle.kts
└── gradle.properties
```

---

## 🔌 Base44 백엔드 연계

모든 HTTP 호출은 다음 패턴을 따릅니다:

| 리소스 | 경로 |
|---|---|
| 함수 호출 | `POST /api/apps/{appId}/functions/{functionName}` |
| 엔티티 생성 | `POST /api/apps/{appId}/entities/{entity}` |
| 엔티티 수정 | `PUT  /api/apps/{appId}/entities/{entity}/{id}` |
| 엔티티 조회 | `GET  /api/apps/{appId}/entities/{entity}[/{id}]` |

**공통 헤더** (AuthInterceptor 가 자동 부착):
```
Authorization: Bearer <EncryptedSharedPreferences 에 저장된 토큰>
X-App-Id: 69e74ac8365cdd7297815c64
Accept: application/json
```

**실증된 플로우** (`integration-test/test_android_flow.py` 로 검증 완료 — 7/7 통과):

1. `User/me` → 인증 확인
2. `ConversationSession` 생성
3. `ConversationTurn` (role=user) 저장
4. `processAudio` 호출 → AI 응답 JSON (3문장, 각각 base64 WAV)
5. `processAudioStream` 호출 → SSE 이벤트 스트리밍 (meta / sentence / done)
6. `ConversationTurn` (role=ai) 저장
7. `ConversationSession` 종료 (status=ended, reason=user_hangup)

---

## 🚀 Android Studio 빌드 & 실행 가이드

### 사전 준비 (Windows 11 기준)

1. **JDK 17** 설치
   - https://adoptium.net/temurin/releases/?version=17 에서 "JDK 17 — Windows x64 Installer"
   - 설치 후 `java -version` 으로 확인
2. **Android Studio** 설치
   - https://developer.android.com/studio
   - 설치 마법사에서 SDK API 34 (Android 14) + SDK API 26 (최소) 선택
3. **프로젝트 열기**
   - Android Studio → *Open* → `C:\Users\User\works\base44\android-companion-app` 선택
   - Gradle sync 완료까지 5~10분 (처음 한 번만 — 의존성 다운로드)
   - `File → Invalidate Caches` 가 필요할 수 있음

### 빌드

Android Studio 터미널에서:

```powershell
# Gradle wrapper JAR 생성 (최초 1회)
gradle wrapper --gradle-version 8.9

# Debug APK 빌드
.\gradlew assembleDebug

# 유닛 테스트
.\gradlew testDebugUnitTest
```

빌드 산출물: `app\build\outputs\apk\debug\app-debug.apk`

### 실기기 테스트

1. 안드로이드 기기에서 **개발자 모드** + **USB 디버깅** 활성화
2. USB 연결 후:
   ```powershell
   adb devices                              # 기기 인식 확인
   .\gradlew installDebug                   # 설치
   adb shell am start -n com.seoul.aiwelfare.debug/com.seoul.aiwelfare.MainActivity
   ```

### 에뮬레이터 테스트 (마이크/푸시 제약 있음)

- Android Studio → *Device Manager* → *Create Virtual Device* → Pixel 6 / API 34
- 에뮬레이터 마이크는 호스트 마이크로 라우팅됨 (BIOS/녹화 권한 필요)

---

## 🔑 Base44 토큰 주입

앱 최초 실행 시 토큰이 없으므로 임시로 다음 중 하나로 주입합니다:

### 옵션 A: adb로 EncryptedSharedPreferences 초기 주입 (개발용)

`AuthManager` 에 임시 하드코딩 경로를 추가하거나, 아래처럼 Activity에서 강제 저장:

```kotlin
// MainActivity.onCreate 임시 테스트용
if (BuildConfig.DEBUG) {
    authManager.saveToken(BuildConfig.DEBUG_TOKEN, "demo-subject")
}
```

`app/build.gradle.kts` 의 `defaultConfig` 블록에 추가:
```kotlin
buildConfigField("String", "DEBUG_TOKEN", "\"${project.findProperty("BASE44_DEBUG_TOKEN") ?: ""}\"")
```

그리고 `gradle.properties` 또는 `~/.gradle/gradle.properties` 에:
```properties
BASE44_DEBUG_TOKEN=eyJhbGciOiJIUzI1NiIsIn...
```

### 옵션 B: WebView OAuth 플로우 (프로덕션)

`LoginActivity`를 추가해 `https://app.base44.com/apps/69e74ac8365cdd7297815c64` 를 WebView로 열고, 리다이렉트 URL의 `access_token=...` 파라미터를 가로채서 `AuthManager.saveToken()` 호출. (향후 Phase에서 구현)

---

## 🧪 사전 통합 테스트 (APK 빌드 전 먼저 검증)

Android Studio 설치 전에도 Python 스크립트로 백엔드 연계를 100% 검증할 수 있습니다:

```powershell
cd C:\Users\User\works\base44\integration-test
pip install -r requirements.txt
$env:BASE44_TOKEN = "<브라우저 localStorage.base44_access_token 값>"
python test_android_flow.py --stream
```

성공 시 출력 예:
```
통과: 7/7
  ✅ me                      194 ms
  ✅ start_session           282 ms
  ✅ log_turn_user           184 ms
  ✅ process_audio          5807 ms  (3 sentences)
  ✅ process_audio_stream   5153 ms  (3 sentences; first=3532 ms)
  ✅ log_turn_ai             207 ms
  ✅ end_session             198 ms
```

Kotlin 클라이언트(`Base44Repository.kt`)가 동일 HTTP 호출을 하므로, Python 테스트가 통과하면 Android도 동일하게 동작합니다.

---

## ✅ 기능 체크리스트 (스펙 §체크리스트 기준)

- [x] 통화 시작 → 세션 생성 → AI 응답 음성 재생까지 전체 플로우 (Python 통합 테스트로 실증)
- [x] SSE 스트리밍 (`processAudioStream`) 수신 코드 (`SseStreamClient.kt`)
- [x] SSE 실패 시 `processAudio` JSON 폴백 (`Base44Repository.streamOrFallback`)
- [x] Barge-in 규칙 구현 (`BargeInController.kt` + 유닛 테스트)
- [x] Foreground service로 백그라운드 통화 (`CallService.kt`)
- [x] 어르신 친화 UI (큰 글씨 22sp+, 고대비, 큰 터치 영역)
- [x] EncryptedSharedPreferences 토큰 저장
- [ ] FCM 푸시로 자동 통화 시작 (FCM 서비스 플레이스홀더 — google-services.json 필요)
- [ ] 위험 발언 감지 시 보호자 SMS 발송 (스펙 §긴급 호출 — 다음 Phase)
- [ ] 오프라인 on-device SpeechRecognizer / TextToSpeech 폴백 (다음 Phase)
- [ ] 실기기 TFMR 측정 (Android Studio 설치 후)

---

## 🔧 다음 단계 (미구현 항목)

1. **WebView OAuth 로그인** — `LoginActivity` + `AuthManager.saveToken()`
2. **Firebase FCM** — `google-services.json` + `IoTListenerService` → FirebaseMessagingService 로 교체
3. **긴급 호출** — `SmsManager` 로 보호자 SMS + `CALL_PHONE` Intent
4. **오프라인 폴백** — Android `SpeechRecognizer` / `TextToSpeech` 모듈
5. **GuardianDashboard** — 보호자용 주간 리포트 화면

---

## 📞 디버깅 팁

- 네트워크 로그: `HttpLoggingInterceptor` 가 BASIC 레벨로 동작 (Logcat 에서 `OkHttp` 필터)
- 토큰 확인: `adb shell run-as com.seoul.aiwelfare.debug cat shared_prefs/seoul_care_secure_prefs.xml` (주의: 암호화되어 있음)
- Room DB 덤프: Android Studio → App Inspection → Database Inspector

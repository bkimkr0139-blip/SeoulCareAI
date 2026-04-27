# 빠른 시작 (Quickstart)

## 1. 지금 당장 검증: Python 통합 테스트

Android Studio 설치 없이 **SeoulCare AI 백엔드 연계**가 동작하는지 먼저 확인:

```powershell
cd C:\Users\User\works\base44\integration-test
pip install httpx

# 토큰 획득 (둘 중 하나)
#   옵션 A: 브라우저로 SeoulCare AI 웹앱을 열고 DevTools → Application → Local Storage → base44_access_token 복사
#   옵션 B: MCP의 get_app_preview_url 응답에서 access_token 파라미터 추출 (preview 토큰, 만료 있음)
$env:BASE44_TOKEN = "<token>"

python test_android_flow.py --stream
```

출력에서 `통과: 7/7` 이 나오면 백엔드 연계 OK.

## 2. Android 앱 빌드 (Android Studio 필요)

```powershell
# 1) JDK 17 설치 — https://adoptium.net
# 2) Android Studio 설치 — https://developer.android.com/studio
# 3) 프로젝트 열기
explorer C:\Users\User\works\base44\android-companion-app

# 4) Android Studio에서 "Open" → 이 폴더 선택
#    Sync 완료 후 다음 명령어를 Android Studio 터미널에서 실행:
gradle wrapper --gradle-version 8.9
.\gradlew assembleDebug
.\gradlew testDebugUnitTest
```

## 3. 실기기 테스트

```powershell
adb devices                          # 기기 연결 확인
.\gradlew installDebug                # 앱 설치
```

기기에서 앱 실행 → 마이크/알림 권한 허용 → "통화 시작" 탭 → AI 응답 음성 재생 확인.

---

자세한 내용은 [README.md](./README.md) 참조.

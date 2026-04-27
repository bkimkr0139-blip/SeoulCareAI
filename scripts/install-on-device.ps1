# 실기기(또는 기 실행 중인 에뮬레이터)에 APK를 설치하고 실행합니다.
# 사전 준비:
#   1) 안드로이드 기기에서 개발자 옵션 → USB 디버깅 활성화
#   2) USB 연결 후 기기에 표시되는 "USB 디버깅 허용" 다이얼로그 승인
#   3) PowerShell에서: .\scripts\install-on-device.ps1

. "$PSScriptRoot\env-setup.ps1"

Write-Output ""
Write-Output "=== 연결된 ADB 기기 ==="
adb devices -l

$deviceList = adb devices | Select-String -Pattern "^\S+\s+device$"
if (-not $deviceList) {
    Write-Error @"
연결된 기기가 없습니다.

확인사항:
  [ ] USB 케이블 연결 (데이터 전송 지원 케이블)
  [ ] 개발자 옵션 → USB 디버깅 ON
  [ ] 기기 화면에서 "USB 디버깅 허용" 팝업 승인
  [ ] 필요 시: adb kill-server; adb start-server

에뮬레이터를 사용하려면: .\scripts\launch-emulator.ps1
"@
    exit 1
}

Write-Output ""
Write-Output "=== APK 빌드 ==="
Set-Location $PSScriptRoot\..
& .\gradlew.bat assembleDebug
if ($LASTEXITCODE -ne 0) { Write-Error "빌드 실패"; exit 1 }

$apk = Get-ChildItem -Recurse -Filter "app-debug.apk" "app\build\outputs\apk\debug" | Select-Object -First 1
if (-not $apk) { Write-Error "APK를 찾을 수 없습니다"; exit 1 }

Write-Output ""
Write-Output "=== APK 설치 ==="
adb install -r $apk.FullName
if ($LASTEXITCODE -ne 0) { Write-Error "설치 실패"; exit 1 }

Write-Output ""
Write-Output "=== 앱 실행 ==="
adb shell am start -n com.seoul.aiwelfare.debug/com.seoul.aiwelfare.MainActivity

Write-Output ""
Write-Output "✅ 완료 — 기기 화면을 확인하세요."
Write-Output "   Logcat 모니터링: adb logcat -s 'OkHttp:*' 'SeoulCare:*'"

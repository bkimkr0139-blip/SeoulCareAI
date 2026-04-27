# 한 번에: 에뮬레이터 기동 → APK 빌드 → 설치 → 실행
# 기기가 adb devices 에 이미 보이면 에뮬레이터는 건너뜀.

. "$PSScriptRoot\env-setup.ps1"

$hasDevice = adb devices | Select-String -Pattern "^\S+\s+device$"
if (-not $hasDevice) {
    Write-Output "=== 연결된 기기/에뮬레이터가 없음 → 에뮬레이터 실행 ==="
    & "$PSScriptRoot\launch-emulator.ps1"
}

Write-Output ""
Write-Output "=== APK 빌드 ==="
Set-Location $PSScriptRoot\..
& .\gradlew.bat assembleDebug
if ($LASTEXITCODE -ne 0) { Write-Error "빌드 실패"; exit 1 }

$apk = Get-ChildItem -Recurse -Filter "app-debug.apk" "app\build\outputs\apk\debug" | Select-Object -First 1
adb install -r $apk.FullName
adb shell am start -n com.seoul.aiwelfare.debug/com.seoul.aiwelfare.MainActivity

Write-Output ""
Write-Output "✅ 실행 완료"

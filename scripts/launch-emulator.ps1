# Pixel-풍 AVD를 생성(없으면) 후 에뮬레이터를 실행합니다.
# 이미 부팅되어 있으면 재사용합니다.

. "$PSScriptRoot\env-setup.ps1"

$avdName = "SeoulCareTest"
$sysImage = "system-images;android-34;google_apis_playstore;x86_64"

# 1) system image 확인 및 설치
$sdkmgr = "$env:ANDROID_HOME\cmdline-tools\latest\bin\sdkmanager.bat"
$imageInstalled = & $sdkmgr --list_installed 2>&1 | Select-String $sysImage
if (-not $imageInstalled) {
    Write-Output "=== Google Play 시스템 이미지 설치 중 (~1GB) ==="
    "y`n" * 10 | & $sdkmgr $sysImage
}

# 2) AVD 생성 (없으면)
$avdmgr = "$env:ANDROID_HOME\cmdline-tools\latest\bin\avdmanager.bat"
$existing = & $avdmgr list avd 2>&1 | Select-String "Name: $avdName"
if (-not $existing) {
    Write-Output "=== AVD 생성: $avdName ==="
    "no`n" | & $avdmgr create avd -n $avdName -k $sysImage -d "pixel_6"
} else {
    Write-Output "=== AVD 재사용: $avdName ==="
}

# 3) 이미 부팅된 에뮬레이터가 있는지 확인
$running = adb devices | Select-String "emulator-"
if ($running) {
    Write-Output "=== 에뮬레이터가 이미 실행 중 ==="
    adb devices
    exit 0
}

# 4) 에뮬레이터 부팅 (백그라운드)
Write-Output "=== 에뮬레이터 부팅 중 (30초~2분 소요) ==="
# -allow-host-audio: 호스트 마이크 입력을 게스트에 전달 (이 플래그 없으면 0이 전송됨)
$emulator = "$env:ANDROID_HOME\emulator\emulator.exe"
Start-Process -FilePath $emulator -ArgumentList "-avd", $avdName, "-no-snapshot-save", "-gpu", "auto", "-allow-host-audio" -WindowStyle Normal

Write-Output "부팅을 기다립니다..."
$timeout = 120
$t = 0
while ($t -lt $timeout) {
    Start-Sleep -Seconds 3
    $t += 3
    $booted = adb shell getprop sys.boot_completed 2>$null
    if ($booted -match "1") {
        Write-Output "✅ 에뮬레이터 부팅 완료 ($t 초)"
        adb devices
        exit 0
    }
}
Write-Error "에뮬레이터 부팅 타임아웃 (120초)"
exit 1

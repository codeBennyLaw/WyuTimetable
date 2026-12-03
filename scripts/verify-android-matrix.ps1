param(
    [Parameter(Mandatory = $true)]
    [string[]]$Serial
)

$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { $env:ANDROID_SDK_ROOT }
$adb = if ($sdk) { Join-Path $sdk 'platform-tools/adb.exe' } else { 'adb' }
$app = Get-ChildItem (Join-Path $repo 'app/build/outputs/apk/debug') -Filter '*.apk' -File
$tests = Join-Path $repo 'app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk'
if (@($app).Count -ne 1 -or -not (Test-Path -LiteralPath $tests)) {
    throw '请先在仓库根目录执行 gradlew.bat assembleDebug assembleDebugAndroidTest'
}

$classes = @(
    'data.AcademicOwnerIsolationTest',
    'data.ExamIndexMigrationTest',
    'data.PortalRefreshEntryTest',
    'data.ScopedAgendaReadTest',
    'reminder.LiveNotificationCompatibilityTest',
    'ui.AcademicCardDensityTest',
    'widget.WidgetCalendarRefreshTest'
) | ForEach-Object { "cn.wyu.timetable.$_" }
$runner = 'cn.wyu.timetable.test/androidx.test.runner.AndroidJUnitRunner'

foreach ($device in $Serial) {
    $api = (& $adb -s $device shell getprop ro.build.version.sdk | Out-String).Trim()
    if ($LASTEXITCODE -ne 0 -or $api -notmatch '^\d+$') {
        throw "ADB 无法读取设备 $device 的 API 版本"
    }
    Write-Host "$device (API $api)"
    foreach ($apk in @($app.FullName, $tests)) {
        & $adb -s $device install -r $apk
        if ($LASTEXITCODE -ne 0) { throw "$device 安装 APK 失败" }
    }
    $permission = 'android.permission.POST_NOTIFICATIONS'
    $grantForTest = [int]$api -ge 33 -and -not (& $adb -s $device shell dumpsys package cn.wyu.timetable |
        Select-String -SimpleMatch "${permission}: granted=true")
    try {
        if ($grantForTest) {
            & $adb -s $device shell pm grant cn.wyu.timetable $permission
            if ($LASTEXITCODE -ne 0) { throw "$device 无法授予测试所需的通知权限" }
        }
        $output = & $adb -s $device shell am instrument -w -e class ($classes -join ',') $runner
        $status = $LASTEXITCODE
        $output | Write-Output
    } finally {
        if ($grantForTest) { & $adb -s $device shell pm revoke cn.wyu.timetable $permission }
    }
    if ($status -ne 0 -or ($output -join [Environment]::NewLine) -notmatch '(?m)^OK \([1-9]\d* tests?\)\s*$') {
        throw "$device 设备回归失败"
    }
}

param(
    [Parameter(Mandatory)][string]$Serial,
    [Parameter(Mandatory)][string[]]$Classes,
    [string]$Adb = 'adb',
    [string]$OutputDirectory = '.verification/device-classes'
)
$ErrorActionPreference = 'Stop'
$package = 'cn.wyu.timetable'
New-Item -ItemType Directory -Path $OutputDirectory -Force | Out-Null
$sdk = [int](& $Adb -s $Serial shell getprop ro.build.version.sdk)
$permission = 'android.permission.POST_NOTIFICATIONS'
$permissionState = & $Adb -s $Serial shell dumpsys package $package
$granted = $sdk -lt 33 -or [bool]($permissionState -match 'android.permission.POST_NOTIFICATIONS: granted=true')
$failed = @()
try {
    & $Adb -s $Serial shell input keyevent KEYCODE_WAKEUP
    & $Adb -s $Serial shell wm dismiss-keyguard
    if (-not $granted) {
        & $Adb -s $Serial shell pm grant $package $permission
        if ($LASTEXITCODE -ne 0) { throw '无法授予测试所需的通知权限' }
    }
    foreach ($class in $Classes) {
        if ($class -notmatch '^cn\.wyu\.timetable\.[A-Za-z0-9_.]+(?:#[A-Za-z0-9_]+)?$') { throw "无效测试类：$class" }
        & $Adb -s $Serial shell am force-stop $package
        $result = & $Adb -s $Serial shell am instrument -w -r -e class $class "$package.test/androidx.test.runner.AndroidJUnitRunner" 2>&1
        $result | Set-Content -LiteralPath (Join-Path $OutputDirectory ($class.Replace('#', '-') + '.log')) -Encoding utf8
        if ($LASTEXITCODE -ne 0 -or ($result -join "`n") -notmatch 'OK \(\d+ tests?\)') { $failed += $class }
        Write-Output "$class : $(if ($class -in $failed) { 'FAIL' } else { 'PASS' })"
    }
} finally {
    # instrumentation 已退出后再恢复权限；进程内 revoke 会杀掉后续测试。
    & $Adb -s $Serial shell am force-stop $package
    if (-not $granted) { & $Adb -s $Serial shell pm revoke $package $permission }
}
if ($failed.Count) { throw "失败或未完成：$($failed -join ', ')" }

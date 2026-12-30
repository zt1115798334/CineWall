# CineWall 模拟器自检脚本
#
# 用法（在仓库根目录）：
#   powershell -File tools\emu-selfcheck.ps1
#   powershell -File tools\emu-selfcheck.ps1 -Apk dist\CineWall-0.8.1-debug.apk -Memory 1024
#
# 说明：Android 模拟器在启动前会硬性检查 Windows 的"提交内存"余量，要求 >= 2560MB，
# 这个数字与 -Memory 无关（是模拟器固定门槛）。余量不足时脚本直接给出需要释放多少，
# 不会强行启动把机器拖死。释放方式见 README「模拟器验证」。

param(
  [string]$Apk = "dist\CineWall-0.8.1-debug.apk",
  [int]$Memory = 1024,
  [int]$Port = 5554,
  [int]$BootTimeoutSeconds = 420
)

$ErrorActionPreference = 'Stop'
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { 'D:\zt\android-tools\sdk' }
$env:ANDROID_HOME = $sdk
$env:ANDROID_SDK_ROOT = $sdk
$emu = Join-Path $sdk 'emulator\emulator.exe'
$adb = Join-Path $sdk 'platform-tools\adb.exe'
$avd = 'cinewall'
$need = 2560

foreach ($p in @($emu, $adb)) { if (-not (Test-Path $p)) { throw "缺少 $p ，请先 sdkmanager 安装 emulator 与 platform-tools" } }
if (-not (Test-Path $Apk)) { throw "找不到 APK：$Apk" }
if (-not (Test-Path (Join-Path $HOME ".android\avd\$avd.avd"))) { throw "缺少 AVD '$avd'：`n  avdmanager create avd -n $avd -k 'system-images;android-34;google_apis;x86_64' -d pixel_5" }

# 1) 提交内存预检
$os = Get-CimInstance Win32_OperatingSystem
$remainingMb = [math]::Round($os.FreeVirtualMemory / 1KB)
"提交内存余量：${remainingMb}MB / 门槛 ${need}MB"
if ($remainingMb -lt $need) {
  $short = $need - $remainingMb
  "还差 ${short}MB，模拟器会直接拒绝启动。请任选其一后重跑本脚本："
  "  · 关掉一个 JetBrains IDE（IDEA 约 2GB，关掉一个就够）"
  "  · wsl --shutdown          # 释放 vmmemWSL 约 3GB"
  "  · 关掉 Chrome 里闲置的窗口 / 退出常驻的桌面客户端"
  exit 2
}

# 2) 起模拟器（无窗口，省内存）
& $adb start-server | Out-Null
Get-Process -Name 'qemu-system-x86_64-headless' -ErrorAction SilentlyContinue | Stop-Process -Force

$logDir = Join-Path $PSScriptRoot '..\dist\emu-logs'
New-Item -ItemType Directory -Force -Path $logDir | Out-Null
$emuOut = Join-Path $logDir 'emulator.out.txt'
$emuErr = Join-Path $logDir 'emulator.err.txt'
"启动模拟器：-memory $Memory -port $Port（无窗口，swiftshader 软渲染）"
$proc = Start-Process -FilePath $emu -NoNewWindow -PassThru -RedirectStandardOutput $emuOut -RedirectStandardError $emuErr `
  -ArgumentList @('-avd', $avd, '-no-window', '-no-audio', '-no-boot-anim', '-no-snapshot',
                  '-gpu', 'swiftshader_indirect', '-memory', "$Memory", '-port', "$Port")

# 3) 等开机完成
$serial = "emulator-$Port"
$deadline = (Get-Date).AddSeconds($BootTimeoutSeconds)
$booted = $false
while ((Get-Date) -lt $deadline) {
  if (-not (Get-Process -Id $proc.Id -ErrorAction SilentlyContinue)) { break }
  $v = (& $adb -s $serial shell getprop sys.boot_completed 2>$null | Out-String).Trim()
  if ($v -eq '1') { $booted = $true; break }
  Start-Sleep -Seconds 10
}
if (-not $booted) {
  "模拟器未在 ${BootTimeoutSeconds}s 内开机完成。错误输出末尾："
  Get-Content $emuErr -Tail 15 -ErrorAction SilentlyContinue
  Get-Process -Id $proc.Id -ErrorAction SilentlyContinue | Stop-Process -Force
  exit 3
}
"开机完成，装包…"

# 4) 装包 + 启动 + 截图
& $adb -s $serial shell settings put global window_animation_scale 0 | Out-Null
& $adb -s $serial shell settings put global transition_animation_scale 0 | Out-Null
& $adb -s $serial shell settings put global animator_duration_scale 0 | Out-Null
& $adb -s $serial install -r -t $Apk
& $adb -s $serial shell am start -n 'com.cinewall.tv.debug/com.cinewall.tv.MainActivity' | Out-Null

$shots = Join-Path $PSScriptRoot '..\dist\screenshots'
New-Item -ItemType Directory -Force -Path $shots | Out-Null
$i = 0
foreach ($wait in 8, 12, 12) {
  Start-Sleep -Seconds $wait
  $i++
  $p = Join-Path $shots ("emu-{0:d2}.png" -f $i)
  & $adb -s $serial exec-out screencap -p > $p
  "截图 -> $p"
}
& $adb -s $serial logcat -d > (Join-Path $shots 'logcat.txt') 2>&1
"logcat -> $(Join-Path $shots 'logcat.txt')"

# 5) 收尾
"--- dumpsys 包信息 ---"
& $adb -s $serial shell dumpsys package com.cinewall.tv.debug | Select-String 'versionName|versionCode|primaryCpuAbi' | Select-Object -First 3
"关掉模拟器"
& $adb -s $serial emu kill 2>$null | Out-Null
"完成。x86_64 镜像没有 ARM 的 wexguard .so，spider 那一段预期只会显示 ✗（ABI 不匹配），UI/交互/分辨率可以正常验证。"

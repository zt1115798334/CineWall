# 明文 spider 验证脚手架
#
# 用途：不依赖饭太硬的加固包，自己造一个「不带 .so、不加密」的 spider，
# 证明 App 内运行桥这条链路真的跑得通：
#   配置解析 → 下载 jar → DexClassLoader → Spider.homeContent() → JSON → 影视墙 → 详情/线路
#
# 用法（仓库根目录）：
#   pwsh -NoProfile -File tools\spiderlab-plain\build.ps1
#   # 起一个本地 HTTP 服务把 jar 和 tv.json 喂给模拟器（模拟器里访问 http://10.0.2.2:8899/）
#   python -m http.server 8899 --bind 0.0.0.0 --directory tools\spiderlab-plain\out
#   然后把 App 的「资源接口」填成 http://10.0.2.2:8899/tv.json
#
# 前置：ANDROID_HOME 指向装有 platform 34 与 build-tools 34.0.0 的 SDK；JDK 17+。

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$sdk = $env:ANDROID_HOME
if (-not $sdk) { throw 'ANDROID_HOME 未设置' }
$apiJar = Join-Path $root 'app\libs\catvod-api.jar'
$androidJar = Join-Path $sdk 'platforms\android-34\android.jar'
$d8 = Join-Path $sdk 'build-tools\34.0.0\d8.bat'
$javac = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\javac.exe' } else { 'javac' }
$jar = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\jar.exe' } else { 'jar' }

$out = Join-Path $PSScriptRoot 'out'
$classes = Join-Path $out 'classes'
$dex = Join-Path $out 'dex'
New-Item -ItemType Directory -Force -Path $classes, $dex | Out-Null

# catvod-api.jar 里的 Spider 继承 okhttp 的类型，编译期要把 okhttp/okio 放在 -cp 上
$cache = Join-Path $env:USERPROFILE '.gradle\caches\modules-2\files-2.1'
$cp = @($androidJar, $apiJar) + @(
  Get-ChildItem (Join-Path $cache 'com.squareup.okhttp3') -Recurse -Filter 'okhttp-*.jar' |
    ForEach-Object { $_.FullName }
  Get-ChildItem (Join-Path $cache 'com.squareup.okio') -Recurse -Filter 'okio-jvm-*.jar' |
    ForEach-Object { $_.FullName }
)

& $javac -nowarn -source 8 -target 8 -bootclasspath $androidJar -cp ($cp -join ';') -d $classes (Join-Path $PSScriptRoot 'src\com\test\FakeSpider.java')
if ($LASTEXITCODE -ne 0) { throw 'javac 失败' }

& $d8 --lib $androidJar --min-api 26 --output $dex (Join-Path $classes 'com\test\FakeSpider.class')
if ($LASTEXITCODE -ne 0) { throw 'd8 失败' }

# 打成 jar：App 侧有个「小于 8KB 不像有效 jar」的阈值，随机填充保证体积够
$padBytes = New-Object byte[] 20480
[Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($padBytes)
[IO.File]::WriteAllBytes((Join-Path $out 'pad.bin'), $padBytes)
$spiderJar = Join-Path $out 'spider.jar'
if (Test-Path $spiderJar) { Remove-Item $spiderJar }
& $jar --create --file $spiderJar -C $dex classes.dex
& $jar --update --file $spiderJar -C $out pad.bin
if ($LASTEXITCODE -ne 0) { throw 'jar 打包失败' }

Copy-Item (Join-Path $PSScriptRoot 'tv.json') (Join-Path $out 'tv.json') -Force
"spider.jar = {0} KB -> {1}" -f [math]::Round((Get-Item $spiderJar).Length / 1KB), $spiderJar

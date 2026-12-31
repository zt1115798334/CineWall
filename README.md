# CineWall（影壁）

面向电视（Android TV / 盒子）的影视聚合客户端：**用 TVBox 的采集接口，做海报墙的首屏体验**。

- 配置任意 TVBox `type 0`（XML CMS）/ `type 1`（JSON CMS）/ `type 3`（Java Spider）接口，如「饭太硬」单仓、多仓或导航页；
- 首屏就是横向多行海报墙，遥控器焦点放大、沉浸式详情背景；
- 详情页直接给线路与选集，点开即播（Media3 ExoPlayer）。

## 已实现能力

| 能力 | 说明 |
| --- | --- |
| 资源接口配置 | 支持单仓 `{"sites":[...]}`、多仓 `{"urls":[...]}`（自动二次拉取展开）、导航页 HTML；执行 type 0/1（HTTP CMS）与 type 3（Java Spider） |
| 采集契约 | 首页 `GET api`（无参）、分类 `ac=detail&t&pg`、搜索 `wd&ac=detail&pg`、详情 `ac=detail&ids` |
| 影视墙 | 每个站点并发取首页 → 一行海报；首页为空时回退到该站第一个分类 |
| 分类页 | 站点胶囊进入分类浏览，分类胶囊切换，自适应网格（`GridCells.Adaptive(150.dp)`，960dp 上仍是 6 列）+ 滚动到底自动翻页（按去重增量判断是否到底） |
| 跨站搜索 | 并发查全部可搜索站点，按「标题归一化 + 年份」去重，优先保留有海报的源 |
| 沉浸式详情 | 满屏背景 + 纵向/横向双遮罩 + 前景信息卡；有 TMDB 剧照时用横版剧照并加 14s 极慢 Ken Burns 微推，进场分两段（背景 360ms 淡入、信息层延后 90ms 上浮 26dp） |
| 剧照缺失降级 | 没有 backdrop（未刮削 / 本地 CMS）不再把竖版 2:3 海报硬裁铺 16:9（那样是 4 倍放大再模糊，糊成灰块）；改为海报压成低透明氛围底 + 右侧立一张 300dp 清晰海报，信息区让出右侧一条 |
| 焦点治理 | 影视墙进入即落焦点到第一行第一张；分类页/搜索页把焦点还给刚打开的那张卡（`FocusTarget` 记录行/卡标识）；详情页首焦落在第一个选集（无选集则第一个线路）；详情返回回到进入前的列表（不再一律弹回影视墙） |
| 收藏 | 详情页「☆ 收藏」切换，「收藏 · 历史」页横向展示，点击回详情 |
| 继续观看 | 播放器在 `onPause/onDestroy` 落库进度（线路、集数、集名、集地址、毫秒位），影视墙首行与详情页都能一键续播 |
| 播放 | `vod_play_from` / `vod_play_url` 按 `$$$`、`#`、`$` 解析线路与选集，Media3 播放 |
| 存储 | 配置 + 收藏 + 历史统一存 SharedPreferences（JSON），不引 Room/KSP |
| 增强影视墙 | 填了增强服务地址（MediaFusion）时，改由 `GET /api/v1/tvbox/wall` 一次返回整墙：自带 `vod_backdrop` 横版剧照与播放线路，标题栏显示「· 增强墙」 |
| **海报缓存代理** | 自动读取增强服务 `config` 里的 `imgProxy`，把**远程**源站海报改走 `GET /api/v1/img?w=480&u=…`：源站抓一次→压到 480×720 存盘，之后局域网秒出；本机 `/artwork/` 海报与同域地址仍直连，不做无意义的二次跳转 |
| 首启不打扰 | 打开 App 直接进影视墙空态（一句话 + 「打开设置」按钮并自动落焦点），不在首屏堆「两个地址」教程；两处地址只在「设置」页分组填写，顶栏入口已由「资源设置」收敛为「设置」 |
| **导航页入口** | 可以把「导航页」当地址填（如 `http://www.饭太硬.cc/tv`）：用浏览器 UA 抓 HTML → 抽 `data-clipboard-text` / `href` / 裸 URL → 逐个试解析，能用的合并进墙，不能用的在设置页逐条列出结局（多少站 / 为什么不行） |
| **加载诊断** | 按 magic 分清「返回图片（反爬占位）/ 返回 HTML（导航页）/ zip 包 / 加密配置 / 不是 JSON」；type 3 站点会独立保留 Java Spider 描述（类名、ext、包地址、MD5），设置页展示数量与状态；`.so` / `.guard` 加固包明确标记不支持，明文 `classes.dex` 也仅识别为候选，执行由下面的 Java Spider 运行桥负责 |
| **Java Spider 运行桥** | `type 3` 站点不再只是“已识别”：按 `spider` 字段下载 jar → 校验配置里的 `;md5;` → `DexClassLoader` 加载 → 反射调包内 `com.github.catvod.spider.Init.init(Context)` → new 出 `com.github.catvod.spider.<类名>`、传入站点 `ext` 初始化 → 把首页/分类/详情/搜索翻译成 spider 方法调用，返回的 JSON 复用 type 1 的解析。宿主 API 由 `app/libs/catvod-api.jar` 提供（与 spider 编译期签名一致，避免 `NoClassDefFoundError`） |
| **spider 参与影视墙** | 识别到的 spider 站点进影视墙，最多铺前 12 个（一个接口常有 99 个站，全铺就是 99×18 张海报，电视扛不住）；设置页逐条显示结局：`✓ 已运行（首页，返回 N 字节）` 或 `✗ 卡在哪一步` |
| **DNS 兜底** | 盒子的系统解析器经常解不了 .cf 这类域名（Unable to resolve host），CmsClient 的系统解析失败后自动用 UDP 直查 223.5.5.5 / 119.29.29.29 / 1.1.1.1 / 8.8.8.8（A，必要时 AAAA），不再把 DNS 故障直接甩给用户 |
| **导航页判定修正** | 只含 type 3 的入口不再显示 ✗ 0 站：改为 ✓ 99 spider，并说明「交给 App 内运行桥」；加固包文案也改成「自带 native 解密，运行桥可直接加载」，不再残留「当前版本无法运行」的旧结论 |
| **手机横屏紧凑档** | 归一后宽度 < 760dp 自动切紧凑布局（`ui/Responsive.kt` 的 `Ui` 尺寸令牌）：页面边距 40→16dp、横向卡片 158→100dp、栅格最小列宽 150→92dp、页头 26→19sp、详情主标题 30→20sp、详情海报 196→108dp；配置页与详情页改为可滚动，360dp 高度不再裁掉底部按钮 |
| **显示环境调试面板** | 「资源设置」页底部显示：像素分辨率、系统 dp、密度、字体缩放、归一系数、可用 dp、当前档位；并有「强制紧凑布局」开关（持久化到 SharedPreferences），可在电视上直接预演手机横屏那一档，不必换设备 |
| 分辨率适配 | 密度归一：部分 4K 盒子仍报 320dpi（dp 空间 1920×1080），`CineWallTheme` 按 dp 宽度把密度拉回 960dp 基准，720p/1080p/4K 视觉尺寸一致；系统栏走 edge-to-edge 隐藏；网格用 Adaptive、标题栏状态文字改 `weight + widthIn`，不再有固定 440/520dp 造成的窄屏裁切 |

## 0.13 / 0.14 新增

| 能力 | 说明 |
| --- | --- |
| release 签名 | `signingConfigs` 从 `local.properties` 的 `RELEASE_*` 读 keystore，release 包名 `com.cinewall.tv`；没配密钥时自动退回 debug 签名，不会编译不过 |
| 音轨 / 字幕切换 | 播放页「更多」按 `Tracks.Group` 列音轨与内嵌字幕，`TrackSelectionOverride` 一键切换，`setTrackTypeDisabled` 关字幕，不重建播放器、不打断播放 |
| 外挂字幕 | `MediaItem.SubtitleConfiguration` + `DefaultMediaSourceFactory`：srt/ass/vtt 按后缀推 mime，播放页可当场贴地址（换字幕保留进度），设置页存默认值 |
| 解码方式 | 自动 / 优先硬解 / 强制软解三档（自定义 `MediaCodecSelector`）；软解走 Android 自带 `softwareOnly` codec，不引 ffmpeg 扩展、不增包体 |
| 分类筛选 | 读配置里的 `filters`，分类页出「地区/年份/类型」胶囊；HTTP CMS 发 `f=<json>`，spider 站转成 `categoryContent` 的 `extend` |
| 直播 | `LiveSource` 解 m3u 与 TVBox `#genre#` txt，分组胶囊 + 频道列表 + 点击播放（EPG 未做） |
| 网盘浏览 | AList（`/api/fs/list` + `/api/fs/get`）与 WebDAV（`PROPFIND` + Basic Auth）只读浏览，视频文件直接丢给播放页（带请求头） |
| 直播 + 节目单 | `LiveSource` 解 m3u / `#genre#` txt；`EpgGuide` 解 XMLTV，频道名归一模糊匹配，行内显「正在播 + 时段」，节目单弹层带当前节目高亮；频道可 ★ 收藏 |
| 起播容错 | 起播失败或缓冲超 20 秒 → 同线路重试 → 换下一条线路 → 换下一个源（最多 3 次，过程写进轨迹，「更多」里可关） |
| 搜索体验 | 搜索历史（12 条、可点回搜、可清空）；结果按「能直接播 > 有海报 > 命中关键词 > 年份新」排序；空结果给可执行建议 |
| 来源页线路探测 | 每个源在选之前就标明「N 线路 · M 集 · 4K/1080P」：并发 4 路、单站 9 秒超时、失败静默，探测到的详情顺手缓存，选源不再重复请求 |
| 详情页相关推荐 | 看完一部能接着点：先给「墙上同类型」本地候选（0 请求），再拿该站分类页第一页换成更好的那版；只有推荐不会卡详情 |
| 遥控快捷键 | 数字键 0-9 跳 0%~90%、长按确认键 2 倍速（松手/切后台都还原原倍速）、MENU 键随时开选集 |
| 启动提速 | 影视墙缓存 `boot()` 预热（IO 读盘）+ 新增配置缓存（站点/解析接口/spider 清单），冷启动先出墙、先能点分类，配置回来再覆盖；`WallCache` 读写都不在主线程 |
| 遥控 / 手势 | 控制层收起时：左右 ±10 秒、上下调音量、确认键播放暂停（电视遥控）；双击屏幕左/右 1/3 跳 10 秒、双击中间暂停（平板/手机）；控制层 6 秒无操作自动收起 |

## 分辨率与显示

| 设备 / 输出 | dp 空间 | 表现 |
| --- | --- | --- |
| 720p 电视（tvdpi 213） | 962×541 | 与 1080p 视觉一致 |
| 1080p 电视（320dpi） | 960×540 | 设计基准，最佳 |
| 4K 电视（640dpi） | 960×540 | 与 1080p 一致 |
| 4K 盒子（仍报 320dpi） | 1920×1080 | 主题内密度归一 → 视觉等同 1080p |
| 平板横屏（≥ 700dp） | 700~1280 | 网格自动增减列，标题栏状态文字收窄，可用 |
| 手机横屏（< 760dp） | 约 640×360 | 自动切**紧凑档**：边距 16dp、卡片 100dp、网格最小列宽 92dp、页头 19sp、详情海报 108dp 且整页可滚 |

增强墙的降级：增强服务不可达时自动回到"各源并发拉首页"的本地模式，不影响使用。
详情页背景优先用 `vod_backdrop`（TMDB 剧照），缺失才退回竖版海报。

**海报代理的取用顺序**：`config` 顶层的 `imgProxy` → 没有就按增强服务地址推导 `<server>/api/v1/img?u=` → 两者都没有则直连源站。
只填了增强服务地址（不填 CMS 配置）也能自动用上代理。实测单张从 749 KB 降到 79 KB，服务端冷启动 2.1 s、命中 0.01 s。

进度说明：历史记录保留**最近 100 条**，同一部片只留一条（按 `siteKey + vodId` 覆盖）；续播时若源站直链已过期，会提示回详情重新选线路。

## 第三方组件与许可

- `app/libs/catvod-api.jar`：来自 [FongMi/CatVodSpider](https://github.com/FongMi/CatVodSpider) 的 `app/libs/catvod-api.jar`（CatVod / TVBox 系谱，GPL-3.0）。它只提供 `com.github.catvod.*` 宿主 API，让按这套签名编译的 spider 包能在这里链接到同名类。**分发本项目须一并遵守该许可**；若要去掉它，就得自己复刻整套宿主 API（数千行量级，且签名稍有出入就是运行时 `NoSuchMethodError`）。
- `CatVodSpider` 的示例 spider 包仅用于验证，不入库（`spiderlab/` 已在 `.gitignore`）。
- `minSdk` 由 24 抬到 **26**（Android 8.0）：宿主 API 用了 `invokedynamic` 方法句柄，D8 只允许 min-api 26+；电视盒子基本都在 8.0 以上。

## 尚未实现（路线图）

1. `type 3` spider **加固包兼容性**（运行桥已就位：jar+MD5+DexClassLoader+Init.init+ext；真实失败原因会在设置页逐条列出，例如某个包依赖宿主的特定 API 版本）
2. 搜索分页（当前每站只取第 1 页）
3. 播放解析接口（pars）：非直链源需要 jx 解析
4. 图片层 Coil 显式磁盘缓存上限 + Referer 兜底（未配增强服务、直连防盗链站时仍可能 403）

## 模拟器验证（没有真机时）

SDK 侧的模拟器已经装好，AVD 名 `cinewall`（android-34 / google_apis / x86_64，`hw.ramSize=2048M`，无 SD 卡）：

```powershell
powershell -File tools\emu-selfcheck.ps1            # 起模拟器 → 装 APK → 截图 → 收 logcat
powershell -File tools\emu-selfcheck.ps1 -Apk dist\CineWall-0.8.1-debug.apk
```

脚本会先检查资源再动手，因为 Windows 上的模拟器有两条硬约束：

- **提交内存余量必须 ≥ 2560MB**（`CommitLimit - Committed`，与 `-Memory` 无关）。不足时脚本打印差额并以退出码 2 结束，不会硬启把机器拖死。释放办法：关一个 JetBrains IDE（IDEA 约 2GB）、`wsl --shutdown`（vmmemWSL 约 3GB）、或加大页面文件。
- **物理内存也要留得住 qemu**。实测宿主只剩几百 MB 时，模拟器能通过门槛启动，但开机途中 qemu 会 `ERROR: failed to allocate 67584 bytes` 直接崩掉。

局限要认清：x86_64 镜像里没有 ARM 的 `wexguard_v*.so`，spider 那一段在模拟器上必然停在 ABI 不匹配（设置页显示 ✗）。模拟器能验证安装、启动、配置页、影视墙/分类/搜索的布局与交互、分辨率适配；**验证 spider 必须用 ARM 盒子或其他 ARM 设备**（`adb connect <ip>` 即可）。

这条 ABI 边界已经实测到底了（0.8.2）：把饭太硬那份加固包拉下来拆开，`assets/` 里只有 `wexguard_v7.so`（ELF machine=40，armeabi-v7a）和 `wexguard_v8.so`（machine=183，arm64-v8a），没有任何 x86/x86_64 变体，所以 `DexNative` 的静态初始化在模拟器上必挂 `ExceptionInInitializerError` → `Init.init 跳过：InvocationTargetException`。包本身下载、校验 MD5、dex 加载、oat 生成都是通的，卡住的只有 native 解密那一层。

顺带记一个 targetSdk 34 的坑：`DexClassLoader` 拒绝加载可写目录里的 dex（`SecurityException: Writable dex file ... is not allowed`）。`SpiderRuntime.ensureJar` 落盘后会立刻 `setReadOnly()`，换包时先摘只读位再覆盖；老缓存若还是可写，走缓存命中分支时也会顺手收紧。

### 用明文 spider 证明运行桥本身是通的

加固包在 x86 上过不了 ABI，但「运行桥」和「加固」是两件事，可以拆开验：`tools/spiderlab-plain/` 里放了一个自己造的明文 spider（`com.test.FakeSpider`，不带 .so、不加密，返回固定的 JSON）。

```powershell
pwsh -NoProfile -File tools\spiderlab-plain\build.ps1     # 产出 out\spider.jar + out\tv.json
python -m http.server 8899 --bind 0.0.0.0 --directory tools\spiderlab-plain\out
# App 的「资源接口」填 http://10.0.2.2:8899/tv.json（10.0.2.2 是模拟器眼里的宿主机）
```

实测结果（android-34 / google_apis / x86_64）：设置页解析出 1 个 type 3 站点，jar 落到 `files/spiders/`（只读，23084 字节），dex 加载并生成 `oat/`，影视墙输出 **`影视墙就绪：1 行 / 8 张海报`**，行标题 `本地明文源 · 8 部`，点开详情能看到 `本地测试影片 1 / 2026 · 本地 · 测试` 与线路 `本地线路`。也就是说 `CmsClient → SpiderRuntime.page → Spider.homeContent → parseJson → WallLoader → DetailScreen` 整条链路是通的，唯一卡住的是加固包的 ARM native 层。

> 官方 `android-emulator-container-scripts`（Docker 容器化模拟器）在本项目环境下不可用：它要求 Linux + `/dev/kvm`，并明确不支持 Windows/macOS 的 Docker Desktop 做 KVM 加速。这里走 SDK 原生模拟器（WHPX 加速），功能等价、少一层容器。

> 另一个坑：这台机器上跑久了的 AVD，`screencap` 会把旧的帧合成残留一起截下来（影视墙、详情页、设置页三屏拼在一张图里）。`swiftshader_indirect`、`host`、`guest` 三种 GPU 模式、`-no-window` 与带窗口都复现过。判断界面是否正常以 `uiautomator dump` 的文本层级为准，必要时 `-wipe-data` 重建 AVD 再抓图。

## 构建

要求：JDK 17+，Android SDK（platform 34、build-tools 34.0.0）。

```powershell
.\gradlew assembleDebug
```

产物：`app\build\outputs\apk\debug\app-debug.apk`

安装到电视：

```powershell
adb connect 192.168.1.x:5555
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

或用 U 盘拷 APK 到电视直接安装（设置里允许安装未知来源）。

电视上用遥控器输入长地址基本不可行，可以直接从命令行注入配置：

```powershell
adb shell am start -n com.cinewall.tv.debug/com.cinewall.tv.MainActivity `
  --es config "http://192.168.1.11:18091/api/v1/tvbox/config"
```

## 配置示例

资源接口填你自己的 MediaFusion：

```
http://192.168.1.11:18091/api/v1/tvbox/config
```

或填任意饭太硬单仓/多仓 JSON 地址。多仓会自动展开成多个站点，每个源在墙上各占一行。

## 代码结构

```
app/src/main/java/com/cinewall/tv/
├── MainActivity.kt        # 三屏状态机入口
├── AppState.kt            # 全局状态 + 加载/打开详情/播放
├── PlayerActivity.kt      # Media3 全屏播放
├── data/
│   ├── Models.kt          # TvSite / Vod / CmsPage / WallRow / PlayLine
│   ├── Jsonx.kt           # 容错读取 JSON 字段
│   ├── CmsClient.kt       # type 0/1 采集客户端 + XML/JSON 解析
│   ├── ConfigLoader.kt    # 单仓/多仓配置解析
│   ├── WallLoader.kt      # 影视墙数据装配（并发）+ 分类表
│   ├── SearchLoader.kt    # 跨站搜索与去重
│   ├── PlayParser.kt      # $$$ / # / $ 播放结构解析
│   ├── Library.kt         # 收藏与历史（StoredSite/FavoriteEntry/HistoryEntry）
│   └── Store.kt           # 地址持久化
└── ui/
    ├── Theme.kt           # 暗色 + 金色点缀
    ├── Components.kt      # 海报卡 + 胶囊按钮（三屏共用）
    ├── WallScreen.kt      # 海报墙（含「继续观看」首行）
    ├── CategoryScreen.kt  # 分类网格 + 翻页
    ├── SearchScreen.kt    # 跨站搜索
    ├── LibraryScreen.kt   # 收藏 · 观看记录
    ├── DetailScreen.kt    # 沉浸式详情 + 收藏/续播
    └── ConfigScreen.kt    # 资源设置
```

## 0.8.4 详情页：Netflix 式沉浸观感

观感由四件事撑起来，缺一件就退回"资料页"：

1. **满屏画面**：有横版剧照用剧照，没有就把竖版海报铺满整屏 + 14dp 轻模糊（早期用 20dp，糊成灰片）；配套 14s 一次的 Ken Burns 微推，静止画面也有呼吸。
2. **单层压暗，不叠黑**：纵向 `B3000000 → 59101014 → Bg`、横向 `CC000000 → 66000000 → 1A000000`；底色只压住文字区，画面主体要能透出来。
3. **阅读顺序照 Netflix 走**：大标题（`Ui.detailTitle`，行高 1.2 倍）→ 元信息压成一行（年 · 地区 · 类型 · 评分 · N 集）→ 主操作（金色实心 `PlayButton`，文案「继续观看 / 播放 第N集 / 播放」+ 次要「收藏」）→ 主演 + 简介 → 「选集」标签 + 线路 chip + 集数。
4. **不再重复摆竖版海报**：背景已经就是那张图，右侧再立一张会让页面回到资料页；大屏文案宽度限 760dp，否则 2200px 宽屏上简介拉成一行读不动。

`maxHeight ≥ 520dp` 时信息块整体下沉 24% 屏高，先给画面再给字；手机横屏只有 345dp 高则不压，否则选集被挤出首屏。

## 0.8.5 spider：先能诊断，再谈能不能跑

0.8.4 之前"spider 不出片"始终定不了位，因为设置页那行字被 `maxLines` 裁掉了，用户又说不出原因。这一版把排障做成硬材料：

1. **诊断文件**：每次加载接口后自动写 `Android/data/<包名>/files/spider-diag.txt`，内含设备型号 + ABI、包下载结论、每个站点的结局、以及**不截断的 cause 链**（`IOException(HTTP 404)` 这种一眼定位）。设置页直接显示该路径。
2. **包层面先说清楚**：`ensureJar` 现在会分辨「命中缓存 / 下载多大多大 / MD5 是否一致 / **body 是不是一张 JPEG**」。饭太硬这类站点被反爬时会把 jar 换成图片，旧逻辑只会报"包只有 N 字节，不像有效 jar"，说不出是被反爬。
3. **`Init.init` 失败会被记住**：加固包 native 层跑不起来（`UnsatisfiedLinkError` / `EM_AARCH64 instead of EM_X86_64`）时，站点报错会带上"包初始化也失败了：…"，不再只有一句"包里没有这个类"。
4. **ext 直连兜底**：spider 抛错或返回空时，从站点 `ext` 里挖第一个像采集接口的 http 串，按 type 1 再取一次首页；成功就把这个站**换**成 HTTP 站点（货架、详情、分类、搜索全都走它）。实测：`type 3 + ext=http://api.ffzyapi.com/api.php/provide/vod/`，spider 因 jar 404 失败 → 兜底拿到 20 条 → 影视墙 2 行 / 36 张。
5. **单站 25s 超时**：99 站里有一个站挂住不复，整面墙就永远"正在加载"；现在超时只让该站缺货架。

诊断文件长这样（模拟器实测）:

```
设备：Google sdk_gphone64_x86_64 / Android 14
ABI x86_64,arm64-v8a（64 位进程）
--- 站点结局 ---
sp_fbtest  ↩ spider 不可用，ext 直连可用（20 条 · http://api.ffzyapi.com/...）
--- 事件流水 ---
[sp_fbtest] 首页 ✗ 23ms｜IOException(HTTP 404)
[sp_fbtest] ext 直连兜底成功 ... → 20 条
```

## 发布新版（维护者）

应用内更新直接读 GitHub Releases 的 `latest`：

1. 改 `app/build.gradle.kts` 的 `versionCode`（+1）与 `versionName`（`X.Y.Z`）。
2. `./gradlew assembleRelease`，release 包自动用 `local.properties` 里的 keystore 签名。
3. 在 GitHub 建 release，**tag 必须是 `vX.Y.Z`**，**asset 名字必须是 `CineWall-X.Y.Z.apk`**
   （API 被限流时会走 `/releases/latest` 的 302 兜底，那条路靠这个命名推算下载地址）。
4. 已装的旧版本在设置页「检查更新」即可看到新版并直接下载安装。


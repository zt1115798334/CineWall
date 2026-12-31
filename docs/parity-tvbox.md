# 影视仓（TVBox）功能对照表

对照对象：本机装的 `com.huawei.himovceie`，versionName 5.0.46 / versionCode 146，基于 TVBox OSC 改的套壳。
对照依据是反编译出来的 `AndroidManifest.xml`（14 个 Activity）、`res/layout`（250 个布局，业务布局 60 余个）、
以及 `player_vod_control_view` 里逐个控件 id 的还原（`aapt2 dump resources`）。

状态图例：**✓** 已实现并真机验证 · **◐** 已实现待验证 · **○** 未开始 · **–** 主动不做（并说明理由）

## 一、页面（Activity 级）

| 影视仓页面 | 作用 | CineWall | 说明 |
|---|---|---|---|
| HomeActivity | 首页：多 tab（影视/直播/网盘/我的）+ 分类 + 网格 | ✓ | CineWall 首页是**聚合影视墙**（一部片一张卡、角标 N 源），主线同影视仓，视觉保留自身特色 |
| DetailActivity | 影片详情：背景图 + 海报 + 元信息 + 线路 + 选集 | ✓ | 满屏 backdrop + 左海报 + 右主演/简介 + 线路 chip + 剧集 chip |
| PlayActivity | 播放页 + 控制层 | ✓ | 0.10.0 重做；0.12.1 补分辨率/带宽 HUD、单集循环 |
| SearchActivity | 搜索：热词 + 历史 + 跨源结果 | ✓ | 跨源并发搜索、跨站去重；热搜榜尚未做（见 o） |
| FastSearchActivity | 边输边搜的快捷搜索 | ✓ | 0.12.1：输入停手 700ms 且 ≥2 字自动搜，不再每敲一字打一轮全站 |
| HistoryActivity | 观看历史 | ✓ | 与收藏合并在「收藏 · 历史」页 |
| CollectActivity | 收藏 | ✓ | 同上 |
| SettingActivity | 设置 | ◐ | 已有资源接口 / 增强服务 / 显示调试；0.10.0 增解析接口与网盘凭证 |
| DriveActivity | 网盘（AList/WebDAV 挂载浏览） | ○ | 影视仓走的是 alist/webdav 挂载，不是自己实现网盘协议；CineWall 先做「分享链接直解」，浏览页后续 |
| LivePlayActivity | 直播 + EPG | ○ | 需要直播源配置与 EPG 解析，排期在后 |
| PushActivity / PushDetailActivity | 手机推片到电视（扫码/局域网） | – | 平板/手机端自身就是播放端，推片场景不成立 |
| BackUpActivity | 配置备份/恢复 | ✓ | 0.12.0：导出 JSON（接口/parses/网盘凭证/收藏/历史）落盘并进剪贴板，剪贴板可恢复 |
| CrashActivity | 崩溃捕获页 | ✓ | 0.12.0：全局 UncaughtExceptionHandler → filesDir/last-crash.txt → 崩溃页可一键复制 |
| SplashActivity | 启动页 | – | 冷启动靠墙面缓存已能 9 秒出墙，不插广告式启动页 |

## 二、设置项（activity_setting / setting_item）

| 影视仓设置项 | CineWall | 说明 |
|---|---|---|
| 配置地址 | ✓ | 资源接口（单仓/多仓/导航页/内置源） |
| 直播地址 | ○ | 随直播一起做 |
| 线路切换（播放线路偏好） | ✓ | 详情页线路 chip + 播放页「更多」里切线路 |
| 播放器内核（Exo / IJK / 系统） | – | 只装 ExoPlayer（media3），IJK 需另带 so，包体会大 30MB+，暂不做 |
| 解码方式（硬/软） | ○ | 后续：ExoPlayer 的 `DefaultRenderersFactory.setExtensionRendererMode` |
| 渲染方式（SurfaceView / TextureView） | ○ | 后续：PlayerView 的 surface_type |
| 搜索线程数 | ✓ | 固定并发（SearchLoader），无需暴露 |
| EXO 缓冲时长 | ○ | 后续 |
| 历史记录条数 | ✓ | 0.12.0 可调 30/50/100/200，裁剪立即生效 |
| 首页数据源列数 | ✓ | 设置里「强制紧凑布局」+ 响应式列数 |
| 弹幕开关 | – | 无弹幕数据源 |
| 操作偏好（平板/电视） | ✓ | 响应式布局按可用 dp 自动切档，可强制紧凑 |
| 关于/版本 | ✓ | 设置页底部状态与显示调试面板 |
| **解析接口（parses）** | ✓ | 0.10.0：解析配置里的 `parses`，播放前按顺序试 |
| **网盘凭证（夸克 Cookie / 百度 BDUSS）** | ◐ | 0.10.0：设置页可填，播放时用于取网盘直链 |

## 三、播放页控制层（player_vod_control_view 逐控件）

| 影视仓控件 id | 含义 | CineWall |
|---|---|---|
| `tv_info_name1` | 顶部片名/集名 | ✓ 顶部左侧两行（片名 + 源·线路·倍速） |
| `tv_videosize` | 分辨率 | ✓ 顶部 HUD 显示 `1920×1080` |
| `tv_net_speed` / `tv_play_load_net_speed` | 网速 | ✓ 带宽估计 Mbps/kbps |
| `tv_speed_play` | 当前倍速 | ✓ |
| `tv_sys_time` | 系统时间 | ✓ |
| `seekBar` + `curr_time` + `total_time` | 进度 | ✓ Slider + 双时间 |
| `play_pre` / `play_next` | 上一集 / 下一集 | ✓（播完自动下一集） |
| `choose_play`（choose_play_layout 的 mGridView） | 选集面板 | ✓ 选集弹层，当前集高亮 |
| `play_speed` | 倍速 | ✓ 0.5/0.75/1/1.25/1.5/2/3 |
| `play_scale` | 画面比例 | ✓ 适应/填充/拉伸 |
| `more_fuc`（more_fuc_pop） | 更多（横竖屏/时间/内核） | ◐ 现在是「线路 / 源」清单 + 重试 + 换源 |
| `more_source_dialog_select` | 换源 | ✓ 播放页「换源」直接换站并重拉详情 |
| `danmu` | 弹幕 | – 无弹幕源 |
| `zimu_select` / `dialog_search_subtitle` | 字幕 / 在线搜字幕 | ○ |
| `audio_track_select` | 音轨 | ○ |
| `circulate` | 循环播放 | ✓ 「更多」里单集循环开关 |
| `play_retry` / `play_refresh` | 重试 / 刷新 | ✓ 失败弹层「重试」+ 「更多」里重试当前集 |
| `mp3Bg` | 音频播放背景 | – 纯视频场景 |
| `parse_root` | 解析中/失败浮层 | ✓ 解析链结论（trail）直接画在失败卡片里 |

## 四、解析链路（这是影视仓能播「分享页」线路的关键）

| 环节 | 影视仓 | CineWall 0.10.0 |
|---|---|---|
| 配置 `parses`（JSON 解析接口） | 读取并用于解析 | ✓ `ConfigLoader.parseParses` → `Store` 落盘 → 播放前逐个试（type 0 拼接 / type 1 POST，带 `ext.header`） |
| 网盘分享直解 | 靠 alist/网盘驱动 | ◐ `Netdisk`：阿里云盘**匿名可播**（share_token → 列文件 → 转码 m3u8）；夸克/百度列文件匿名、取直链需 Cookie |
| 页面直链兜底 | 有 | ✓ 抓 HTML 正则抽 m3u8/mp4/mpd |
| 失败可解释 | 有 toast | ✓ 每条线路把「网盘不行 / 解析接口无果 / 页面没地址」写进失败卡片 |

## 五、下一步排期

1. 直播（LivePlayActivity + EPG）与 `直播地址` 设置项；
2. Drive 页（AList/WebDAV 挂载浏览、播放）；
3. ~~字幕（内嵌）/音轨~~、~~分辨率与网速显示~~；外挂字幕（在线 sub 接口）待接；
4. 备份/恢复、崩溃页；
5. FastSearch（边输边搜）、热搜榜。

## 六、0.12.x 排查结论（距离「可上线」还差什么）

已经补掉的（0.12.0 / 0.12.1）：崩溃兜底页、配置备份恢复、历史条数可调、分辨率与带宽 HUD、单集循环、FastSearch 防抖、首页骨架屏与「重新加载」。

还差的部分，按上线优先级排：

| 项目 | 为什么必须做 | 现状与建议 |
|---|---|---|
| ~~release 签名 + 混淆策略~~ | 已做（0.13.0） | `signingConfigs` 从 `local.properties` 的 `RELEASE_*` 读 keystore，release 用正式包名 `com.cinewall.tv`；R8 暂关（99 个加固 spider 靠反射 + 动态 dex，逐类 keep 成本高，等混淆规则补齐再开） |
| ~~字幕 / 音轨~~ | 已完成（0.13.0 / 0.14.0） | 内嵌轨道走 `Tracks.Group` + `TrackSelectionOverride`；外挂 srt/ass/vtt 走 `MediaItem.SubtitleConfiguration`（`DefaultMediaSourceFactory` 合并，按后缀选 mime），播放页「更多」带地址输入框、设置页存默认值 |
| **遥控/手势手感** | 已做（0.18.0） | 控制层收起时方向键接管：左右 ±10 秒（可长按连发）、上下调音量、确认键播放/暂停；触屏双击左/右 1/3 跳 10 秒、双击中间暂停；控制层 6 秒无操作自动收起（任意按键都重置计时），展开时方向键仍归控件做焦点导航 |
| ~~解码方式（硬/软）~~ | 已做（0.14.0） | `DefaultRenderersFactory.setEnableDecoderFallback(true)` + 自定义 `MediaCodecSelector`（自动/优先硬解/强制软解三档，软解用 Android 自带 `softwareOnly` codec，**不引 ffmpeg 扩展、不增包体**）；过滤为空自动退回完整列表 |
| ~~直播 / EPG~~ | 已完成（0.14.0 / 0.15.0） | `LiveSource` 解析 m3u 与 TVBox `#genre#` txt；`EpgGuide` 解 XMLTV（`channel`/`display-name`/`programme`，时间带不带时区都认），频道名归一后模糊匹配；列表行显「正在播 + 时段」，点「节目单」看当天时间轴（当前节目 ▶ + 简介 + 进度），30 秒自动跨节目；频道可 ★ 收藏，顶部出「收藏」分组 |
| ~~Drive（AList/WebDAV）~~ | 已做（0.14.0） | `DriveClient`：AList `POST /api/fs/list` + `/api/fs/get`（`raw_url` 缺失退回 `/d/` 直链）、WebDAV `PROPFIND`（Basic Auth，播放时经 `EXTRA_HEADER` 带头）；只读浏览，不做上传删除 |
| ~~分类筛选（`dialog_grid_filter`）~~ | 已做（0.14.0） | `TvSite.filtersText` ← 配置里的 `filters`，`Filters.parse(filtersText, typeId)` 出「地区/年份/类型」胶囊；HTTP CMS 发 `f=<json>`，spider 站在 `categoryContent` 的第 4 个参数（`extend`）里收到 |
| **来源页线路提示** | 已做（0.20.0） | 每行在站点名/备注之后补「N 线路 · M 集 · 4K」，来源页打开即探测（并发 4、单站 9 秒超时、失败静默，首批让开主搜索 2.5 秒）；探测到的详情进缓存，点源进详情不再重复请求 |
| **详情页相关推荐** | 已做（0.20.0） | 详情页底部「同类型推荐」横排，先给墙上同类型本地候选，再由该站分类页第一页替换（10 秒超时、排除同名片）；从推荐进详情不会污染回退链路 |
| **播放器快捷键** | 已做（0.20.0） | 数字键 0-9 跳 0%~90%；长按确认键 2 倍速、松手与切后台都恢复用户原倍速；MENU 键随时开选集 |
| ~~启动提速~~ | 已做（0.19.0） | 影视墙缓存提前到 `boot()` 预热（读盘走 IO，不卡首帧）；新增 `ConfigCache` 把上次解析出的站点/解析接口/spider 清单落盘，冷启动直接用，配置 HTTP 回来再覆盖（省掉 1–3 秒空窗）；`WallCache` 读写全部移出主线程 |
| **起播容错（自动降级）** | 已做（0.16.0） | `recover()`：失败或缓冲 >20s → ①同线路重试 ②换下一条线路 ③换下一个源，最多 3 次；过程写进播放页轨迹，「更多」里可开关 |
| **搜索体验** | 已做（0.17.0） | 搜索历史（12 条、点一下就回搜、可清空）；结果排序改为「能直接播 > 有海报 > 名字命中 > 年份新」，不再按谁先回来；空结果给出「去掉副标题/季数」「点最近搜过」两条可执行建议 |
| **在线字幕搜索 / 弹幕** | — | 主动不做：无稳定数据源，做了也是半残 |

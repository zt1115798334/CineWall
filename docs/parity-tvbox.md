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
| ~~字幕 / 音轨~~ | 已做内嵌（0.13.0） | 播放页「更多」里按 `Tracks.Group` 列音轨与字幕，`TrackSelectionOverride` 切换、`setTrackTypeDisabled` 关字幕；**外挂 srt/ass 未做**，下一步接 `SubtitleConfiguration` |
| **解码方式（硬/软）与渲染方式** | 老盒子硬解 H.265 会黑屏，这是 TVBox 用户最常见的投诉 | `DefaultRenderersFactory.setEnableDecoderFallback(true)` + 设置项；软解需要另带 ffmpeg 扩展，包体会涨 30MB |
| **直播 + EPG** | 影视仓用户一半时间在看直播 | 需要 `m3u/txt` 直播源解析 + EPG XMLTV，工作量大，建议单独立项 |
| **Drive（AList/WebDAV）** | 影视仓的「网盘」页就是挂 alist | 现在只做了分享链接直解；AList 有 HTTP API，接起来比自研网盘协议便宜 |
| **分类筛选（`dialog_grid_filter`）** | 分类页只能按「类型」拉，不能筛地区/年份 | 依赖 CMS 的 `filters` 字段，`TvSite` 要带上 filters 才能传 `ext` 参数 |
| **在线字幕搜索 / 弹幕** | — | 主动不做：无稳定数据源，做了也是半残 |

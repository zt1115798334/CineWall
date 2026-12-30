# type 3（spider）接入可行性验证报告

> 2026-12-30 · 验证对象：饭太硬 (`http://tvbox.xn--4kq62z5rby2qupq9ub.top/`) 的 spider 包
> 结论：**该源的 type 3 无法在 CineWall 中运行**，因为它是**加固包**，不是普通 spider jar。

## 1. 线上事实（实测）

| 检查项 | 结果 |
| --- | --- |
| 配置形态 | 单仓 JSON，顶层键 `spider, wallpaper, logo, sites, parses, doh, rules, ads` |
| `sites` 数量 | 99 |
| 类型分布 | `{3: 99}` —— **零个 type 0/1/2** |
| `api` 取值 | `csp_NewDouBanGuard`、`csp_PanConfigGuard` 等（spider 类名，不是 HTTP 地址） |
| `spider` 字段 | `http://oss4liview.moji.com/.../xxx.jpg;md5;d9a7b9f8074eb7fac55ac64a5f045227`（伪装成 jpg 的 jar） |

`csp_XxxYyyGuard` 的命名 → 展开为类 `com.github.catvod.spider.XxxYyyGuard`。

## 2. spider 包内部结构

下载后 1,117,932 字节，magic `50 4B 03 04`（ZIP）：

```
classes.dex                      40,684 B      ← 只有壳
META-INF/MANIFEST.MF                 69 B      Dex-Location: classes.dex
assets/wexguard_v7.so            48,364 B      ← 加固运行时（ARMv7）
assets/wexguard_v8.so            48,680 B      ← 加固运行时（ARMv8）
assets/wexshinidie.guard      1,054,274 B      ← 加密的真实代码（占总体积 94%）
```

`classes.dex` 共 **150 个类**，全部形如 `Lcom/github/catvod/spider/XxxGuard;`，且：

- 每个 Guard 类只继承 `com.github.catvod.crawler.Spider`，方法表里**只有 `<init>()V`**，没有任何 `homeContent/categoryContent/detailContent/searchContent/playerContent` 的实现体；
- dex 里存在 `Lcom/github/catvod/spider/DexNative;`，其方法是 `PUBLIC STATIC NATIVE`（JNI 入口）；
- 真实逻辑在 `wexshinidie.guard`（1 MB 密文）里，由 `wexguard_v7/v8.so` 在运行时解密并动态注册类。

即：**dex 是壳，代码在 native 里，属 WexGuard / ShiniGuard 系的一代加固**（作者用 "wex" 前缀命名加固产物，与配置里的 `csp_...Guard` 命名一致）。

## 3. 为什么 CineWall 跑不动

| 障碍 | 说明 |
| --- | --- |
| 壳层 | 加载到的 Guard 类没有任何业务方法，调用 `homeContent` 只会走到 native 分发；native 需要与壳同源的宿主环境（包名、签名、加载器、so 路径）才会解密 |
| ABI | 只有 `v7/v8` 两份 ARM so，x86 模拟器/部分电视盒子直接不可用 |
| 宿主校验 | 一代加固普遍会校验调用方；换 App 通常表现为崩溃或静默返回空数据 |
| API 面 | 即使解密成功，仍需复刻 `com.github.catvod.crawler.Spider`、`net.OkHttp`、`bean.*`、`utils.*` 一整套（这是 TVBox 自带的那部分） |

结论：**不是"缺几个 API 类"，而是"代码被加密 + 依赖 native 解密"，做不到合规直跑。**

## 4. 仍可做的路线

### D1. type 3 桥接（只吃未加固的 spider 包）— 推荐
大量第三方/自编 spider（含官方 CatVodSpider 发行包）是明文 `classes.dex`，无 `.so`、无 `.guard`。桥接需要：

1. `SpiderBridge`：下载 jar（识别 `;md5;` 后缀）、存 `filesDir/spiders/`、`DexClassLoader` 加载；
2. 在 App 内提供 `com.github.catvod.crawler.Spider` 等 API 类（Kotlin/Java 手写，接口签名对齐）；
3. 反射调用 `init(Context, ext)` → `homeContent(false)` / `categoryContent` / `detailContent` / `searchContent` / `playerContent`；
4. 把 spider 返回的 JSON 映射为现有 `Vod` / `PlayLine` / `Episode`，与 type 0/1 走同一条 UI 管道；
5. 加载前做**加固探测**：包里出现 `assets/*.so` 或 `*.guard` 即判为加固，给用户明确提示而不是静默失败。

工作量：中（主要是 API 面复刻 + 返回值映射），不需要 native。

### D2. 继续 type 0/1 + 自建 MediaFusion
已有能力，零成本；海报走 `/api/v1/img` 缓存代理。

### D3. 逆向脱壳
需要 dump native 解密后的 dex，破坏对方加固意图，且随源更新即失效，法律与维护风险都高 —— **不建议**。

## 5. 顺带要修的（无论走哪条）
App 目前对"配置加载失败"只有一句"接口加载失败/影视墙还是空的"，容易让人误判成地址写错。应改为结构化诊断：

- `总站点 / 可用 / 因 type 3 跳过` 三个数字直接进状态栏与设置页；
- 识别"返回 HTML（导航页）"与"返回图片（反爬占位图）"两种情况，给出针对性文案；
- 支持直接粘贴导航页 URL：浏览器 UA 抓 HTML → 抽 `data-clipboard-text` 候选 → 逐个试解析。

## 6. 复现命令

```powershell
# 1) 取配置
Invoke-WebRequest 'http://tvbox.xn--4kq62z5rby2qupq9ub.top/' -UserAgent 'okhttp/3.15.0' -OutFile config.json
# 2) 取 spider 包（去掉 ;md5;xxxx 后缀）
Invoke-WebRequest 'http://oss4liview.moji.com/thd_file/2026/12/24/8c3038c1f362ca21a4420512ef464c4d.jpg' -OutFile spider.jar
# 3) 看结构
Expand-Archive spider.jar out ; Get-ChildItem out -Recurse
# 4) 看类（build-tools 自带 dexdump）
dexdump -f out/classes.dex | Select-String 'Class descriptor'
```

## 7. 补充验证：FongMi/CatVodSpider 可用（推荐作为 M1 验收样本）

仓库：`https://github.com/FongMi/CatVodSpider`（基于 CatVod 的 Java / Python / QuickJS 爬虫范例）。
实测（2026-12-30，codeload 拉取 main 分支 25.5 MB）：

| 项 | 结果 |
| --- | --- |
| 工程形态 | Android app 模块，`namespace com.github.catvod`，Java 17，`build.bat` / `gradlew spiderJar` 打包（R8） |
| 预构建产物 | `jar/custom_spider.jar` 159 KB + `.md5` |
| 产物结构 | 仅 `classes.dex`（362,620 B）+ `MANIFEST.MF`，**无 `.so`、无 `.guard`** → 明文，可用 `DexClassLoader` |
| 类数 | 269（`com/github/catvod/spider/{Demo,AList,MQiTV,Market,Proxy,Push,DemoData}` + 合并后的 jsoup） |
| 代码真实性 | `Demo` 有 11 个方法（`homeContent/categoryContent/detailContent/searchContent/playerContent/init` 等），不是壳 |
| 宿主 API 契约 | `app/libs/catvod-api.jar` 151 KB / 59 个类：`com.github.catvod.crawler.{Spider,SpiderDebug}`、`com.github.catvod.net.*`(30)、`com.github.catvod.utils.*`(16) |
| 编译期依赖 | okhttp、gson、guava、androidx.annotation/core、jsoup（`implementation jsoup`），`quickjs-api.jar` 供 JS 爬虫 |
| type 3 三种形态 | Java：`api = "csp_Demo"` + 配置的 `spider` jar；Python：`api = "./python/spider.py"`；QuickJS：`api = "./javascript/spider.js"` |

结论：**这份仓库可以直接作为 type 3（Java 通路）的接口契约与验收样本**，与饭太硬的加固包形成对照 —— 前者明文可跑，后者加密不可跑。

### 许可提示
该仓库根目录无 LICENSE 文件；CatVod / FongMi 系项目通常为 GPL-3.0。`catvod-api.jar` 是编译产物。建议**按签名自行复刻** `com.github.catvod.*` 的必要类（签名属于接口事实），不要把原 jar 直接塞进 APK，避免把 CineWall 拖入 GPL 传染；README 里注明来源与致谢。

## 8. M1 实施清单（Java spider 通路）

1. **配置层**：`type 3` 站点不再直接丢弃，按 `api` 分流：`csp_Xxx` → Java 通路；`./x.py` → Python（后置）；`./x.js` → QuickJS（后置）。`ext` 原样保留（字符串或对象都转成字符串传给 `init`）。
2. **SpiderBridge**：下载配置里的 `spider`（剥掉 `;md5;<hash>`）、落 `filesDir/spiders/`、`DexClassLoader(jar, optimizedDir, null, parent)`。
3. **API 复刻**：`crawler.Spider`（抽象类 + 6 个方法签名）、`crawler.SpiderDebug`、`net.Net`（get/post + Cookie/Session + Result 回调）、`utils.*` 中被 spider 实际引用的部分；App 侧补 `jsoup`、`guava` 依赖。
4. **结果映射**：spider 返回 TVBox 原生 JSON（`{class:[{type_id,type_name}], list:[{vod_id,vod_name,vod_pic,vod_remarks,...}]}`）→ 现有 `Vod` / `VodClass`；`detailContent` 的 `vod_play_from` / `vod_play_url` 交给现有 `PlayParser`；`playerContent` 只支持 `parse=0` 直链，`parse=1` 先返回"需要解析器"。
5. **加固探测**：jar 内出现 `assets/*.so`、`*.guard`，或 dex 类只有 `<init>` → 判定不支持并给出明确文案（这正是饭太硬的形态）。
6. **依赖与体积**：`DexClassLoader` 只能在真机/模拟器验证；本机无设备，M1 以编译通过 + 结构校验为准，真机验收由你在电视上跑 `csp_Demo`。

### 边界
- 仅 ARM .so 的加固包永久无解（不合规逆向除外）。
- Python 通路需要 chaquo（+约 20 MB，且涉及 Python 运行时许可），QuickJS 可用 `quickjs-api.jar`（823 KB）后置。
- 部分 spider 依赖 Android UI（`Context`、`WebView`、主线程），在 App 内运行正常，在桌面 JVM 不可行。
## 9. CineWall 当前实现进度（2026-12-30）

本轮已在 CineWall main 完成配置层的第一步：

- `LoadedConfig.spiderSources` 独立保留 `type=3` Java Spider 描述，不再只在字符串诊断中丢失信息；
- 每条描述保留 `key/name/api/ext`，以及顶层 `spider` 包地址和 `;md5;` 校验值；
- 设置页单独列出已识别的 Java Spider 数量、类名、包地址和 ext 不执行提示；
- 这批描述尚未加入普通 `TvSite` 列表，因此不会误交给 `CmsClient` 当作 HTTP CMS 请求；
- 导航页解析补充了复制按钮常见 `copy(...)` / `clipboard.writeText(...)` 静态调用提取。

**明确边界：本轮没有实现 DexClassLoader 加载，也没有调用 Spider 方法。** 这不是 Java Spider 已经可用的版本。下一步必须先补齐 CineWall 自有的宿主 API 兼容层（`com.github.catvod.crawler.Spider`、网络接口和 JSON 结果契约），再通过未加固 Demo 包验证。远程 Spider 是第三方代码，正式执行前还应加入用户可见的来源信任/启用控制，并校验配置提供的 MD5。

## 10. 2026-12-30：加固包的真实机制 + 运行桥落地

### 10.1 反汇编结论（推翻此前“加固=不可跑”的判断）

对饭太硬 `spider` 包（`classes.dex` 40,684 B）做 `dexdump -d` 后看清了结构：

| 类 | 内容 | 含义 |
| --- | --- | --- |
| `com.github.catvod.spider.BaseSpiderGuard` | 每个方法只有 7 条指令：读私有字段 → `invoke-virtual` 到真正的 Spider → `return` | 它只是**转发壳** |
| `BaseSpiderGuard.<init>` | `getClass().getName()` → `com.github.catvod.spider.Init.getSpider(String)` → 存进私有字段 | 真正的实现不在这个包里 |
| `.../XxxGuard`（150 个） | 只有 `<init>()V`，`super` 是 `BaseSpiderGuard` | 每个站点一个空壳子类 |
| `com.github.catvod.spider.Init.getSpider` | `DexNative.getSpider(loader(), name)`（native） | 从 native 解密出的代码里取实例 |
| `Init.init(Context)` | `DexNative.getLoader(Context)`（native）→ 存成 `DexClassLoader` | 真正的 dex 由 native 返回的类加载器持有 |
| `DexNative.<clinit>` | 清理 `cacheDir` 里 `.wexfnw*` → 按 `Build.CPU_ABI` 选 `wexguard_v8.so`(64 位) / `v7.so`(32 位) → 从**自己 jar 的 `assets/`** 读出 → 写到 `cacheDir` 随机文件名 → `NativeFile.prepareForLoad` → `System.load(绝对路径)` | **.so 由包自己落盘并加载，不需要宿主参与** |

所以正确的结论是：这类包**不是“宿主要解密”**，而是包内的 `<clinit>` 自己 `System.load` 加固库、再由 `DexNative` 返回解密后的 `DexClassLoader`。宿主唯一要做的是：提供 `com.github.catvod.crawler.Spider` 及配套宿主 API，并**调用一次 `Init.init(Context)`**（TVBox 的 `JarLoader.invokeInit` 干的就是这件事）。这也解释了为什么它在影视仓/TVBox fork 里能跑，而“只识别不执行”的宿主里永远跑不起来。

### 10.2 本轮实现（CineWall v0.8.0）

- `data/SpiderRuntime.kt`：下载 jar（带 UA）→ 校验 `;md5;`（不符拒绝加载）→ `DexClassLoader` 缓存（99 个站点共用一个包）→ 反射 `Init.init(Context)` → `prepare(key)` → `init(Context, ext)`（失败退回 `init(Context)`）→ 把 home/category/detail/search 翻译成方法调用；失败原因压成一句话写进设置页。
- `CmsClient.page()` 增加 spider 分支：不再拼 HTTP 查询串，直接把这一页交给 spider，返回 JSON 与 type 1 同构，复用同一套解析。
- `AppState` 把 `spiderSources` 映射成 `TvSite(spiderApi, ext, jarUrl, jarMd5)` 参与影视墙（`SPIDER_WALL_MAX = 12`，99 个全铺会把电视拖死）。
- 宿主 API 直接使用 `app/libs/catvod-api.jar`（FongMi/CatVodSpider），并从包中剔除 `utils/Decoder`（缺内部类 `Decoder$Content`）；`minSdk` 24→26（D8 对 `invokedynamic` 的限制）。

### 10.3 仍然未知、只能在真机确认的部分

1. `DexClassLoader` 是否能把 jar 内 `assets/wexguard_v8.so` 作为**资源**读出来（`ClassLoader.getResourceAsStream("assets/…")`）。这一步在电视上失败会直接报在设置页，原因会写明。
2. 解密出来的真代码依赖宿主 API 的**具体版本**（`Net` / `OkHttp` / `Util` / `Crypto` / `Prefers` 等）。签名不合就是 `NoSuchMethodError`，只能按报错逐个补齐。
3. ARM 32/64 位选择依据 `Build.CPU_ABI`，模拟器（x86）上没有对应 `.so`，必然失败——真机验证必须用电视盒子。
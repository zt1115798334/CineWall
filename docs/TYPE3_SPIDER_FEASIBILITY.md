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

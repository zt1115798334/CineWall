package com.cinewall.tv.data

import android.app.Application
import android.content.Context
import android.util.Log
import com.github.catvod.crawler.Spider
import dalvik.system.DexClassLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * TVBox `type 3`（Java Spider）运行桥。
 *
 * 为什么需要它：饭太硬这类接口的 99 个站点全是 `api = csp_XxxGuard`，它们不是 HTTP 接口，
 * 而是**要下载一个 jar 包、在里面 new 一个 `com.github.catvod.spider.Xxx` 然后调用方法**。
 * 所以宿主要做三件 TVBox 做过的事：
 *
 *  1. 按顶层 `spider` 字段下载 jar，校验 `;md5;`（TVBox 不校验就等于信任任意二进制）；
 *  2. `DexClassLoader` 加载它，并反射调用包内的 `com.github.catvod.spider.Init.init(Context)`
 *     （加固包在这一步才把 `assets/wexguard_v*.so` 落盘 `System.load`，再由 native 解出真代码）；
 *  3. 反射 new 出 spider 实例，按站点 `ext` 初始化，然后把 home / category / detail / search
 *     这些调用翻译成方法调用。
 *
 * 这里的写法与 TVboxOSC 的 `JarLoader.parseJar / getSpider / invokeInit` 对齐（含 MD5 校验、
 * loader 复用、Init 全局初始化、实例缓存），差别只是去掉它那套多引擎卸载逻辑。
 */
object SpiderRuntime {

    private const val TAG = "SpiderRuntime"
    private const val UA =
        "Mozilla/5.0 (Linux; Android 13; TV) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/120.0 Mobile Safari/537.36"

    private lateinit var app: Application

    /** jar 路径 → 已初始化过的 classloader。同一个包只加载一次，99 个站点共用。 */
    private val loaders = ConcurrentHashMap<String, DexClassLoader>()

    /** 站点 key → 已下载到本地的包。 */
    private val jars = ConcurrentHashMap<String, File>()

    /** 站点 key → 已初始化的 spider 实例（同 TVBox，一个站点只 init 一次）。 */
    private val instances = ConcurrentHashMap<String, Spider>()

    /** `Init.init` 的失败原因（加固包 native 层跑不起来就卡在这），有值时能给站点一个明确的解释。 */
    @Volatile
    private var initFailure: String? = null

    /** 站点 key → 一行结局，供设置页如实展示（成功几条 / 失败在哪一步）。 */
    private val status = LinkedHashMap<String, String>()

    /**
     * 完整事件流水（不截断）。设置页那两行字被 `maxLines` 裁过，
     * 真正排障要靠这里：每个站点从「下载 → MD5 → 解包 → Init → 实例化 → 调用」哪一步断，写成一整条。
     */
    private val events = LinkedHashSet<String>()

    /** 包层面的最近一次结论，设置页顶部一行能看全。 */
    @Volatile
    var jarSummary: String = ""
        private set

    private val http = CmsClient()

    fun attach(context: Context) {
        if (!this::app.isInitialized) app = context.applicationContext as Application
    }

    fun ready(): Boolean = this::app.isInitialized

    fun snapshot(): Map<String, String> = synchronized(status) { status.toMap() }

    /** 这台机器能不能跑加固包，先看 ABI：包内只有 arm64-v8a / armeabi-v7a 的 .so。 */
    fun abiReport(): String {
        val abis = android.os.Build.SUPPORTED_ABIS.joinToString(",")
        val is64 = android.os.Process.is64Bit()
        return "ABI ${abis}${if (is64) "（64 位进程）" else "（32 位进程）"}"
    }

    /** 已落盘的 spider 包：名字、大小、MD5 前 8 位，排查「包到底下没下、下的是不是被反爬换成图片」。 */
    fun jarReport(): String {
        val dir = runCatching { File(app.filesDir, "spiders") }.getOrNull() ?: return "（无法访问私有目录）"
        val files = dir.listFiles()?.filter { it.isFile } ?: return "（没有任何包）"
        if (files.isEmpty()) return "（没有任何包）"
        return files.joinToString("；") { f ->
            "${f.name} ${f.length() / 1024}KB md5=${runCatching { f.md5().take(8) }.getOrDefault("?")}"
        }
    }

    /**
     * 把诊断落成文件，用户可以直接把这个文件发出来。
     * 路径：`/sdcard/Android/data/<包名>/files/spider-diag.txt`（卸载 App 时一并清掉，不污染相册）。
     */
    fun writeDiag(context: Context): String {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        val file = File(base, "spider-diag.txt")
        val text = buildString {
            appendLine("CineWall spider 诊断")
            appendLine("时间：${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())}")
            appendLine("设备：${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} / Android ${android.os.Build.VERSION.RELEASE}")
            appendLine(abiReport())
            appendLine("包：$jarSummary")
            appendLine("已落盘：${jarReport()}")
            appendLine("--- 站点结局 ---")
            synchronized(status) { status.forEach { (k, v) -> appendLine("$k  $v") } }
            appendLine("--- 事件流水 ---")
            synchronized(events) { events.forEach { appendLine(it) } }
        }
        runCatching { file.writeText(text) }
        return file.absolutePath
    }

    private fun event(line: String) = synchronized(events) {
        // 99 个站点 × 多步，留最近 400 条足够定位，不至于把内存耗光
        if (events.size > 400) events.clear()
        events += line
    }

    private fun record(key: String, message: String) = synchronized(status) { status[key] = message }

    /**
     * 把一次采集请求交给 spider。返回的 JSON 与 type 1 CMS 同构，调用方直接复用那套解析。
     */
    suspend fun page(site: TvSite, params: Map<String, String>): String = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        try {
            val jar = ensureJar(site)
            jars[site.key] = jar
            val spider = instance(site, jar)
            val text = dispatch(spider, params)
            val cost = System.currentTimeMillis() - started
            record(site.key, "✓ 已运行（${describeOp(params)}，返回 ${text.length} 字节 · ${cost}ms）")
            event("[${site.key}] ${describeOp(params)} ✓ ${text.length}B ${cost}ms")
            text
        } catch (t: Throwable) {
            val reason = unwrap(t)
            val cost = System.currentTimeMillis() - started
            record(site.key, "✗ $reason")
            // 完整链写进流水：设置页那行被 maxLines 裁掉的部分，在这里能看全
            event("[${site.key}] ${describeOp(params)} ✗ ${cost}ms｜${chain(t)}")
            throw IOException("spider 执行失败：$reason")
        }
    }

    // ------------------------------------------------------------ jar / loader

    /**
     * 向 spider 要某一集的播放内容 —— TVBox 播放前的必经一步。
     *
     * 为什么必须有它：花卷/多多这类 spider 的 `vod_play_url` 里存的**不是地址**，而是一串
     * base64 指令（解码后长这样：`{"a":"quark","b":"{...fid/key...}","c":"original"}`）。
     * 影视仓能播，是因为它在点播时调用 `playerContent(flag, id, null)`，由 spider 现场把指令
     * 换成真实直链（或返回 `parse=1` + 待解析地址）。少了这一步，再好的解析接口也没用。
     *
     * 返回 spider 的原始 JSON：`{"parse":0,"url":"...","header":"{...}"}`
     */
    suspend fun playerContent(site: TvSite, flag: String, id: String): String =
        withContext(Dispatchers.IO) {
            val started = System.currentTimeMillis()
            try {
                val jar = ensureJar(site)
                jars[site.key] = jar
                val spider = instance(site, jar)
                val text = spider.playerContent(flag, id, null)
                Log.i(TAG, "playerContent flag=$flag -> ${text?.take(200)}")
                event("[${site.key}] playerContent($flag) ✓ ${text.length}B ${System.currentTimeMillis() - started}ms")
                text
            } catch (t: Throwable) {
                Log.i(TAG, "playerContent flag=$flag FAIL ${chain(t)}")
                event("[${site.key}] playerContent($flag) ✗ ${chain(t)}")
                throw IOException("spider 取播放地址失败：${unwrap(t)}")
            }
        }

    /**
     * 下载并校验 spider 包。同 MD5 的包只下一次；MD5 不符直接拒绝加载
     * （包被替换就等于把任意代码装进电视，这一步不能省）。
     */
    private suspend fun ensureJar(site: TvSite): File {
        val raw = site.jarUrl.trim().trimEnd('/')
        if (raw.isEmpty()) throw IOException("配置里没有 spider 包地址")
        val url = raw.substringBefore(';')
        val dir = File(app.filesDir, "spiders").apply { mkdirs() }
        val name = (site.jarMd5.ifBlank { sha1(url) }) + ".jar"
        val file = File(dir, name)
        if (file.isFile && file.length() > 0L &&
            (site.jarMd5.isBlank() || site.jarMd5.equals(file.md5(), ignoreCase = true))
        ) {
            // 老缓存可能是可写的（升级前下的包），Android 14 会拒绝加载，顺手收紧权限。
            if (file.canWrite()) runCatching { file.setReadOnly() }
            if (jarSummary.isBlank() || !jarSummary.contains(url)) {
                jarSummary = "${url.substringAfterLast('/')} 命中缓存 ${file.length() / 1024}KB"
            }
            event("[${site.key}] 包命中缓存 ${file.name} ${file.length()}B")
            return file
        }

        val bytes = http.rawBytes(url, mapOf("User-Agent" to UA))
        // 反爬会把包换成一张图：这种情况下 body 是 JPEG，长度也够大，光看大小判断不出来。
        val looksImage = bytes.size > 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()
        event("[${site.key}] 下载 ${url} → ${bytes.size}B${if (looksImage) "（内容像 JPEG 图片，站点在反爬）" else ""}")
        if (looksImage) throw IOException("spider 包地址返回的是图片，不是 jar（站点反爬）")
        if (bytes.size < 8192) {
            jarSummary = "${url.substringAfterLast('/')} 只 ${bytes.size} 字节，不像有效 jar"
            throw IOException("spider 包只有 ${bytes.size} 字节，不像有效 jar")
        }
        val actual = bytes.md5()
        if (site.jarMd5.isNotBlank() && !site.jarMd5.equals(actual, ignoreCase = true)) {
            jarSummary = "${url.substringAfterLast('/')} MD5 不符：期望 ${site.jarMd5.take(8)}… 实际 ${actual.take(8)}…"
            event("[${site.key}] MD5 不符 期望 ${site.jarMd5} 实际 $actual")
            throw IOException("spider 包 MD5 不符：期望 ${site.jarMd5}，实际 $actual")
        }
        jarSummary = "${url.substringAfterLast('/')} 下载 ${bytes.size / 1024}KB MD5 ${actual.take(8)}…✓"
        // Android 14（targetSdk 34）起 DexClassLoader 拒绝加载「可写目录里的 dex」，
        // 会抛 SecurityException: Writable dex file ... is not allowed。
        // 包落盘后立刻设成只读就通得过这条校验；换包时先把只读位摘掉再覆盖。
        runCatching { file.setWritable(true) }
        file.delete()
        file.writeBytes(bytes)
        file.setReadOnly()
        return file
    }

    /**
     * 同一个包只建一个 loader、只跑一次 `Init.init`。
     * 必须同步：spider 站是并发探测的，`getOrPut` 不是原子操作，
     * 两个线程同时进来会各建一个 DexClassLoader 并各跑一次 Init —— 加固包在这种重复初始化下会直接把类搞坏。
     */
    private fun loaderFor(jar: File): DexClassLoader = synchronized(loaders) {
        loaders[jar.absolutePath] ?: buildLoader(jar).also { loaders[jar.absolutePath] = it }
    }

    private fun buildLoader(jar: File): DexClassLoader {
        val cache = File(app.codeCacheDir, "spiders").apply { mkdirs() }
        val loader = DexClassLoader(
            jar.absolutePath,
            cache.absolutePath,
            jar.parentFile?.absolutePath,
            SpiderRuntime::class.java.classLoader
        )
        // 部分合法包没有全局初始化入口；有就必须调用，加固包的 .so 是在这里落的盘。
        runCatching {
            val init = loader.loadClass("com.github.catvod.spider.Init")
            init.getMethod("init", Context::class.java).invoke(null, app)
        }.onFailure {
            val why = unwrap(it)
            Log.w(TAG, "Init.init 跳过：$why ｜ 链：${chain(it)}")
            event("[init] Init.init 失败：${chain(it)}")
            // 加固包在这里失败几乎等价于「这个包跑不动」：.so 架构不对 / 解包被拦
            if (why.contains("UnsatisfiedLinkError") || why.contains("ExceptionInInitializerError")) {
                initFailure = why
            }
        }
        return loader
    }

    private fun instance(site: TvSite, jar: File): Spider {
        // 一个站点一个实例，反复建实例会让加固包里的 init 多跑几遍（每次都要重新解出 native 代码）
        instances[site.key]?.let { return it }
        val created = create(site, jar)
        instances[site.key] = created
        return created
    }

    private fun create(site: TvSite, jar: File): Spider {
        val loader = loaderFor(jar)
        val className = resolveClassName(site.spiderApi)
        val clz = try {
            loader.loadClass(className)
        } catch (e: ClassNotFoundException) {
            // 加固包的真实原因藏在 Init.init 里：native 层没起来，真类就永远解不出来
            val why = initFailure?.let { "；包初始化也失败了：$it" }.orEmpty()
            throw IOException("包里没有 $className（配置的 api 与包内类名不一致$why）")
        }
        val spider = clz.getDeclaredConstructor().newInstance() as? Spider
            ?: throw IOException("$className 不是 com.github.catvod.crawler.Spider 的子类")

        // TVboxOSC 的 getSpider 里同样先绑定 key 再 init：spider 用 siteKey 拼代理地址。
        runCatching { clz.getMethod("prepare", String::class.java).invoke(spider, site.key) }

        val ext = site.ext
        val withExt = runCatching {
            clz.getMethod("init", Context::class.java, String::class.java).invoke(spider, app, ext)
        }
        if (withExt.isFailure) {
            // 第一次 init 的失败原因不能丢：第二次找不到方法只是「基类没有这个重载」，
            // 真相（加固包 native 没起来 / ext 解析炸了）全在第一次的 chain 里。
            val first = chain(withExt.exceptionOrNull()!!)
            event("[${site.key}] init(Context,String) 失败：$first")
            Log.w(TAG, "${site.key} init(Context,String) 失败：$first")
            runCatching { clz.getMethod("init", Context::class.java).invoke(spider, app) }
                .onFailure { throw IOException("spider 初始化失败：$first") }
        }
        return spider
    }

    private fun resolveClassName(api: String): String {
        val trimmed = api.trim()
        if (trimmed.isEmpty()) throw IOException("配置里没有 spider 类名")
        if (trimmed.contains('.')) return trimmed
        return "com.github.catvod.spider." + trimmed.removePrefix("csp_")
    }

    // ---------------------------------------------------------------- dispatch

    private fun dispatch(spider: Spider, params: Map<String, String>): String {
        val pg = params["pg"] ?: "1"
        return when {
            params.containsKey("ids") ->
                spider.detailContent(listOf(params.getValue("ids")))
            params.containsKey("wd") ->
                spider.searchContent(params.getValue("wd"), false, pg)
            params.containsKey("t") -> {
                // filters 选中项以 `f` 传进来（JSON），转成 CatVod 约定的 extend map。
                val extend = HashMap<String, String>()
                params["f"]?.takeIf { it.isNotBlank() }?.let { raw ->
                    runCatching {
                        val o = org.json.JSONObject(raw)
                        o.keys().forEach { k -> extend[k] = o.optString(k) }
                    }
                }
                spider.categoryContent(params.getValue("t"), pg, true, extend)
            }
            else -> spider.homeContent(true)
        }
    }

    private fun describeOp(params: Map<String, String>): String = when {
        params.containsKey("ids") -> "详情"
        params.containsKey("wd") -> "搜索 ${params["wd"]}"
        params.containsKey("t") -> "分类 ${params["t"]} 第 ${params["pg"] ?: "1"} 页"
        else -> "首页"
    }

    /** 反射/SPI 的层层包装会掩盖真实原因，这里把 cause 链压成一句话。 */
    private fun unwrap(t: Throwable): String {
        var current: Throwable = t
        val seen = mutableSetOf<Throwable>()
        while (current.cause != null && seen.add(current)) current = current.cause!!
        val message = current.message?.take(180)
        return if (message.isNullOrBlank()) current.javaClass.simpleName
        else "${current.javaClass.simpleName}: $message"
    }

    /** 完整 cause 链：反射包装下的真实原因（比如 UnsatisfiedLinkError）只看顶层是看不到的。 */
    private fun chain(t: Throwable): String {
        val parts = mutableListOf<String>()
        var current: Throwable? = t
        val seen = mutableSetOf<Throwable>()
        while (current != null && seen.add(current)) {
            val message = current.message?.take(120).orEmpty()
            parts += "${current.javaClass.simpleName}($message)"
            current = current.cause
        }
        return parts.joinToString(" <- ")
    }

    // ------------------------------------------------------------ 首页推荐

    /**
     * 只取「首页推荐视频」那一段（CatVod `homeVideoContent()`，返回 `{"list":[…]}`）。
     *
     * 为什么不直接用 `homeContent()`：后者返回的是**整站的分类表 + 首页列表**，一个站点动辄几十上百 KB，
     * 影视墙只要一行十几张海报，拿全集是浪费带宽也浪费等待时间。饭太硬的 99 个站点若都走全集，
     * 实测单站要 30s 以上（互相抢网络/CPU），墙直接超时成 0 行。
     */
    suspend fun homeVideo(site: TvSite): String = withContext(Dispatchers.IO) {
        val jar = ensureJar(site)
        jars[site.key] = jar
        val spider = instance(site, jar)
        val text = spider.homeVideoContent()
        if (text.isBlank()) throw IOException("首页推荐为空")
        text
    }

    // ------------------------------------------------------------ ext 兜底

    /**
     * 从 spider 站点的 `ext` 里挖出真实采集地址。
     *
     * 为什么值得挖：饭太硬这类接口有大量 `ext` 直接写着 `http://xxx/api.php/provide/vod/`
     * 的"套壳站"——它们真正的数据源是标准苹果 CMS，spider 只是薄薄一层皮。
     * 加固包的 native 层跑不起来时（模拟器 x86、部分机型 ABI 不匹配），这条路仍然能出片。
     *
     * ext 三种常见形态：纯 URL、`URL;md5;xxx`、JSON `{"api":"…"}`，统一按"第一个像采集接口的 http 串"处理。
     */
    fun extApi(ext: String): String? {
        if (ext.isBlank()) return null
        val candidates = Regex("""https?://[^\s"'<}\\]+""").findAll(ext)
        for (match in candidates) {
            val url = match.value.substringBefore(';').trimEnd(',', '}', ')', ']').trim()
            // 只认"看起来像采集接口"的：避免把播放直链、图片地址、站点主页误当 API
            val looksApi = listOf("api.php", "/api/", "provide/vod", "vod", "json.php", "cms")
                .any { url.contains(it, ignoreCase = true) }
            if (looksApi) return url
        }
        return null
    }

    /** 兜底成功时改写站点结局，设置页那一列一眼能看出"这个站是靠 ext 直连救回来的"。 */
    fun markFallback(key: String, api: String, count: Int) {
        record(key, "↩ spider 不可用，ext 直连可用（${count} 条 · ${api.take(60)}）")
        event("[$key] ext 直连兜底成功 $api → ${count} 条")
    }

    // ------------------------------------------------------------------ hash

    private fun ByteArray.md5(): String =
        MessageDigest.getInstance("MD5").digest(this).joinToString("") { "%02x".format(it) }

    private fun File.md5(): String {
        val digest = MessageDigest.getInstance("MD5")
        inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha1(text: String): String =
        MessageDigest.getInstance("SHA-1").digest(text.toByteArray())
            .joinToString("") { "%02x".format(it) }
}

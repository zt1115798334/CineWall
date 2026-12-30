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

    /** 站点 key → 一行结局，供设置页如实展示（成功几条 / 失败在哪一步）。 */
    private val status = LinkedHashMap<String, String>()

    private val http = CmsClient()

    fun attach(context: Context) {
        if (!this::app.isInitialized) app = context.applicationContext as Application
    }

    fun ready(): Boolean = this::app.isInitialized

    fun snapshot(): Map<String, String> = synchronized(status) { status.toMap() }

    private fun record(key: String, message: String) = synchronized(status) { status[key] = message }

    /**
     * 把一次采集请求交给 spider。返回的 JSON 与 type 1 CMS 同构，调用方直接复用那套解析。
     */
    suspend fun page(site: TvSite, params: Map<String, String>): String = withContext(Dispatchers.IO) {
        try {
            val jar = ensureJar(site)
            jars[site.key] = jar
            val spider = instance(site, jar)
            val text = dispatch(spider, params)
            record(site.key, "✓ 已运行（${describeOp(params)}，返回 ${text.length} 字节）")
            text
        } catch (t: Throwable) {
            val reason = unwrap(t)
            record(site.key, "✗ $reason")
            throw IOException("spider 执行失败：$reason")
        }
    }

    // ------------------------------------------------------------ jar / loader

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
            return file
        }

        val bytes = http.rawBytes(url, mapOf("User-Agent" to UA))
        if (bytes.size < 8192) throw IOException("spider 包只有 ${bytes.size} 字节，不像有效 jar")
        val actual = bytes.md5()
        if (site.jarMd5.isNotBlank() && !site.jarMd5.equals(actual, ignoreCase = true)) {
            throw IOException("spider 包 MD5 不符：期望 ${site.jarMd5}，实际 $actual")
        }
        // Android 14（targetSdk 34）起 DexClassLoader 拒绝加载「可写目录里的 dex」，
        // 会抛 SecurityException: Writable dex file ... is not allowed。
        // 包落盘后立刻设成只读就通得过这条校验；换包时先把只读位摘掉再覆盖。
        runCatching { file.setWritable(true) }
        file.delete()
        file.writeBytes(bytes)
        file.setReadOnly()
        return file
    }

    private fun loaderFor(jar: File): DexClassLoader =
        loaders.getOrPut(jar.absolutePath) {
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
            }.onFailure { Log.w(TAG, "Init.init 跳过：${unwrap(it)} ｜ 链：${chain(it)}") }
            loader
        }

    private fun instance(site: TvSite, jar: File): Spider {
        val loader = loaderFor(jar)
        val className = resolveClassName(site.spiderApi)
        val clz = try {
            loader.loadClass(className)
        } catch (e: ClassNotFoundException) {
            throw IOException("包里没有 $className（配置的 api 与包内类名不一致）")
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
            runCatching { clz.getMethod("init", Context::class.java).invoke(spider, app) }
                .onFailure { throw IOException("spider 初始化失败：${unwrap(it)}") }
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
            params.containsKey("t") ->
                spider.categoryContent(params.getValue("t"), pg, true, HashMap())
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

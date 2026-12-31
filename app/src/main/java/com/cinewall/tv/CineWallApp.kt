package com.cinewall.tv

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.cinewall.tv.data.PosterUrl
import com.cinewall.tv.data.SpiderRuntime
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.util.concurrent.TimeUnit

/**
 * 全局入口：spider 运行桥需要 Application，海报请求需要一套「会带 Referer 的 OkHttp」。
 *
 * 为什么海报要自己搞客户端：饭太硬这类 spider 返回的 pic 大量是豆瓣/自建图床的直链，
 * 防盗链靠 Referer；Coil 默认请求只带自己的 UA、不带 Referer，结果就是墙上一排灰格子 ——
 * 数据其实是好的，只是图被 403。
 */
class CineWallApp : Application(), ImageLoaderFactory {

    override fun onCreate() {
        super.onCreate()
        CrashGuard.install(this)
        SpiderRuntime.attach(this)
    }

    override fun newImageLoader(): ImageLoader {
        val client = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .addInterceptor(PosterHeaderInterceptor)
            .build()

        return ImageLoader.Builder(this)
            .okHttpClient(client)
            // 海报是墙的门面：给 200MB 磁盘缓存，第二次进墙不用再走网络（电视盒子最怕每次重拉）
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("posters"))
                    .maxSizeBytes(200L * 1024 * 1024)
                    .build()
            }
            .memoryCache {
                MemoryCache.Builder(this).maxSizePercent(0.12).build()
            }
            .crossfade(180)
            .build()
    }
}

/**
 * 把 `xxx.jpg@Referer=...@User-Agent=...` 拆成「干净 URL + 真请求头」。
 * Coil 把 model 原样当 URL，所以只能在最后一跳（OkHttp）里动手。
 */
private object PosterHeaderInterceptor : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val raw = request.url.toString()
        if (!raw.contains("@")) return chain.proceed(request)

        val parts = PosterUrl.split(raw)
        if (parts.headers.isEmpty()) return chain.proceed(request)
        val clean = parts.url.toHttpUrlOrNull() ?: return chain.proceed(request)

        val builder = request.newBuilder().url(clean)
        // 先铺默认值，再让 URL 里显式写的覆盖
        if (parts.headers.keys.none { it.equals("referer", true) }) {
            builder.header("Referer", PosterUrl.DEFAULT_REFERER)
        }
        parts.headers.forEach { (k, v) -> builder.header(k, v) }
        return chain.proceed(builder.build())
    }
}

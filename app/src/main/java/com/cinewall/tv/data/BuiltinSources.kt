package com.cinewall.tv.data

/**
 * 内置的直连站点：不依赖任何服务器、也不依赖加固 spider 的 native 解密。
 *
 * 为什么要有这个：像饭太硬那种仓，99 个站点全是 type 3 加固 spider，
 * 一旦设备的 CPU 架构和包里的 `wexguard_v*.so` 不匹配（x86 平板/盒子几乎必然），
 * 影视墙就是 0 行 —— 用户看到的就是「没有影视资源」。
 * 这里放几家用标准苹果 CMS 协议的站点，走 type 1 HTTP 直连，任何架构都能出片。
 *
 * 设置页里填 `builtin://four`（或直接把这段 JSON 粘进「资源接口」）即可。
 */
object BuiltinSources {

    const val KEY_FOUR = "builtin://four"

    /** 解析内置标记，返回对应的配置 JSON；不是内置标记则返回 null。 */
    fun jsonOf(key: String): String? = when (key.trim()) {
        KEY_FOUR -> FOUR
        else -> null
    }

    private const val FOUR = """
{
  "sites": [
    {"key":"ffzy","name":"非凡资源","type":1,"api":"http://api.ffzyapi.com/api.php/provide/vod/","searchable":1,"quickSearch":1},
    {"key":"wujin","name":"无尽资源","type":1,"api":"https://api.wujinapi.me/api.php/provide/vod/","searchable":1,"quickSearch":1},
    {"key":"dytt","name":"电影天堂","type":1,"api":"https://caiji.dyttzyapi.com/api.php/provide/vod/","searchable":1,"quickSearch":1},
    {"key":"uku","name":"UKU 资源","type":1,"api":"https://api.ukuapi.com/api.php/provide/vod/","searchable":1,"quickSearch":1}
  ]
}
"""
}

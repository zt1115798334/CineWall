package com.cinewall.tv.data

/**
 * 内置源：不依赖任何服务器、也不依赖加固 spider 的 native 解密。
 *
 * 为什么要有这个：像饭太硬那种仓，99 个站点全是 type 3 加固 spider，
 * 一旦设备的 CPU 架构和包里的 `wexguard_v*.so` 不匹配（x86 平板/盒子几乎必然），
 * 影视墙就是 0 行 —— 用户看到的就是「没有影视资源」。
 * 这里的内置源全部是标准苹果 CMS 采集站（type 1 JSON / type 0 XML），HTTP 直连，任何架构都能出片。
 *
 * 地址都是 2027-01 在本机实测过的：`ac=list` 有 total、`ac=detail&ids=` 能解出真播放地址。
 */
object BuiltinSources {

    const val KEY_FOUR = "builtin://four"

    /**
     * 多仓合集：`sites` 里是实测存活的直连 CMS（保底，任何设备都能出片），
     * `urls` 里是公开多仓（会再展开成各自的一批单仓）。一条地址就能同时挂两类源。
     */
    const val KEY_MULTI = "builtin://multi"

    /** 解析内置标记，返回对应的配置 JSON；不是内置标记则返回 null。 */
    fun jsonOf(key: String): String? = when (key.trim()) {
        KEY_FOUR -> FOUR
        KEY_MULTI -> MULTI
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

    private const val MULTI = """
{
  "sites": [
    {"key":"ffzy","name":"非凡资源","type":1,"api":"http://api.ffzyapi.com/api.php/provide/vod/","searchable":1,"quickSearch":1},
    {"key":"wujin","name":"无尽资源","type":1,"api":"https://api.wujinapi.me/api.php/provide/vod/","searchable":1,"quickSearch":1},
    {"key":"dytt","name":"电影天堂","type":1,"api":"https://caiji.dyttzyapi.com/api.php/provide/vod/","searchable":1,"quickSearch":1},
    {"key":"uku","name":"UKU 资源","type":1,"api":"https://api.ukuapi.com/api.php/provide/vod/","searchable":1,"quickSearch":1},
    {"key":"lzi","name":"量子资源","type":1,"api":"https://cj.lziapi.com/api.php/provide/vod/","searchable":1,"quickSearch":1},
    {"key":"maotai","name":"茅台资源","type":1,"api":"https://caiji.maotaizy.cc/api.php/provide/vod/","searchable":1,"quickSearch":1},
    {"key":"xinlang","name":"新浪资源","type":1,"api":"https://api.xinlangapi.com/xinlangapi.php/provide/vod/","searchable":1,"quickSearch":1},
    {"key":"yzzy","name":"优质资源","type":1,"api":"https://api.yzzy-api.com/inc/apijson.php/provide/vod/","searchable":1,"quickSearch":1},
    {"key":"zy1080","name":"1080 资源（XML）","type":0,"api":"https://api.1080zyku.com/inc/api.php/provide/vod/","searchable":1,"quickSearch":1}
  ],
  "urls": [
    {"name":"多仓·鹏九系","url":"https://mcp2016.github.io/TVBox/pj.json"},
    {"name":"多仓·szyyds","url":"https://szyyds.cn/tv/x.json"},
    {"name":"多仓·ztha","url":"https://ztha.top/TVBox/thdjk.json"}
  ]
}
"""
}

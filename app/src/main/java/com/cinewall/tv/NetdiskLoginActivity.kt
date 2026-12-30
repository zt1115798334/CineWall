package com.cinewall.tv

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.cinewall.tv.data.Store

/**
 * 内置网盘登录页：打开夸克网页版，用户自己登录，登录完成后从 CookieManager
 * 里把 `__puus / __uid / __pus / __kp` 抓出来存进 Store。
 *
 * 为什么要做这一步：夸克分享的「转存 → 取下载直链」全部要求登录态 Cookie
 * （未登录时接口直接回 `31001 require login`）。让用户自己去浏览器按 F12 复制
 * Cookie 太容易出错，所以直接把登录页放进 App。
 */
class NetdiskLoginActivity : ComponentActivity() {

    private lateinit var web: WebView
    private val handler = Handler(Looper.getMainLooper())
    private var ticks = 0

    private val poll = object : Runnable {
        override fun run() {
            val all = runCatching {
                CookieManager.getInstance().getCookie("https://pan.quark.cn")
            }.getOrNull().orEmpty()
            if (all.contains("__puus=")) {
                // 只保留登录必需的几个，避免把一堆统计 Cookie 也写进去
                val keep = all.split(";")
                    .map { it.trim() }
                    .filter {
                        it.startsWith("__puus=") || it.startsWith("__pus=") ||
                            it.startsWith("__uid=") || it.startsWith("__kp=") ||
                            it.startsWith("__kps=") || it.startsWith("__ktd=")
                    }
                    .joinToString("; ")
                Store.saveQuarkCookie(this@NetdiskLoginActivity, keep.ifBlank { all })
                Toast.makeText(this@NetdiskLoginActivity, "夸克 Cookie 已保存，可以回去点播了", Toast.LENGTH_LONG).show()
                finish()
                return
            }
            ticks++
            if (ticks < 900) handler.postDelayed(this, 1500)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(WebView(this).also { web = it }, true)

        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        web.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.userAgentString =
            "Mozilla/5.0 (Linux; Android 13; SM-X700) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/120.0.0.0 Safari/537.36"
        web.webViewClient = WebViewClient()
        root.addView(web)

        val tip = TextView(this)
        tip.text = "登录夸克后会自动保存 Cookie，然后返回上一页即可"
        tip.setTextColor(Color.WHITE)
        tip.textSize = 13f
        tip.setBackgroundColor(0xCC000000.toInt())
        tip.setPadding(28, 18, 28, 18)
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.leftMargin = 24
        lp.topMargin = 24
        tip.layoutParams = lp
        root.addView(tip)

        setContentView(root)
        web.loadUrl("https://pan.quark.cn/")
        handler.postDelayed(poll, 2000)
    }

    override fun onDestroy() {
        handler.removeCallbacks(poll)
        runCatching { CookieManager.getInstance().flush() }
        runCatching {
            (web.parent as? ViewGroup)?.removeView(web)
            web.destroy()
        }
        super.onDestroy()
    }
}

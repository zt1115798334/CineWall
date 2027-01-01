package com.cinewall.tv.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.rememberCoroutineScope
import com.cinewall.tv.data.BuiltinSources
import com.cinewall.tv.data.Decode
import com.cinewall.tv.data.DriveClient
import com.cinewall.tv.data.Store
import com.cinewall.tv.data.TvSite
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import com.cinewall.tv.AppState
import com.cinewall.tv.data.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.cinewall.tv.Screen

/**
 * 从用户挑的文件里认出「资源接口 / 增强服务」两个地址。
 * 认三种东西：一行 URL 的纯文本、含 URL 键的 JSON、以及 App 自己导出的备份 JSON。
 * 认不出就返回 null，由界面给出可读提示，不要静默什么都不发生。
 */
private fun parseConfigFile(text: String): Pair<String, String>? {
    val t = text.trim()
    if (t.isEmpty()) return null
    if (t.startsWith("{")) {
        val obj = runCatching { org.json.JSONObject(t) }.getOrNull()
        if (obj != null) {
            val config = listOf("configUrl", "config", "url", "api").firstNotNullOfOrNull { key ->
                obj.optString(key).takeIf { it.startsWith("http", true) }
            }
            val server = listOf("serverUrl", "server").firstNotNullOfOrNull { key ->
                obj.optString(key).takeIf { it.startsWith("http", true) }
            }
            if (config != null || server != null) return (config ?: "") to (server ?: "")
        }
    }
    val line = t.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("http", true) } ?: return null
    return line to ""
}

/** 设置页「🏠 默认源」退回的地址：饭太硬的 TVBox 单仓接口。 */
private const val DEFAULT_CONFIG = "http://www.xn--sss604efuw.cc/tv"

/** 饭太硬单仓地址（punycode 写法，避免中文域名在部分 ROM 上被转码出错）。 */
private const val FANTAI_HARD = "http://www.xn--sss604efuw.cc/tv"

@Composable
fun ConfigScreen(state: AppState) {
    BackHandler { state.navigate(Screen.Wall) }

    var configUrl by remember { mutableStateOf(state.configUrl) }
    var serverUrl by remember { mutableStateOf(state.serverUrl) }
    var quarkCookie by remember { mutableStateOf(state.quarkCookie) }
    var baiduBduss by remember { mutableStateOf(state.baiduBduss) }
    var alistUrl by remember { mutableStateOf(state.alistUrl) }

    val localCtx = LocalContext.current
    var decodeMode by remember { mutableStateOf(Store.decodeMode(localCtx)) }
    var subtitleUrl by remember { mutableStateOf(Store.subtitleUrl(localCtx)) }
    var liveUrl by remember { mutableStateOf(Store.liveUrl(localCtx)) }
    var epgUrl by remember { mutableStateOf(Store.epgUrl(localCtx)) }
    var alistToken by remember { mutableStateOf(Store.alistToken(localCtx)) }
    var webdavUrl by remember { mutableStateOf(Store.webdavUrl(localCtx)) }
    var webdavUser by remember { mutableStateOf(Store.webdavUser(localCtx)) }
    var webdavPass by remember { mutableStateOf(Store.webdavPass(localCtx)) }
    var alistUser by remember { mutableStateOf("admin") }
    var alistPass by remember { mutableStateOf("") }
    var alistNote by remember { mutableStateOf("") }
    var alistLoginReq by remember { mutableStateOf(0) }
    var wallpaper by remember { mutableStateOf(state.wallpaperUrl) }
    // 手动补一条解析站用：配置里那批公共解析常整批失效，发版等不起，这里能自己贴一条进去
    var newParseName by remember { mutableStateOf("") }
    var newParseUrl by remember { mutableStateOf("") }
    var newParseNote by remember { mutableStateOf("") }
    var userAgent by remember { mutableStateOf(state.playerUserAgent) }
    var showHistory by remember { mutableStateOf(false) }
    // 诊断/探测日志默认收起：这段动辄几十行，铺在上面会把「数据/显示/关于与更新」顶到屏幕外
    var showDiag by remember { mutableStateOf(false) }
    var importNote by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    // 电视/盒子上敲长地址基本不可行，FongMi 的地址弹窗里有「选择」按钮就是为这个：
    // 从 U 盘/文件管理器挑一个 txt 或 json，直接把地址读进来。
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    localCtx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                }.getOrNull().orEmpty()
            }
            val parsed = parseConfigFile(text)
            if (parsed == null) {
                importNote = "没从文件里认出地址：支持「一行 URL」的 txt，或含 configUrl/serverUrl 的 JSON"
            } else {
                configUrl = parsed.first
                serverUrl = parsed.second
                state.saveConfig(configUrl, serverUrl)
                importNote = "已从文件导入：${parsed.first}"
            }
        }
    }
    var skipIntro by remember { mutableStateOf(Store.skipIntroSec(localCtx).toString()) }
    var skipOutro by remember { mutableStateOf(Store.skipOutroSec(localCtx).toString()) }

    Column(
        Modifier
            .fillMaxSize()
            .background(Bg)
            // 手机横屏只有 360dp 高，这一页内容又多，必须能滚，否则调试面板会被裁掉
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Ui.pagePad, vertical = Ui.pagePadY)
    ) {
        Text("设置", color = Gold, fontSize = Ui.headerSp, fontWeight = FontWeight.Bold)
        // 版本与更新放在第一屏最上面：这一页很长，之前它被压在最底下（几十屏之后），
        // 真机上按「设置→关于与更新」根本找不到。
        UpdatePanel(state)
        Spacer(Modifier.height(10.dp))
        Text(
            "两处都可留空：只填资源接口 = 直连源站；只填增强服务 = 走 MediaFusion 的墙。\n" +
                "资源接口支持 TVBox type 0（XML CMS）/ type 1（JSON CMS）/ type 3（Java Spider）；多仓会自动展开；" +
                "spider 站点会下载包、校验 MD5、在 App 内运行并参与影视墙。",
            color = TextDim,
            fontSize = 13.sp
        )
        Spacer(Modifier.height(20.dp))

        Text("资源接口（TVBox）", color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))

        TextField(
            value = configUrl,
            onValueChange = { configUrl = it },
            singleLine = true,
            label = { Text("饭太硬单仓/多仓 JSON，或自建 /api/v1/tvbox/config") },
            modifier = Modifier.widthIn(max = 900.dp).fillMaxWidth(),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = CardBg,
                unfocusedContainerColor = CardBg,
                focusedTextColor = TextMain,
                unfocusedTextColor = TextMain,
                cursorColor = Gold,
                focusedLabelColor = Gold,
                unfocusedLabelColor = TextDim
            )
        )

        Spacer(Modifier.height(14.dp))

        Text("增强服务（可选）", color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))

        TextField(
            value = serverUrl,
            onValueChange = { serverUrl = it },
            singleLine = true,
            label = { Text("例如 http://192.168.1.11:18091") },
            modifier = Modifier.widthIn(max = 900.dp).fillMaxWidth(),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = CardBg,
                unfocusedContainerColor = CardBg,
                focusedTextColor = TextMain,
                unfocusedTextColor = TextMain,
                cursorColor = Gold,
                focusedLabelColor = Gold,
                unfocusedLabelColor = TextDim
            )
        )

        Spacer(Modifier.height(20.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = { state.saveConfig(configUrl, serverUrl) },
                colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Color(0xFF17130E))
            ) {
                Text("保存并加载", fontSize = 14.sp)
            }
            TextButton(onClick = { configUrl = "http://192.168.1.11:18091/api/v1/tvbox/config" }) {
                Text("填入 MediaFusion 示例", color = TextDim, fontSize = 13.sp)
            }
            TextButton(onClick = { picker.launch(arrayOf("*/*")) }) {
                Text("从文件导入", color = TextDim, fontSize = 13.sp)
            }
            TextButton(onClick = {
                // 饭太硬：一条地址挂 99 个 spider 源，是最接近影视仓那种「配好就有一墙片」的用法。
                // 直连 CMS 在国内家庭宽带常被 DNS 污染（见 CmsClient.CachedDns 的注释），
                // 这条路反而更稳：解析都在站点自己的服务器上做。
                configUrl = FANTAI_HARD
                state.saveConfig(FANTAI_HARD, serverUrl)
            }) {
                Text("饭太硬（一条地址 99 个源）", color = Gold, fontSize = 13.sp)
            }
            TextButton(onClick = {
                configUrl = BuiltinSources.KEY_FOUR
                state.saveConfig(BuiltinSources.KEY_FOUR, serverUrl)
            }) {
                Text("一键内置源（4 站直连）", color = TextDim, fontSize = 13.sp)
            }
            TextButton(onClick = {
                configUrl = BuiltinSources.KEY_MULTI
                state.saveConfig(BuiltinSources.KEY_MULTI, serverUrl)
            }) {
                Text("多仓合集（9 站直连 + 3 个公开多仓）", color = TextDim, fontSize = 13.sp)
            }
            TextButton(onClick = { state.navigate(Screen.Wall) }) {
                Text("返回影视墙", color = Gold, fontSize = 14.sp)
            }
        }

        if (importNote.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(importNote, color = Color(0xFF9FB08A), fontSize = 12.sp)
        }

        // FongMi 地址行右侧那两个小按钮：🏠 回默认源、🕘 换回上次用过的地址。
        // 地址填错是这一页最常见的翻车方式，留一条退回的路比提示文案有用。
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = {
                configUrl = DEFAULT_CONFIG
                state.saveConfig(DEFAULT_CONFIG, serverUrl)
            }) { Text("🏠 默认源", color = Gold, fontSize = 13.sp) }
            TextButton(onClick = { showHistory = !showHistory }) {
                Text("🕘 历史地址${if (state.configHistory.isEmpty()) "" else "（${state.configHistory.size}）"}", color = Gold, fontSize = 13.sp)
            }
            Text(
                "默认源 = 饭太硬的 TVBox 接口，换过地址后一键退回。",
                color = TextDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        if (showHistory) {
            if (state.configHistory.isEmpty()) {
                Text("还没有换过地址。", color = TextDim, fontSize = 12.sp)
            } else {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    state.configHistory.forEach { h ->
                        Pill(h.take(46), selected = h == state.configUrl) {
                            configUrl = h
                            state.saveConfig(h, serverUrl)
                        }
                    }
                    TextButton(onClick = { state.clearConfigHistory() }) {
                        Text("清空", color = TextDim, fontSize = 11.sp)
                    }
                }
            }
        }

        // ------------------------------------------------ 常用接口（多套一键切换）
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = { state.saveProfile() },
                colors = ButtonDefaults.buttonColors(containerColor = CardBg, contentColor = Gold)
            ) { Text("存为常用接口", fontSize = 13.sp) }
            Text(
                if (state.profiles.isEmpty()) {
                    "同一个地址存一次，以后墙不出片就能一键换一套，不用重新粘贴。"
                } else {
                    "点名字切换接口；当前在用的高亮。"
                },
                color = TextDim, fontSize = 12.sp
            )
        }
        if (state.profiles.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                state.profiles.forEach { p ->
                    Pill(p.name, selected = p.url == state.configUrl) {
                        configUrl = p.url
                        state.switchProfile(p)
                    }
                    if (p.url == state.configUrl) {
                        TextButton(onClick = { state.removeProfile(p.url) }) {
                            Text("移除", color = TextDim, fontSize = 11.sp)
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(18.dp))
        Text(state.status, color = TextDim, fontSize = 13.sp)

        // 解析接口：影视仓能播「分享页」线路靠的就是这一串接口，数量和名字都要能让用户核对
        Spacer(Modifier.height(14.dp))
        Text(
            "解析接口（parses）：${state.parses.size} 个",
            color = if (state.parses.isEmpty()) Color(0xFFE09A72) else TextMain,
            fontSize = 14.sp, fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(4.dp))
        Text(
            if (state.parses.isEmpty()) {
                "配置里没有 parses。分享页/网盘线路就只能靠网盘直解和页面兜底，遇到播不了是正常的。"
            } else {
                "播放前按顺序试，谁先吐出 m3u8/mp4 就用谁：" +
                    state.parses.take(6).joinToString("、") { "${it.name}(type ${it.type})" } +
                    if (state.parses.size > 6) " …共 ${state.parses.size} 个" else ""
            },
            color = if (state.parses.isEmpty()) Color(0xFFE09A72) else TextDim,
            fontSize = 12.sp
        )

        if (state.parses.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                "逐条自测：点「测」会拿一条真实的腾讯分享页过一遍这条解析站。" +
                    "无结果说明它这会儿挂了，起播会走别的线路或内置兜底，不必挨个换线路试。",
                color = TextDim, fontSize = 11.sp
            )
            state.parses.forEach { parse ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "· ${parse.name}  [type ${parse.type}]  ${parse.url}",
                        color = Color(0xFFC2C2CC),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { state.testParse(parse) }, enabled = !state.parseTesting) {
                        Text("测", color = Gold, fontSize = 12.sp)
                    }
                    // 删：整批失效的那几条留着只会每次起播都白试一遍（健康记录过期后又会试），
                    // 有个「删」用户就能自己把垃圾清干净。
                    TextButton(onClick = {
                        state.removeParse(parse)
                        state.toast("已删掉解析站「${parse.name}」")
                    }) {
                        Text("删", color = TextDim, fontSize = 12.sp)
                    }
                }
            }
            if (state.parseTestNote.isNotBlank()) {
                Text(state.parseTestNote, color = Color(0xFF9FB08A), fontSize = 11.sp)
            }
        }

        // 手加解析站：公共解析整批挂掉时不用等新版，粘一条能用的地址就能救起播。
        // 放在 if(parses.isNotEmpty()) 外面——配置里一条 parses 都没有时更需要这个入口。
        Spacer(Modifier.height(8.dp))
        Text("加一条解析站（可选，粘地址就行）", color = TextDim, fontSize = 12.sp)
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            TextField(
                value = newParseName,
                onValueChange = { newParseName = it },
                singleLine = true,
                label = { Text("名字（留空自动编号）") },
                modifier = Modifier.widthIn(max = 220.dp).fillMaxWidth(),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = CardBg,
                    unfocusedContainerColor = CardBg,
                    focusedTextColor = TextMain,
                    unfocusedTextColor = TextMain,
                    cursorColor = Gold,
                    focusedLabelColor = Gold,
                    unfocusedLabelColor = TextDim
                )
            )
            TextField(
                value = newParseUrl,
                onValueChange = { newParseUrl = it },
                singleLine = true,
                label = { Text("解析地址（type 1 POST，如 http://xx.com/api/?key=…&url=）") },
                modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = CardBg,
                    unfocusedContainerColor = CardBg,
                    focusedTextColor = TextMain,
                    unfocusedTextColor = TextMain,
                    cursorColor = Gold,
                    focusedLabelColor = Gold,
                    unfocusedLabelColor = TextDim
                )
            )
            Button(
                onClick = {
                    val err = state.addParse(newParseName, newParseUrl)
                    newParseNote = err ?: "已加入，起播会跟其他解析站一起轮着试"
                    if (err == null) { newParseName = ""; newParseUrl = "" }
                },
                colors = ButtonDefaults.buttonColors(containerColor = CardBg, contentColor = Gold)
            ) { Text("加入", fontSize = 13.sp) }
        }
        if (newParseNote.isNotBlank()) {
            Text(
                text = newParseNote,
                color = if (newParseNote.startsWith("已加入")) Color(0xFF9FB08A) else Color(0xFFE09A72),
                fontSize = 11.sp
            )
        }

        Spacer(Modifier.height(14.dp))
        Text("网盘凭证（可选）", color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text(
            "阿里云盘分享匿名就能播；夸克要 Cookie 才能取下载直链，百度要 BDUSS。留空即不启用对应网盘。",
            color = TextDim, fontSize = 12.sp
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TextField(
                value = quarkCookie,
                onValueChange = { quarkCookie = it },
                singleLine = true,
                label = { Text("夸克 Cookie（__puus=...; __uid=...）") },
                modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = CardBg,
                    unfocusedContainerColor = CardBg,
                    focusedTextColor = TextMain,
                    unfocusedTextColor = TextMain,
                    cursorColor = Gold,
                    focusedLabelColor = Gold,
                    unfocusedLabelColor = TextDim
                )
            )
            TextField(
                value = baiduBduss,
                onValueChange = { baiduBduss = it },
                singleLine = true,
                label = { Text("百度 BDUSS") },
                modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = CardBg,
                    unfocusedContainerColor = CardBg,
                    focusedTextColor = TextMain,
                    unfocusedTextColor = TextMain,
                    cursorColor = Gold,
                    focusedLabelColor = Gold,
                    unfocusedLabelColor = TextDim
                )
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            TextField(
                value = alistUrl,
                onValueChange = { alistUrl = it },
                singleLine = true,
                label = { Text("AList 地址（网盘浏览共用，如 http://192.168.1.11:5244）") },
                modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = CardBg,
                    unfocusedContainerColor = CardBg,
                    focusedTextColor = TextMain,
                    unfocusedTextColor = TextMain,
                    cursorColor = Gold,
                    focusedLabelColor = Gold,
                    unfocusedLabelColor = TextDim
                )
            )
            Button(
                onClick = { state.saveNetdisk(quarkCookie, baiduBduss, alistUrl) },
                colors = ButtonDefaults.buttonColors(containerColor = CardBg, contentColor = Gold)
            ) { Text("保存网盘凭证", fontSize = 13.sp) }
            // 手工去浏览器复制 __puus 太麻烦，这里给一个内置登录页，登录完成后自动抓 Cookie。
            val ctx = androidx.compose.ui.platform.LocalContext.current
            Button(
                onClick = {
                    runCatching {
                        ctx.startActivity(
                            android.content.Intent(ctx, com.cinewall.tv.NetdiskLoginActivity::class.java)
                        )
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = CardBg, contentColor = Gold)
            ) { Text("登录夸克", fontSize = 13.sp) }
        }



        Spacer(Modifier.height(18.dp))
        Text("显示与外观", color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text(
            "图片尺寸决定一屏摆几张海报：小档一屏更多片、大档离得远也看得清（和 FongMi 的「图片尺寸」同一个意思）。",
            color = TextDim, fontSize = 12.sp
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Pill("小", selected = state.imageSize == 0) { state.applyImageSize(0) }
            Pill("中", selected = state.imageSize == 1) { state.applyImageSize(1) }
            Pill("大", selected = state.imageSize == 2) { state.applyImageSize(2) }
            Spacer(Modifier.width(14.dp))
            Pill(
                if (state.wallFlat) "首页：混排一片" else "首页：按站点分行",
                selected = state.wallFlat
            ) { state.toggleWallFlat() }
            Spacer(Modifier.width(14.dp))
            Pill(
                if (state.incognito) "无痕模式：开" else "无痕模式：关",
                selected = state.incognito
            ) { state.toggleIncognito() }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            TextField(
                value = wallpaper,
                onValueChange = { wallpaper = it },
                singleLine = true,
                label = { Text("壁纸源（可选，图片直链）") },
                modifier = Modifier.weight(1f),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = CardBg,
                    unfocusedContainerColor = CardBg,
                    focusedTextColor = TextMain,
                    unfocusedTextColor = TextMain,
                    cursorColor = Gold,
                    focusedLabelColor = Gold,
                    unfocusedLabelColor = TextDim
                )
            )
            Button(
                onClick = { state.saveWallpaper(wallpaper) },
                colors = ButtonDefaults.buttonColors(containerColor = CardBg, contentColor = Gold)
            ) { Text("保存壁纸", fontSize = 13.sp) }
            Text(
                "混排 = 影视仓那种全站堆在一起；分行 = 每站一行（想按源挑片时用）。",
                color = TextDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(Modifier.height(18.dp))
        Text("播放", color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text(
            "老盒子播 H.265 黑屏时切「强制软解」：只用 Android 自带解码器，不增包体，4K 可能掉帧但不会黑屏。",
            color = TextDim, fontSize = 12.sp
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Pill(Decode.label(Decode.AUTO), selected = decodeMode == Decode.AUTO) {
                decodeMode = Decode.AUTO
                Store.saveDecodeMode(localCtx, Decode.AUTO)
            }
            Pill(Decode.label(Decode.HW), selected = decodeMode == Decode.HW) {
                decodeMode = Decode.HW
                Store.saveDecodeMode(localCtx, Decode.HW)
            }
            Pill(Decode.label(Decode.SW), selected = decodeMode == Decode.SW) {
                decodeMode = Decode.SW
                Store.saveDecodeMode(localCtx, Decode.SW)
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("播放引擎：EXO（内置）", color = Gold, fontSize = 13.sp)
            Spacer(Modifier.width(14.dp))
            Pill("缓冲：1 倍", selected = state.bufferScale == 1) { state.applyBufferScale(1) }
            Pill("2 倍", selected = state.bufferScale == 2) { state.applyBufferScale(2) }
            Pill("3 倍", selected = state.bufferScale == 3) { state.applyBufferScale(3) }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Pill(
                if (state.backgroundPlay) "后台播放：开" else "后台播放：关",
                selected = state.backgroundPlay
            ) { state.toggleBackgroundPlay() }
            Pill(
                if (state.smartAdSkip) "智能去广：开" else "智能去广：关",
                selected = state.smartAdSkip
            ) { state.toggleSmartAdSkip() }
            Pill(
                if (state.dohEnabled) "DoH：开" else "DoH：关",
                selected = state.dohEnabled
            ) { state.toggleDoh() }
            Pill(
                if (state.builtinParse) "内置兜底解析：开" else "内置兜底解析：关",
                selected = state.builtinParse
            ) { state.toggleBuiltinParse() }
            Text(
                "引擎/缓冲/后台播放改完直接对下一次起播生效。",
                color = TextDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.height(8.dp))
        TextField(
            value = userAgent,
            onValueChange = { userAgent = it },
            singleLine = true,
            label = { Text("User-Agent（留空 = 内置浏览器 UA，部分源按 UA 拦流）") },
            modifier = Modifier.widthIn(max = 900.dp).fillMaxWidth(),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = CardBg,
                unfocusedContainerColor = CardBg,
                focusedTextColor = TextMain,
                unfocusedTextColor = TextMain,
                cursorColor = Gold,
                focusedLabelColor = Gold,
                unfocusedLabelColor = TextDim
            )
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            TextField(
                value = subtitleUrl,
                onValueChange = { subtitleUrl = it },
                singleLine = true,
                label = { Text("默认外挂字幕 srt/ass（可选）") },
                modifier = Modifier.weight(1f),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = CardBg,
                    unfocusedContainerColor = CardBg,
                    focusedTextColor = TextMain,
                    unfocusedTextColor = TextMain,
                    cursorColor = Gold,
                    focusedLabelColor = Gold,
                    unfocusedLabelColor = TextDim
                )
            )
            TextField(
                value = epgUrl,
                onValueChange = { epgUrl = it },
                singleLine = true,
                label = { Text("节目表 epg.xml（可选）") },
                modifier = Modifier.weight(1f),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = CardBg,
                    unfocusedContainerColor = CardBg,
                    focusedTextColor = TextMain,
                    unfocusedTextColor = TextMain,
                    cursorColor = Gold,
                    focusedLabelColor = Gold,
                    unfocusedLabelColor = TextDim
                )
            )
            TextField(
                value = liveUrl,
                onValueChange = { liveUrl = it },
                singleLine = true,
                label = { Text("直播源 m3u / txt") },
                modifier = Modifier.weight(1f),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = CardBg,
                    unfocusedContainerColor = CardBg,
                    focusedTextColor = TextMain,
                    unfocusedTextColor = TextMain,
                    cursorColor = Gold,
                    focusedLabelColor = Gold,
                    unfocusedLabelColor = TextDim
                )
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "直播源可留空：直播页点「一键内置直播源」会自动试几条公开列表（免账号），存下能通的那一条。",
                color = TextDim, fontSize = 12.sp
            )
            Spacer(Modifier.weight(1f))
            Button(
                onClick = { liveUrl = com.cinewall.tv.data.LiveSource.BUILTIN_CANDIDATES.first() },
                colors = ButtonDefaults.buttonColors(containerColor = CardBg, contentColor = Gold)
            ) { Text("填入内置直播源", fontSize = 13.sp) }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            TextField(
                value = skipIntro,
                onValueChange = { skipIntro = it.filter { c -> c.isDigit() }.take(3) },
                singleLine = true,
                label = { Text("跳过片头（秒，0=不跳）") },
                modifier = Modifier.width(210.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = CardBg,
                    unfocusedContainerColor = CardBg,
                    focusedTextColor = TextMain,
                    unfocusedTextColor = TextMain,
                    cursorColor = Gold,
                    focusedLabelColor = Gold,
                    unfocusedLabelColor = TextDim
                )
            )
            TextField(
                value = skipOutro,
                onValueChange = { skipOutro = it.filter { c -> c.isDigit() }.take(3) },
                singleLine = true,
                label = { Text("片尾提前（秒，0=不跳）") },
                modifier = Modifier.width(210.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = CardBg,
                    unfocusedContainerColor = CardBg,
                    focusedTextColor = TextMain,
                    unfocusedTextColor = TextMain,
                    cursorColor = Gold,
                    focusedLabelColor = Gold,
                    unfocusedLabelColor = TextDim
                )
            )
            Text(
                "片头只在「从 0 起播」时跳，看到一半的续播不会被推回去。",
                color = TextDim, fontSize = 12.sp
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = {
                    Store.saveSubtitleUrl(localCtx, subtitleUrl)
                    // 直播源换了地址就丢掉上一份频道缓存，免得 B 站还没拉到时先显示 A 站的台
                    val oldLive = Store.liveUrl(localCtx)
                    Store.saveLiveUrl(localCtx, liveUrl)
                    if (oldLive.trim() != liveUrl.trim()) Store.clearLiveCache(localCtx)
                    Store.saveEpgUrl(localCtx, epgUrl)
                    Store.saveSkipIntroSec(localCtx, skipIntro.toIntOrNull() ?: 0)
                    Store.saveSkipOutroSec(localCtx, skipOutro.toIntOrNull() ?: 0)
                    state.savePlayerUserAgent(userAgent)
                },
                colors = ButtonDefaults.buttonColors(containerColor = CardBg, contentColor = Gold)
            ) { Text("保存播放设置", fontSize = 13.sp) }
            Button(
                onClick = { state.navigate(Screen.Live) },
                colors = ButtonDefaults.buttonColors(containerColor = CardBg, contentColor = Gold)
            ) { Text("打开直播", fontSize = 13.sp) }
            Text(
                "字幕与直播源都立即生效；播放页「更多」里还能临时贴一条字幕。",
                color = TextDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(Modifier.height(14.dp))
        Text("网盘浏览（AList / WebDAV）", color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text(
            "AList 的公开目录不用登录直接能列；私有目录用下面的账号密码登录一次即可（App 会自己换 token 存起来，" +
                "不用去网页里复制）。WebDAV 只读浏览，不提供删除/上传。",
            color = TextDim, fontSize = 12.sp
        )
        Spacer(Modifier.height(6.dp))
        // 一键登录要拿到 token：AList 的 /api/auth/login 换 token 比让人去浏览器里翻 F12 靠谱。
        LaunchedEffect(alistLoginReq) {
            if (alistLoginReq <= 0) return@LaunchedEffect
            alistNote = "登录中…"
            val t = DriveClient().alistLogin(alistUrl, alistUser, alistPass)
            if (t.isBlank()) {
                alistNote = "登录失败：核对地址（要带端口）、账号、密码；公开目录不登录也能看"
            } else {
                alistToken = t
                Store.saveAlistToken(localCtx, t)
                Store.saveAlistUrl(localCtx, alistUrl)
                alistNote = "已登录，token 已保存 —— 点「打开网盘」直接看"
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            TextField(
                value = alistUrl,
                onValueChange = { alistUrl = it },
                singleLine = true,
                label = { Text("AList 地址（带端口，如 http://192.168.3.26:5245）") },
                modifier = Modifier.width(420.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = CardBg,
                    unfocusedContainerColor = CardBg,
                    focusedTextColor = TextMain,
                    unfocusedTextColor = TextMain,
                    cursorColor = Gold,
                    focusedLabelColor = Gold,
                    unfocusedLabelColor = TextDim
                )
            )
            TextField(
                value = alistUser,
                onValueChange = { alistUser = it },
                singleLine = true,
                label = { Text("AList 账号") },
                modifier = Modifier.width(180.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = CardBg,
                    unfocusedContainerColor = CardBg,
                    focusedTextColor = TextMain,
                    unfocusedTextColor = TextMain,
                    cursorColor = Gold,
                    focusedLabelColor = Gold,
                    unfocusedLabelColor = TextDim
                )
            )
            TextField(
                value = alistPass,
                onValueChange = { alistPass = it },
                singleLine = true,
                label = { Text("AList 密码") },
                modifier = Modifier.width(180.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = CardBg,
                    unfocusedContainerColor = CardBg,
                    focusedTextColor = TextMain,
                    unfocusedTextColor = TextMain,
                    cursorColor = Gold,
                    focusedLabelColor = Gold,
                    unfocusedLabelColor = TextDim
                )
            )
            Button(
                onClick = {
                    Store.saveAlistUrl(localCtx, alistUrl)
                    alistLoginReq = alistLoginReq + 1
                },
                colors = ButtonDefaults.buttonColors(containerColor = CardBg, contentColor = Gold)
            ) { Text("登录 AList", fontSize = 13.sp) }
            if (alistToken.isNotBlank()) {
                TextButton(onClick = {
                    alistToken = ""
                    Store.saveAlistToken(localCtx, "")
                    alistNote = "已清除 token"
                }) { Text("退出", color = TextDim, fontSize = 12.sp) }
            }
            if (alistNote.isNotBlank()) {
                Text(alistNote, color = Color(0xFF9FB08A), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            TextField(
                value = alistToken,
                onValueChange = { alistToken = it },
                singleLine = true,
                label = { Text("AList token（可留空）") },
                modifier = Modifier.weight(1f),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = CardBg,
                    unfocusedContainerColor = CardBg,
                    focusedTextColor = TextMain,
                    unfocusedTextColor = TextMain,
                    cursorColor = Gold,
                    focusedLabelColor = Gold,
                    unfocusedLabelColor = TextDim
                )
            )
            TextField(
                value = webdavUrl,
                onValueChange = { webdavUrl = it },
                singleLine = true,
                label = { Text("WebDAV 地址（https://host/dav）") },
                modifier = Modifier.weight(1f),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = CardBg,
                    unfocusedContainerColor = CardBg,
                    focusedTextColor = TextMain,
                    unfocusedTextColor = TextMain,
                    cursorColor = Gold,
                    focusedLabelColor = Gold,
                    unfocusedLabelColor = TextDim
                )
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            TextField(
                value = webdavUser,
                onValueChange = { webdavUser = it },
                singleLine = true,
                label = { Text("账号") },
                modifier = Modifier.width(160.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = CardBg,
                    unfocusedContainerColor = CardBg,
                    focusedTextColor = TextMain,
                    unfocusedTextColor = TextMain,
                    cursorColor = Gold,
                    focusedLabelColor = Gold,
                    unfocusedLabelColor = TextDim
                )
            )
            TextField(
                value = webdavPass,
                onValueChange = { webdavPass = it },
                singleLine = true,
                label = { Text("密码") },
                modifier = Modifier.width(160.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = CardBg,
                    unfocusedContainerColor = CardBg,
                    focusedTextColor = TextMain,
                    unfocusedTextColor = TextMain,
                    cursorColor = Gold,
                    focusedLabelColor = Gold,
                    unfocusedLabelColor = TextDim
                )
            )
            Button(
                onClick = {
                    Store.saveAlistToken(localCtx, alistToken)
                    Store.saveWebdav(localCtx, webdavUrl, webdavUser, webdavPass)
                },
                colors = ButtonDefaults.buttonColors(containerColor = CardBg, contentColor = Gold)
            ) { Text("保存网盘", fontSize = 13.sp) }
            Button(
                onClick = { state.navigate(Screen.Drive) },
                colors = ButtonDefaults.buttonColors(containerColor = CardBg, contentColor = Gold)
            ) { Text("打开网盘", fontSize = 13.sp) }
        }

        if (state.configNote.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = state.configNote,
                color = if (state.sites.isEmpty()) Color(0xFFE09A72) else TextDim,
                fontSize = 13.sp
            )
        }

        // 抓取诊断（导航页探测 + spider 包状态）默认收起。
        // 之前这两块直接铺在这里，几十行日志把「数据 / 显示 / 关于与更新」顶到了屏幕外，
        // 真机上表现为「设置页滑不到底」。需要排障时点一下再展开。
        if (state.configCandidates.isNotEmpty() || state.spiderSources.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            val head = buildString {
                append("抓取诊断")
                if (state.configCandidates.isNotEmpty()) append(" · 入口 ${state.configCandidates.size}")
                if (state.spiderSources.isNotEmpty()) append(" · spider ${state.spiderSources.size}")
                append(if (showDiag) "（点此收起）" else "（点此展开）")
            }
            TextButton(onClick = { showDiag = !showDiag }) {
                Text(if (showDiag) "▾ $head" else "▸ $head", color = Color(0xFFE0B17A), fontSize = 13.sp)
            }
            if (showDiag) {
            if (state.configCandidates.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    "导航页入口（${state.configCandidates.size}）",
                    color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold
                )
                state.configCandidates.forEach { c ->
                    val counts = buildString {
                        if (c.sites > 0) append("${c.sites} 站")
                        if (c.spiders > 0) {
                            if (isNotEmpty()) append(" + ")
                            append("${c.spiders} spider")
                        }
                        if (isEmpty()) append("0 站")
                    }
                    Text(
                        text = (if (c.ok) "✓ " else "✗ ") + "$counts · ${c.note}\n${c.url}",
                        color = if (c.ok) Color(0xFF9FB08A) else Color(0xFFB08A80),
                        fontSize = 11.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (state.spiderSources.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                val ran = state.spiderStatus.size
                Text(
                    if (ran == 0) "已识别 Java Spider（${state.spiderSources.size}，尚未运行）"
                    else "已识别 Java Spider（${state.spiderSources.size}，已跑 $ran）",
                    color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(6.dp))
                state.spiderSources.take(20).forEach { spider ->
                    Text(
                        text = "· ${spider.name}  [${spider.className}]",
                        color = Color(0xFFE0B17A),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val outcome = state.spiderStatus["sp_${spider.key}"]
                    Text(
                        text = outcome ?: when {
                            spider.spiderUrl.isBlank() -> "未提供 spider 包地址"
                            spider.md5.isNotBlank() -> "包：${spider.spiderUrl} · MD5 ${spider.md5}"
                            else -> "包：${spider.spiderUrl}"
                        },
                        color = when {
                            outcome == null -> TextDim
                            outcome.startsWith("✓") -> Color(0xFF9FB08A)
                            else -> Color(0xFFB08A80)
                        },
                        fontSize = 10.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (state.spiderSources.size > 20) {
                    Text("另有 ${state.spiderSources.size - 20} 个未展开", color = TextDim, fontSize = 11.sp)
                }
                Text(
                    "说明：spider 包按配置的 MD5 校验后加载，包内 Init.init 与站点 ext 都会传给它；" +
                        "影视墙只会铺前 12 个 spider 站点（99 个全铺会拖死电视）。" +
                        "spider 跑不起来时会自动拿 ext 里的采集地址按 HTTP CMS 再试一次。",
                    color = Color(0xFFE09A72),
                    fontSize = 11.sp
                )
                if (state.spiderAbi.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(state.spiderAbi, color = Color(0xFF9FB08A), fontSize = 11.sp)
                    if (state.spiderJarInfo.isNotBlank()) {
                        Text("包：${state.spiderJarInfo}", color = TextDim, fontSize = 11.sp, maxLines = 2)
                    }
                    if (state.spiderDiagPath.isNotBlank()) {
                        Text("诊断文件：${state.spiderDiagPath}", color = Color(0xFF9FB08A), fontSize = 11.sp, maxLines = 2)
                    }
                }
            }
            }
        }

        DataPanel(state)

        PlayExtrasPanel()

        DisplayPanel(state)

        if (state.sites.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Text("已识别站点（${state.sites.size}）", color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Text(
                "点右侧可以停用慢站：停用的站点不参与铺墙、也不参与搜索，" +
                    "99 个 spider 全开时这一项就是「怎么这么慢」的开关。" +
                    "每站前面的「上次 N 部」是它上一轮真出片数：出 0 部的停掉最划算，" +
                    "腾出来的名额会留给还没跑过的站；0 部后面括号里是失败原因" +
                    "（超时 / HTTP 403 / DNS 解析失败 / 分类为空），据此判断是源站挂了还是自家网络不通。",
                color = TextDim, fontSize = 11.sp
            )
            TextButton(onClick = { state.disableDeadSites() }) {
                Text("停用所有「上次 0 部」的站", color = Color(0xFFE09A72), fontSize = 12.sp)
            }
            // 有失败原因的站排在最前：97 个里只看前 24 个时，最该被看见的
            // 恰恰是「上次 0 部（超时）」这批，它们常常排在第 60 位之后。
            val listed: List<TvSite> = run {
                val out = ArrayList<TvSite>()
                state.sites.forEach { site ->
                    if (state.siteScoreOf(site.key) <= 0 && state.siteErrorOf(site.key).isNotBlank()) out += site
                }
                var extra = 0
                state.sites.forEach { site ->
                    if (extra < 24 && site !in out) {
                        out += site
                        extra++
                    }
                }
                out
            }
            listed.forEach { site ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    val score = state.siteScoreOf(site.key)
                    // 没出片的站带上原因：同一个「上次 0 部」，超时和 403 该做的处置完全不同
                    // （前者多半是自己网络/源站慢，后者是源站把请求拒了）。
                    val err = state.siteErrorOf(site.key)
                    Text(
                        text = "· ${site.name}   [type ${site.type}]   ${scoreLabel(score)}" +
                            (if (err.isNotBlank() && score <= 0) "（$err）" else "") +
                            "   ${site.api}",
                        color = Color(0xFFC2C2CC),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    val off = site.key in state.disabledSites
                    TextButton(onClick = { state.toggleSiteDisabled(site.key) }) {
                        Text(
                            if (off) "已停用" else "启用中",
                            color = if (off) Color(0xFFE09A72) else Color(0xFF9FB08A),
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }
    }
}

/** 目录大小的可读化：缓存行要让人一眼看懂「要不要清」。 */
private fun readableSize(dir: File): String {
    val bytes = runCatching {
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }.getOrDefault(0L)
    return when {
        bytes >= 1L shl 30 -> String.format("%.1f GB", bytes / 1024.0 / 1024.0 / 1024.0)
        bytes >= 1L shl 20 -> String.format("%.1f MB", bytes / 1024.0 / 1024.0)
        bytes >= 1024 -> String.format("%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}

/** 调试面板：电视上看不到 adb 的时候，把这一屏发过来就能定位密度/分辨率问题。 */
/** 备份与恢复 + 数据维护：换机器、重装、清缓存都在这一块，别再让用户去翻文件系统。 */
@Composable
private fun DataPanel(state: AppState) {
    // 「连接」：FongMi 用二维码把地址推给设备，这里用一条深链完成同一件事
    Spacer(Modifier.height(18.dp))
    Text("配置分享（连接）", color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(6.dp))
    Text(
        "把这个链接发到手机/平板/微信，点上就能自动导入当前接口地址——" +
            "电视上不用再一个字一个字敲域名。",
        color = TextDim, fontSize = 12.sp
    )
    Spacer(Modifier.height(6.dp))
    val shareCtx = LocalContext.current
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            state.shareLink(),
            color = Color(0xFF9FB08A), fontSize = 11.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 620.dp)
        )
        Button(
            onClick = {
                val cm = shareCtx.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                    as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("CineWall", state.shareLink()))
            },
            colors = ButtonDefaults.buttonColors(containerColor = CardBg, contentColor = Gold)
        ) { Text("复制链接", fontSize = 13.sp) }
    }

    Spacer(Modifier.height(18.dp))
    Text("备份与恢复", color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(6.dp))
    Text(
        "导出的 JSON 含接口地址、解析接口、网盘凭证、收藏与历史；JSON 会同时复制到剪贴板，" +
            "重装或换台机器粘回来就能恢复。",
        color = TextDim, fontSize = 12.sp
    )
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(
            onClick = { state.exportBackup() },
            colors = ButtonDefaults.buttonColors(containerColor = CardBg, contentColor = Gold)
        ) { Text("导出备份", fontSize = 13.sp) }
        Button(
            onClick = { state.importBackupFromClipboard() },
            colors = ButtonDefaults.buttonColors(containerColor = CardBg, contentColor = Gold)
        ) { Text("从剪贴板恢复", fontSize = 13.sp) }
        Button(
            onClick = { state.clearViewingHistory() },
            colors = ButtonDefaults.buttonColors(containerColor = CardBg, contentColor = Gold)
        ) { Text("清空观看历史", fontSize = 13.sp) }
    }

    // 缓存：FongMi 设置页有一行「缓存 57.5 MB」，这里给同样的东西并且能一键清。
    Spacer(Modifier.height(12.dp))
    val ctx = LocalContext.current
    var cacheSize by remember { mutableStateOf("计算中…") }
    var cacheTick by remember { mutableStateOf(0) }
    LaunchedEffect(cacheTick) {
        cacheSize = withContext(Dispatchers.IO) { readableSize(ctx.cacheDir) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("图片与临时缓存 $cacheSize", color = TextDim, fontSize = 13.sp)
        Button(
            onClick = {
                ctx.cacheDir.listFiles()?.forEach { runCatching { it.deleteRecursively() } }
                cacheTick++
            },
            colors = ButtonDefaults.buttonColors(containerColor = CardBg, contentColor = Gold)
        ) { Text("清理缓存", fontSize = 13.sp) }
        TextButton(onClick = { cacheTick++ }) { Text("刷新", color = TextDim, fontSize = 12.sp) }
    }

    Spacer(Modifier.height(10.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("观看历史保留", color = TextDim, fontSize = 13.sp)
        Spacer(Modifier.width(6.dp))
        listOf(30, 50, 100, 200).forEach { n ->
            TextButton(onClick = { state.applyHistoryLimit(n) }) {
                Text("$n 条", color = Gold, fontSize = 13.sp)
            }
        }
    }

    if (state.dataNote.isNotBlank()) {
        Spacer(Modifier.height(6.dp))
        Text(
            text = state.dataNote,
            color = if (state.dataNote.contains("失败") || state.dataNote.contains("没有")) Color(0xFFE09A72)
            else Color(0xFF9FB08A),
            fontSize = 12.sp
        )
    }

    if (state.hasCrashLog()) {
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("上次运行发生过崩溃，日志已保存（崩溃页里可复制）", color = Color(0xFFE09A72), fontSize = 12.sp)
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = { state.clearCrashLog() }) {
                Text("清除日志", color = Gold, fontSize = 12.sp)
            }
        }
    }
}

/**
 * 弹幕与字幕（对齐影视仓/FongMi 播放设置里的「弹幕」「字幕/翻译服务」两项）。
 *
 * 弹幕源用弹弹Play 公开接口（影视仓同款），这里只暴露「开关 + 字号 + 速度 + 行数 + 接口地址」；
 * 字幕翻译是外挂字幕的补充手段，目标语言给四档，翻译走公共端点，不需要账号。
 */
@Composable
private fun PlayExtrasPanel() {
    val ctx = LocalContext.current
    var danOn by remember { mutableStateOf(Store.danmakuOn(ctx)) }
    var alpha by remember { mutableStateOf(Store.danmakuAlpha(ctx)) }
    var scale by remember { mutableStateOf(Store.danmakuScale(ctx)) }
    var speed by remember { mutableStateOf(Store.danmakuSpeed(ctx)) }
    var lanes by remember { mutableStateOf(Store.danmakuLanes(ctx)) }
    var api by remember { mutableStateOf(Store.danmakuApi(ctx)) }
    var apiEdit by remember { mutableStateOf(false) }
    var lang by remember { mutableStateOf(Store.subtitleTranslateLang(ctx)) }

    Spacer(Modifier.height(18.dp))
    Text("弹幕与字幕", color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(4.dp))
    Text(
        "弹幕按「片名 + 集数」自动从弹弹Play 拉取，和影视仓用的是同一套源；" +
            "拉不到就静默不显示，不影响看片。字幕翻译用于网盘片：外挂一个字幕地址后在播放页点一下就能变中文。",
        color = TextDim, fontSize = 11.sp
    )

    Spacer(Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("弹幕", color = TextDim, fontSize = 13.sp)
        Spacer(Modifier.width(10.dp))
        Pill(if (danOn) "已开启" else "已关闭", selected = danOn) {
            danOn = !danOn
            Store.saveDanmakuOn(ctx, danOn)
        }
        Spacer(Modifier.width(10.dp))
        Text("字号", color = TextDim, fontSize = 13.sp)
        Spacer(Modifier.width(6.dp))
        listOf(0.8f to "小", 1f to "中", 1.3f to "大").forEach { (v, label) ->
            Pill(label, selected = kotlin.math.abs(scale - v) < 0.05f) {
                scale = v
                Store.saveDanmakuScale(ctx, v)
            }
            Spacer(Modifier.width(6.dp))
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("密度", color = TextDim, fontSize = 13.sp)
        Spacer(Modifier.width(10.dp))
        Text("${lanes} 行", color = Gold, fontSize = 13.sp)
        Spacer(Modifier.width(8.dp))
        Pill("稀", selected = lanes <= 4) {
            lanes = 4; Store.saveDanmakuLanes(ctx, 4)
        }
        Spacer(Modifier.width(6.dp))
        Pill("中", selected = lanes in 5..7) {
            lanes = 6; Store.saveDanmakuLanes(ctx, 6)
        }
        Spacer(Modifier.width(6.dp))
        Pill("密", selected = lanes >= 8) {
            lanes = 9; Store.saveDanmakuLanes(ctx, 9)
        }
        Spacer(Modifier.width(12.dp))
        Text("速度", color = TextDim, fontSize = 13.sp)
        Spacer(Modifier.width(6.dp))
        Pill("快", selected = speed <= 7.5f) { speed = 7f; Store.saveDanmakuSpeed(ctx, 7f) }
        Spacer(Modifier.width(6.dp))
        Pill("中", selected = speed > 7.5f && speed < 11f) { speed = 9f; Store.saveDanmakuSpeed(ctx, 9f) }
        Spacer(Modifier.width(6.dp))
        Pill("慢", selected = speed >= 11f) { speed = 13f; Store.saveDanmakuSpeed(ctx, 13f) }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("透明度", color = TextDim, fontSize = 13.sp)
        Spacer(Modifier.width(10.dp))
        listOf(0.5f to "淡", 0.85f to "中", 1f to "实").forEach { (v, label) ->
            Pill(label, selected = kotlin.math.abs(alpha - v) < 0.08f) {
                alpha = v
                Store.saveDanmakuAlpha(ctx, v)
            }
            Spacer(Modifier.width(6.dp))
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("弹幕接口", color = TextDim, fontSize = 13.sp)
        Spacer(Modifier.width(10.dp))
        Text(
            if (api.isBlank()) "内置弹弹Play（推荐）" else api.take(46),
            color = if (api.isBlank()) Gold else Color(0xFFC2C2CC), fontSize = 12.sp
        )
        Spacer(Modifier.width(8.dp))
        TextButton(onClick = { apiEdit = !apiEdit }) {
            Text(if (apiEdit) "收起" else "自定义", color = Gold, fontSize = 12.sp)
        }
    }
    if (apiEdit) {
        Text(
            "自定义接口用 {name} 与 {ep} 两个占位，例如 https://x.com/dan?name={name}&ep={ep}；" +
                "返回 {\"comments\":[{\"p\":\"12.5,1,16777215\",\"m\":\"弹幕\"}]}。留空存回去就是内置源。",
            color = TextDim, fontSize = 11.sp
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = api,
                onValueChange = { api = it },
                singleLine = true,
                placeholder = { Text("https://…/dan?name={name}&ep={ep}", color = Color(0xFF7A7A7A), fontSize = 12.sp) },
                textStyle = androidx.compose.ui.text.TextStyle(color = TextMain, fontSize = 12.sp),
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { Store.saveDanmakuApi(ctx, api) }) {
                Text("保存", color = Gold, fontSize = 12.sp)
            }
        }
    }

    Spacer(Modifier.height(6.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("字幕翻译目标语言", color = TextDim, fontSize = 13.sp)
        Spacer(Modifier.width(10.dp))
        listOf("zh-CN" to "简中", "zh-TW" to "繁中", "en" to "英文", "ja" to "日文").forEach { (code, label) ->
            Pill(label, selected = lang == code) {
                lang = code
                Store.saveSubtitleTranslateLang(ctx, code)
            }
            Spacer(Modifier.width(6.dp))
        }
    }
}

@Composable
private fun DisplayPanel(state: AppState) {
    val m = Ui.metrics
    Spacer(Modifier.height(18.dp))
    Text("显示环境（调试）", color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(6.dp))
    Text(
        "像素 ${m.pxWidth}×${m.pxHeight}　系统 dp ${m.rawWidthDp}×${m.rawHeightDp}",
        color = Color(0xFFC2C2CC), fontSize = 12.sp
    )
    Text(
        "密度 ${m.density}　字体缩放 ${m.fontScale}　密度归一 ${"%.2f".format(m.densityFactor)}×",
        color = Color(0xFFC2C2CC), fontSize = 12.sp
    )
    Text(
        "可用 dp ${m.widthDp}×${m.heightDp}　档位：${m.tier}",
        color = Gold, fontSize = 12.sp
    )
    Spacer(Modifier.height(6.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("强制紧凑布局", color = TextDim, fontSize = 13.sp)
        Spacer(Modifier.width(10.dp))
        TextButton(onClick = { state.toggleForceCompact() }) {
            Text(if (state.forceCompact) "已开启 · 点此关闭" else "已关闭 · 点此开启", color = Gold, fontSize = 13.sp)
        }
    }
    // 播放手势说明看过了就再也不弹，想再看一遍从这里点
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("播放手势引导", color = TextDim, fontSize = 13.sp)
        Spacer(Modifier.width(10.dp))
        TextButton(onClick = {
            Store.resetGestureTip(state.ctx)
            android.widget.Toast.makeText(state.ctx, "下次播放会再显示一次手势说明", android.widget.Toast.LENGTH_SHORT).show()
        }) {
            Text("重新显示", color = Gold, fontSize = 13.sp)
        }
        Text("横向拖快进、右半屏音量、左半屏亮度", color = TextDim, fontSize = 11.sp)
    }
    // 首页内容口径：默认只摆影视，跟影视仓一致；关掉会把音乐/MV/教程类条目一起铺上来
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("首页只摆影视", color = TextDim, fontSize = 13.sp)
        Spacer(Modifier.width(10.dp))
        TextButton(onClick = { state.toggleFilmOnly() }) {
            Text(
                if (state.filmOnly) "已开启 · 点此关闭" else "已关闭 · 点此开启",
                color = Gold, fontSize = 13.sp
            )
        }
        Text(
            if (state.filmOnly) "音乐/MV/有声书/教程类站点不进墙"
            else "大合集原始形态：音乐、教程也会出现在墙上",
            color = TextDim, fontSize = 11.sp
        )
    }
}

/**
 * 关于与更新。
 *
 * 自签名分发没有应用市场，更新只能靠自己：读 GitHub Releases 的 latest，比对版本号，
 * 有新版就用系统 DownloadManager 下包、经 FileProvider 交给安装器。
 * 启动时会静默查一次（只查到新版才在设置页亮提示），不弹窗、不打扰。
 */
@Composable
private fun UpdatePanel(state: AppState) {
    val ctx = LocalContext.current
    var downloadId by remember { mutableStateOf(-1L) }
    var progress by remember { mutableStateOf(0f) }
    var installable by remember { mutableStateOf<File?>(null) }
    var autoCheck by remember { mutableStateOf(Store.autoUpdateCheck(ctx)) }
    val release = state.updateRelease

    // 下载中：每秒查一次进度，文件落盘就切成「安装」
    LaunchedEffect(downloadId) {
        if (downloadId <= 0L) return@LaunchedEffect
        while (true) {
            val pair = withContext(Dispatchers.IO) { Updater.progress(ctx, downloadId) }
            if (pair.second > 0L) progress = pair.first.toFloat() / pair.second
            val done = withContext(Dispatchers.IO) { release?.let { Updater.downloadedFile(ctx, it) } }
            if (done != null) {
                installable = done
                progress = 1f
                break
            }
            delay(1000)
        }
    }

    Spacer(Modifier.height(20.dp))
    Text("关于与更新", color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(4.dp))
    Text("当前版本 ${Updater.currentName()}", color = TextDim, fontSize = 12.sp)
    Spacer(Modifier.height(8.dp))

    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(
            onClick = { state.checkUpdate(silent = false) },
            colors = ButtonDefaults.buttonColors(containerColor = CardBg, contentColor = Gold)
        ) { Text(if (state.updateChecking) "检查中…" else "检查更新", fontSize = 13.sp) }

        Pill("自动检查", selected = autoCheck) {
            autoCheck = !autoCheck
            Store.saveAutoUpdateCheck(ctx, autoCheck)
        }

        if (release != null) {
            if (installable == null) {
                Button(
                    onClick = {
                        val id = Updater.downloadApk(ctx, release)
                        if (id > 0L) {
                            downloadId = id
                            state.checkUpdate(silent = true)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Color(0xFF17130E))
                ) {
                    Text(
                        if (progress > 0f && progress < 1f) "下载中 ${(progress * 100).toInt()}%"
                        else "下载 ${release.tag}${if (release.sizeText.isNotBlank()) "（${release.sizeText}）" else ""}",
                        fontSize = 13.sp
                    )
                }
            } else {
                Button(
                    onClick = { Updater.install(ctx, installable!!) },
                    colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Color(0xFF17130E))
                ) { Text("安装 ${release.tag}", fontSize = 13.sp) }
            }
        }
    }

    Spacer(Modifier.height(6.dp))
    Text(
        text = when {
            state.updateNote.isNotBlank() -> state.updateNote
            release != null -> "发现新版本 ${release.tag}"
            else -> "直接从 GitHub Releases 取新版；没有应用市场也能收到更新。"
        },
        color = if (release != null) Gold else TextDim,
        fontSize = 12.sp
    )
    if (release != null && release.notes.isNotBlank()) {
        Spacer(Modifier.height(4.dp))
        Text(
            release.notes,
            color = TextDim,
            fontSize = 11.sp,
            maxLines = 5,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** 站点健康度标签：没跑过的说「未跑过」，跑过没出片的标出来（最该停的就是这批）。 */
private fun scoreLabel(score: Int): String = when {
    score < 0 -> "未跑过"
    score == 0 -> "上次 0 部"
    else -> "上次 $score 部"
}

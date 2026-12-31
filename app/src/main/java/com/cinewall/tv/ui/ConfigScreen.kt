package com.cinewall.tv.ui

import androidx.activity.compose.BackHandler
import com.cinewall.tv.data.BuiltinSources
import com.cinewall.tv.data.Decode
import com.cinewall.tv.data.Store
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
import kotlinx.coroutines.withContext
import java.io.File
import com.cinewall.tv.Screen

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
        Spacer(Modifier.height(8.dp))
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
            TextButton(onClick = {
                configUrl = BuiltinSources.KEY_FOUR
                state.saveConfig(BuiltinSources.KEY_FOUR, serverUrl)
            }) {
                Text("一键内置源（4 站直连）", color = TextDim, fontSize = 13.sp)
            }
            TextButton(onClick = { state.navigate(Screen.Wall) }) {
                Text("返回影视墙", color = Gold, fontSize = 14.sp)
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
                label = { Text("AList 地址（可选，如 http://192.168.1.11:5244）") },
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
                    Store.saveLiveUrl(localCtx, liveUrl)
                    Store.saveEpgUrl(localCtx, epgUrl)
                    Store.saveSkipIntroSec(localCtx, skipIntro.toIntOrNull() ?: 0)
                    Store.saveSkipOutroSec(localCtx, skipOutro.toIntOrNull() ?: 0)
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
            "AList 的公开目录不用填 token，私有目录要先在 AList 里拿一个；WebDAV 只读浏览，不提供删除/上传。",
            color = TextDim, fontSize = 12.sp
        )
        Spacer(Modifier.height(6.dp))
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

        DataPanel(state)

        DisplayPanel(state)
        UpdatePanel(state)

        if (state.sites.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Text("已识别站点（${state.sites.size}）", color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            state.sites.take(12).forEach { site ->
                Text(
                    text = "· ${site.name}   [type ${site.type}]   ${site.api}",
                    color = Color(0xFFC2C2CC),
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** 调试面板：电视上看不到 adb 的时候，把这一屏发过来就能定位密度/分辨率问题。 */
/** 备份与恢复 + 数据维护：换机器、重装、清缓存都在这一块，别再让用户去翻文件系统。 */
@Composable
private fun DataPanel(state: AppState) {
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

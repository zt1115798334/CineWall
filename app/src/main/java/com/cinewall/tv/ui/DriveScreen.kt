package com.cinewall.tv.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cinewall.tv.AppState
import com.cinewall.tv.PlayerActivity
import com.cinewall.tv.Screen
import com.cinewall.tv.data.DriveClient
import com.cinewall.tv.data.DriveEntry
import com.cinewall.tv.data.Store
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * 「网盘」页（对齐影视仓那一页的用法）：外面挂 AList 或 WebDAV，这里只负责浏览 + 播放。
 *
 * 为什么不做成「内置网盘」：网盘协议各有各的鉴权（夸克还要 Cookie + 转码），
 * 自研成本高且随时被打挂；挂一份 AList 就能把夸克/百度/阿里/115 全接进来，
 * 这也正是影视仓用户的实际玩法。
 */
@Composable
fun DriveScreen(state: AppState) {
    BackHandler { state.navigate(Screen.Config) }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val client = remember { DriveClient() }
    val alistBase = remember { Store.alistUrl(context) }
    var alistToken by remember { mutableStateOf(Store.alistToken(context)) }
    val webdavBase = remember { Store.webdavUrl(context) }
    val webdavUser = remember { Store.webdavUser(context) }
    val webdavPass = remember { Store.webdavPass(context) }

    // 默认选第一个配好的来源
    var source by remember {
        mutableStateOf(
            when {
                alistBase.isNotBlank() -> "AList"
                webdavBase.isNotBlank() -> "WebDAV"
                else -> ""
            }
        )
    }
    var path by remember { mutableStateOf("/") }
    var entries by remember { mutableStateOf<List<DriveEntry>>(emptyList()) }
    var note by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    // 列表排序：0 名称 / 1 时间（新的在上） / 2 大小（大的在上）。目录永远在前，和影视仓的网盘页一致
    var sort by remember { mutableStateOf(0) }
    val shown = remember(entries, sort) {
        entries.sortedWith(
            compareBy<DriveEntry> { !it.dir }.then(
                when (sort) {
                    1 -> compareByDescending { it.mtime }
                    2 -> compareByDescending { it.size }
                    else -> compareBy { it.name.lowercase() }
                }
            )
        )
    }

    fun load(target: String) {
        if (source.isBlank()) return
        loading = true
        note = ""
        scope.launch {
            val result = runCatching {
                if (source == "AList") {
                    // 没 token 的时候先试匿名：AList 的公开目录不需要登录
                    client.alistList(alistBase, alistToken, target)
                } else {
                    client.webdavList(webdavBase, webdavUser, webdavPass, target)
                }
            }.getOrElse { com.cinewall.tv.data.DriveList(emptyList(), "读取失败：${it.message}") }
            entries = result.entries
            note = result.note
            path = target
            loading = false
        }
    }

    LaunchedEffect(source, alistBase, webdavBase) {
        if (source.isNotBlank()) load(if (source == "AList") "/" else "/")
    }

    fun play(entry: DriveEntry) {
        scope.launch {
            loading = true
            val target = runCatching {
                if (source == "AList") {
                    client.alistLink(alistBase, alistToken, entry.path)
                } else {
                    webdavBase.trimEnd('/') + entry.path
                }
            }.getOrElse { "" }
            loading = false
            if (target.isBlank()) {
                note = "拿不到播放地址：${entry.name}"
                return@launch
            }
            val header = if (source == "WebDAV") client.webdavAuth(webdavUser, webdavPass) else emptyMap()
            val intent = Intent(context, PlayerActivity::class.java).apply {
                putExtra(PlayerActivity.EXTRA_URL, target)
                putExtra(PlayerActivity.EXTRA_TITLE, entry.name)
                if (header.isNotEmpty()) putExtra(PlayerActivity.EXTRA_HEADER, JSONObject(header).toString())
            }
            runCatching { context.startActivity(intent) }
                .onFailure { note = "播放器打不开：${it.message}" }
        }
    }

    Column(Modifier.fillMaxSize().background(Bg)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Ui.pagePad, vertical = Ui.headerPadY),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("网盘", color = Gold, fontSize = Ui.headerSp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(14.dp))
            if (alistBase.isNotBlank()) {
                Pill("AList") { if (source != "AList") { source = "AList"; path = "/" } }
                Spacer(Modifier.width(8.dp))
            }
            if (webdavBase.isNotBlank()) {
                Pill("WebDAV") { if (source != "WebDAV") { source = "WebDAV"; path = "/" } }
            }
            Spacer(Modifier.width(14.dp))
            Text(
                text = path,
                color = TextDim,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.width(20.dp).height(20.dp),
                    color = Gold,
                    strokeWidth = 2.dp
                )
                Spacer(Modifier.width(10.dp))
            }
            if (path != "/") {
                TextButton(onClick = {
                    val parent = path.trimEnd('/').substringBeforeLast('/').ifBlank { "/" }
                    load(parent)
                }) { Text("上一级", color = Gold, fontSize = 14.sp) }
            }
            TextButton(onClick = { sort = (sort + 1) % 3 }) {
                Text(
                    when (sort) {
                        1 -> "按时间"
                        2 -> "按大小"
                        else -> "按名称"
                    },
                    color = Gold, fontSize = 14.sp
                )
            }
            TextButton(onClick = { load(path) }) { Text("刷新", color = Gold, fontSize = 14.sp) }
            TextButton(onClick = { state.navigate(Screen.Config) }) {
                Text("回设置", color = Gold, fontSize = 14.sp)
            }
        }

        if (source.isBlank()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("还没配网盘：到设置里填 AList 地址或 WebDAV 地址", color = TextDim, fontSize = 15.sp)
            }
            return@Column
        }

        if (note.isNotBlank()) {
            Text(
                note,
                color = Color(0xFFE09A72),
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = Ui.pagePad, vertical = 4.dp)
            )
        }

        if (entries.isEmpty() && !loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("这个目录是空的", color = TextDim, fontSize = 15.sp)
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = Ui.pagePad, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(shown) { entry ->
                    DriveRow(entry) {
                        if (entry.dir) {
                            load(entry.path)
                        } else if (entry.isVideo) {
                            play(entry)
                        } else {
                            note = "「${entry.name}」不是视频文件"
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DriveRow(entry: DriveEntry, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (focused) Color(0xFF24242C) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = if (entry.dir) "📁" else if (entry.isVideo) "🎞" else "📄",
            fontSize = 14.sp,
            modifier = Modifier.width(26.dp)
        )
        Text(
            text = entry.name,
            color = if (entry.dir || entry.isVideo) TextMain else TextDim,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(entry.sizeText, color = TextDim, fontSize = 12.sp)
    }
}

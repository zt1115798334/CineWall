package com.cinewall.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cinewall.tv.AppState
import com.cinewall.tv.Screen
import com.cinewall.tv.tag
import com.cinewall.tv.data.Vod
import com.cinewall.tv.data.WallRow
import kotlinx.coroutines.delay

@Composable
fun WallScreen(state: AppState) {
    val listState = rememberLazyListState()
    // 每行第一张卡的 FocusRequester：从详情返回时把焦点还给「刚看的那一行」
    val rowRequests = remember { mutableMapOf<String, FocusRequester>() }

    LaunchedEffect(state.rows.size) {
        if (state.rows.isEmpty()) return@LaunchedEffect
        val target = state.takeFocus(Screen.Wall.tag)
        val index = state.rows.indexOfFirst { it.title == target?.rowKey }
            .takeIf { it >= 0 } ?: 0
        // 「继续观看」占两个 item（标题 + 行），所以真实行号要加偏移
        val offset = if (state.history.isNotEmpty()) 2 else 0
        runCatching { listState.scrollToItem(offset + index) }
        delay(80)
        // 无论是否带着返回目标，都要把焦点落下来：电视上没有焦点环等于遥控器失灵
        rowRequests[state.rows[index].title]?.let { runCatching { it.requestFocus() } }
    }

    Column(Modifier.fillMaxSize().background(Bg)) {
        Header(state)

        if (state.sites.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = Ui.pagePad),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(state.sites) { site ->
                    Pill(site.name) { state.openCategory(site) }
                }
            }
            Spacer(Modifier.height(6.dp))
        }

        if (state.loading) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(3.dp),
                color = Gold,
                trackColor = CardBg
            )
        }

        if (state.rows.isEmpty() && state.history.isEmpty()) {
            EmptyWall(state)
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = Ui.pagePad)
            ) {
                if (state.history.isNotEmpty()) {
                    item {
                        Row(
                            modifier = Modifier.padding(start = Ui.pagePad, top = 6.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("继续观看", color = Gold, fontSize = if (Ui.compact) 15.sp else 18.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.width(10.dp))
                            Text("${state.history.size} 条", color = TextDim, fontSize = 12.sp)
                        }
                    }
                    item {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = Ui.pagePad),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            items(state.history) { entry ->
                                PosterCard(
                                    vod = entry.toVod().copy(remarks = entry.progressText()),
                                    width = Ui.rowCard
                                ) { state.resume(entry) }
                            }
                        }
                    }
                }
                items(state.rows) { row ->
                    val firstCard = remember(row.title) { FocusRequester() }
                    SideEffect { rowRequests[row.title] = firstCard }
                    WallRowBlock(row, firstCardFocus = firstCard) { vod ->
                        // 影视仓的动线：点片先进「这部片在哪些源」，选源后才进详情看剧集
                        state.openSources(vod, row.site, rowKey = row.title, origin = Screen.Wall)
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(state: AppState) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Ui.pagePad, vertical = Ui.headerPadY),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("CineWall", color = Gold, fontSize = Ui.headerSp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(12.dp))
        Text("影壁", color = TextDim, fontSize = 15.sp)
        if (state.wallEnhanced) {
            Spacer(Modifier.width(8.dp))
            Text("· 增强墙", color = Gold, fontSize = 12.sp)
        }
        Spacer(Modifier.weight(1f))
        Text(
            text = state.status,
            color = TextDim,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false).widthIn(max = 440.dp)
        )
        Spacer(Modifier.weight(1f))
        Spacer(Modifier.width(16.dp))
        TextButton(onClick = { state.navigate(Screen.Search) }) {
            Text("搜索", color = Gold, fontSize = 14.sp)
        }
        TextButton(onClick = { state.navigate(Screen.Library) }) {
            Text("收藏 · 历史", color = Gold, fontSize = 14.sp)
        }
        TextButton(onClick = { state.navigate(Screen.Config) }) {
            Text("设置", color = Gold, fontSize = 14.sp)
        }
    }
}

@Composable
private fun EmptyWall(state: AppState) {
    // 首启不再往用户脸上糊「两个地址」的教程：空态只留一句指向设置的话，
    // 具体填什么在「设置」页里讲。没有可聚焦元素时遥控器等于失灵，所以这里自己落一次焦点。
    val enter = remember { FocusRequester() }
    LaunchedEffect(state.sites.isEmpty()) {
        if (state.sites.isEmpty()) {
            delay(120)
            runCatching { enter.requestFocus() }
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = Ui.pagePad, vertical = if (Ui.compact) 14.dp else 24.dp)) {
        Text("影视墙还是空的", color = TextMain, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(10.dp))
        Text("去「设置」里挑一个源就能出墙：饭太硬的 TVBox 接口，或你自建的 MediaFusion 增强服务。", color = TextDim, fontSize = 14.sp)
        Spacer(Modifier.height(18.dp))
        TextButton(onClick = { state.navigate(Screen.Config) }, modifier = Modifier.focusRequester(enter)) {
            Text("打开设置", color = Gold, fontSize = 15.sp)
        }
    }
}

@Composable
private fun WallRowBlock(row: WallRow, firstCardFocus: FocusRequester, onOpen: (Vod) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        // 聚合墙按屏切成多行铺成网格，续行不重复挂标题（只留第一行的「全部影片 · N 部」）。
        if (row.title.isNotBlank()) {
            Row(
                modifier = Modifier.padding(start = Ui.pagePad, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 标题里已经写了总片数，不再挂「本行 N 部」——聚合墙的行只是分屏切片，
                // 标 12 部会让人以为这面墙只有 12 部。
                Text(row.title, color = TextMain, fontSize = if (Ui.compact) 15.sp else 18.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = Ui.pagePad),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            itemsIndexed(row.items) { index, vod ->
                PosterCard(
                    vod = vod,
                    modifier = if (index == 0) Modifier.focusRequester(firstCardFocus) else Modifier
                ) { onOpen(vod) }
            }
        }
    }
}

package com.cinewall.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cinewall.tv.AppState
import com.cinewall.tv.Screen
import com.cinewall.tv.tag
import com.cinewall.tv.data.HistoryEntry
import com.cinewall.tv.data.Vod
import kotlinx.coroutines.delay

/** 卡片之间的横向间隙，列数计算与 Row 布局必须用同一个值。 */
private val CardGap = 12.dp

/**
 * 影视墙的列数：按当前可用宽度算出「一屏能排下几张」。
 * 这里不再有横向滚动——一行就是一屏，多出来的片落到下一行（纵向继续），
 * 所以列数是整面墙的核心参数，放大字体/换屏幕都会重算。
 */
@Composable
private fun wallColumns(maxWidth: Dp): Int {
    val usable = (maxWidth - Ui.pagePad * 2).coerceAtLeast(CardGap)
    val cols = ((usable + CardGap) / (Ui.wallMin + CardGap)).toInt()
    return cols.coerceIn(2, 9)
}

@Composable
fun WallScreen(state: AppState) {
    val listState = rememberLazyListState()
    // 每行第一张卡的 FocusRequester：从详情返回时把焦点还给「刚看的那一行」。
    // 用行号而不是标题做键 —— 聚合墙会被切成多屏，多屏共用同一个标题。
    val rowRequests = remember { mutableMapOf<Int, FocusRequester>() }
    // 首次铺墙只定位一次（见下方 LaunchedEffect），续页不再打断滚动位置
    val locateOnce = remember { booleanArrayOf(false) }

    Column(Modifier.fillMaxSize().background(Bg)) {
        Header(state)

        if (state.loading) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(3.dp),
                color = Gold,
                trackColor = CardBg
            )
        }

        if (state.rows.isEmpty() && state.history.isEmpty()) {
            // 正在拉墙时先铺骨架，别让用户对着一句「影视墙还是空的」以为接口坏了
            if (state.loading) WallSkeleton() else EmptyWall(state)
        } else {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val columns = wallColumns(maxWidth)
                // 先按列数把每行的片切成「一屏一份」：每个 chunk 就是屏幕上的一行卡片
                val historyChunks = remember(state.history, columns) { state.history.chunked(columns) }
                val rowChunks = remember(state.rows, columns) { state.rows.map { it.items.chunked(columns) } }

                // 只定位一次：带返回目标时定位到那一行，否则定位到顶。
                // 续页（rows 变长）不能重跑，否则用户滚到底部触发加载后会被弹回第一行。
                LaunchedEffect(state.rows.size, columns) {
                    if (state.rows.isEmpty()) { locateOnce[0] = false; return@LaunchedEffect }
                    val target = state.takeFocus(Screen.Wall.tag)
                    if (target == null && locateOnce[0]) return@LaunchedEffect
                    locateOnce[0] = true
                    val index = state.rows.indexOfFirst { it.title == target?.rowKey }
                        .takeIf { it >= 0 } ?: 0
                    // 行不再是一个 item 而是一屏一个 item，偏移要按 chunk 数累加
                    var offset = 0
                    if (state.history.isNotEmpty()) offset += 1 + historyChunks.size
                    for (i in 0 until index) offset += rowChunks.getOrNull(i)?.size ?: 0
                    runCatching { listState.scrollToItem(offset) }
                    delay(80)
                    // 无论是否带着返回目标，都要把焦点落下来：电视上没有焦点环等于遥控器失灵
                    rowRequests[index]?.let { runCatching { it.requestFocus() } }
                }

                // 滚到接近底部就自动续页：影视仓/FongMi 的首页是"无限下拉"，
                // 用户不用去找按钮，滚到底自然有下一批货上来。
                LaunchedEffect(listState) {
                    snapshotFlow {
                        val info = listState.layoutInfo
                        (info.visibleItemsInfo.lastOrNull()?.index ?: -1) to info.totalItemsCount
                    }.collect { (last, total) ->
                        if (total > 0 && last >= total - 2) state.loadMoreWall()
                    }
                }

                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = Ui.pagePadY)
                ) {                    if (state.history.isNotEmpty()) {
                        item(key = "history-title") {
                            Row(
                                modifier = Modifier.padding(start = Ui.pagePad, top = 6.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("继续观看", color = Gold, fontSize = if (Ui.compact) 15.sp else 18.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.width(10.dp))
                                Text("${state.history.size} 条", color = TextDim, fontSize = 12.sp)
                            }
                        }
                        itemsIndexed(historyChunks, key = { i, _ -> "history-$i" }) { _, chunk ->
                            HistoryGridRow(chunk, columns) { entry -> state.resume(entry) }
                        }
                    }

                    state.rows.forEachIndexed { rowIndex, row ->
                        val chunks = rowChunks.getOrNull(rowIndex).orEmpty()
                        val firstCard = rowRequests.getOrPut(rowIndex) { FocusRequester() }
                        // key 一律走 uid（+行号兜底）：聚合行切成多屏后 site/title 完全相同
                        val rowUid = row.uid.ifBlank { "row$rowIndex|${row.site.key}|${row.title}" }
                        itemsIndexed(chunks, key = { ci, _ -> "$rowUid#$ci" }) { ci, chunk ->
                            Column(Modifier.fillMaxWidth()) {
                                // 标题只挂在这一屏（第一个 chunk）上，后续续屏直接接着排片
                                if (ci == 0 && row.title.isNotBlank()) {
                                    Row(
                                        modifier = Modifier.padding(start = Ui.pagePad, top = 10.dp, bottom = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            row.title,
                                            color = TextMain,
                                            fontSize = if (Ui.compact) 15.sp else 18.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                                // 影视仓的动线：点片先进「这部片在哪些源」，选源后才进详情看剧集
                                GridRow(
                                    items = chunk,
                                    columns = columns,
                                    firstFocus = if (ci == 0) firstCard else null
                                ) { vod ->
                                    state.openSources(vod, row.site, rowKey = row.title, origin = Screen.Wall)
                                }
                            }
                        }
                    }

                    // 墙底：影视仓/FongMi 首页那种「一直往下滚一直有货」的续页入口。
                    // 滚到这里自动翻下一页，同时留一个可点的按钮兜底（遥控器焦点能落上去）。
                    item(key = "wall-more") {
                        WallMoreFooter(state)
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
        if (state.sites.isNotEmpty()) {
            TextButton(onClick = { state.sites.firstOrNull()?.let { state.openCategory(it) } }) {
                Text("分类", color = Gold, fontSize = 14.sp)
            }
        }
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
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { state.navigate(Screen.Config) }, modifier = Modifier.focusRequester(enter)) {
                Text("打开设置", color = Gold, fontSize = 15.sp)
            }
            Spacer(Modifier.width(10.dp))
            TextButton(onClick = { state.boot() }) {
                Text("重新加载", color = Gold, fontSize = 15.sp)
            }
        }
    }
}

/**
 * 一屏一行：卡片均分整行宽度，不满一屏时用等宽空白补齐，
 * 保证每行左边缘对齐、上下两行的卡片宽度完全一致（不会因为片数不同而变宽变窄）。
 */
@Composable
private fun GridRow(
    items: List<Vod>,
    columns: Int,
    firstFocus: FocusRequester?,
    onOpen: (Vod) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Ui.pagePad, vertical = if (Ui.compact) 5.dp else 7.dp),
        horizontalArrangement = Arrangement.spacedBy(CardGap)
    ) {
        items.forEachIndexed { index, vod ->
            val cell = Modifier.weight(1f)
            PosterCard(
                vod = vod,
                modifier = if (index == 0 && firstFocus != null) cell.focusRequester(firstFocus) else cell,
                width = null
            ) { onOpen(vod) }
        }
        repeat((columns - items.size).coerceAtLeast(0)) { Spacer(Modifier.weight(1f)) }
    }
}

@Composable
private fun HistoryGridRow(entries: List<HistoryEntry>, columns: Int, onOpen: (HistoryEntry) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Ui.pagePad, vertical = if (Ui.compact) 4.dp else 6.dp),
        horizontalArrangement = Arrangement.spacedBy(CardGap)
    ) {
        entries.forEach { entry ->
            PosterCard(
                vod = entry.toVod().copy(remarks = entry.progressText()),
                modifier = Modifier.weight(1f),
                width = null
            ) { onOpen(entry) }
        }
        repeat((columns - entries.size).coerceAtLeast(0)) { Spacer(Modifier.weight(1f)) }
    }
}

/**
 * 墙底的续页条：滚到底会自动续（见上面 snapshotFlow），这里再留一个可聚焦的按钮，
 * 遥控器用户也能手动续页 —— 电视上没有按钮就只剩"滚不动"，会以为墙到底了。
 */
@Composable
private fun WallMoreFooter(state: AppState) {
    val focus = remember { FocusRequester() }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Ui.pagePad, vertical = if (Ui.compact) 10.dp else 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = when {
                state.wallLoadingMore -> "正在加载更多片…"
                state.wallCanMore -> "下面还能继续加载"
                else -> "已经到底了 · 共 ${state.rows.sumOf { it.items.size }} 部片"
            },
            color = TextDim,
            fontSize = 13.sp
        )
        if (state.wallCanMore) {
            Spacer(Modifier.height(6.dp))
            TextButton(
                onClick = { state.loadMoreWall() },
                modifier = Modifier.focusRequester(focus)
            ) {
                Text(
                    text = if (state.wallLoadingMore) "加载中…" else "加载更多（下一页）",
                    color = Gold,
                    fontSize = 14.sp
                )
            }
        }
    }
}

/** 骨架屏：列数与真实墙面一致，加载完墙时不会出现「位置一抖」的错觉。 */
@Composable
private fun WallSkeleton() {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = wallColumns(maxWidth)
        Column(Modifier.fillMaxWidth().padding(horizontal = Ui.pagePad, vertical = Ui.pagePadY)) {
            Box(
                Modifier
                    .width(200.dp)
                    .height(18.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(CardBg)
            )
            Spacer(Modifier.height(14.dp))
            repeat(2) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(CardGap)
                ) {
                    repeat(columns) {
                        Box(
                            Modifier
                                .weight(1f)
                                .aspectRatio(2f / 3f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(CardBg)
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
            Text("正在拉取影视墙…", color = TextDim, fontSize = 12.sp)
        }
    }
}

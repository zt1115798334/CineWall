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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cinewall.tv.AppState
import com.cinewall.tv.Screen
import com.cinewall.tv.tag
import com.cinewall.tv.data.HistoryEntry
import com.cinewall.tv.data.TvSite
import com.cinewall.tv.data.WallRow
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

    // 壁纸（设置里的「壁纸源」）：压到很暗垫在墙后面，只做氛围，不抢海报的注意力
    Box(Modifier.fillMaxSize().background(Bg)) {
        if (state.wallpaperUrl.isNotBlank()) {
            coil.compose.AsyncImage(
                model = state.wallpaperUrl,
                contentDescription = null,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                alpha = 0.32f,
                modifier = Modifier.fillMaxSize()
            )
        }
        WallBody(state, listState, rowRequests, locateOnce)
    }
}

@Composable
private fun WallBody(
    state: AppState,
    listState: androidx.compose.foundation.lazy.LazyListState,
    rowRequests: MutableMap<Int, FocusRequester>,
    locateOnce: BooleanArray
) {
    Column(Modifier.fillMaxSize()) {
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
                // 影视仓/FongMi 的首页是「全站混排一片连下去」，不是按站点分段的抽屉。
                // flat 模式下先把所有站的货合成一条流（跨站同名并成一张卡，各源记进 sourceKeys），
                // 再按列数切屏；点任意一张卡照样先进「这部片在哪些源」。
                val flat = state.wallFlat
                val historyChunks = remember(state.history, columns) { state.history.chunked(columns) }
                val flatCells = remember(state.rows, flat) { if (flat) flattenRows(state.rows) else emptyList() }
                val flatChunks = remember(flatCells, columns) { if (flat) flatCells.chunked(columns) else emptyList() }
                // 非 flat 时按站点分行（保留旧动线：想按源铺开的人可以在设置里切回来）
                val rowChunks = remember(state.rows, columns, flat) {
                    if (flat) emptyList() else state.rows.map { it.items.chunked(columns) }
                }
                val flatRequests = remember { mutableMapOf<Int, FocusRequester>() }

                // 只定位一次：带返回目标时定位到那一行，否则定位到顶。
                // 续页（rows 变长）不能重跑，否则用户滚到底部触发加载后会被弹回第一行。
                LaunchedEffect(state.rows.size, columns, flat) {
                    if (state.rows.isEmpty()) { locateOnce[0] = false; return@LaunchedEffect }
                    val target = state.takeFocus(Screen.Wall.tag)
                    if (target == null && locateOnce[0]) return@LaunchedEffect
                    locateOnce[0] = true
                    // 继续观看那一块永远在最上面，偏移先把它跨过去
                    var offset = 0
                    if (state.history.isNotEmpty()) offset += 1 + historyChunks.size
                    val index: Int
                    if (flat) {
                        // 从详情返回：按片名找回它落在第几屏，找不到就回顶
                        val hit = target?.let { t -> flatChunks.indexOfFirst { ch -> ch.any { normName(it.second.name) == normName(t.rowKey) } } } ?: -1
                        index = hit.coerceAtLeast(0)
                        runCatching { listState.scrollToItem(offset + index) }
                        delay(80)
                        flatRequests[index]?.let { runCatching { it.requestFocus() } }
                    } else {
                        index = state.rows.indexOfFirst { it.title == target?.rowKey }.takeIf { it >= 0 } ?: 0
                        for (i in 0 until index) offset += rowChunks.getOrNull(i)?.size ?: 0
                        runCatching { listState.scrollToItem(offset) }
                        delay(80)
                        rowRequests[index]?.let { runCatching { it.requestFocus() } }
                    }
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
                            HistoryGridRow(
                                chunk,
                                columns,
                                patch = { vod -> state.withPoster(vod) },
                                onLongPress = { entry ->
                                    state.removeHistory(entry)
                                    state.toast("已从观看记录删掉「${entry.name}」")
                                }
                            ) { entry -> state.resume(entry) }
                        }
                    }

                    if (flat) {
                        // 一屏一条 item：LazyColumn 只认 item/items，不能在外面直接 forEach，
                        // 否则 GridRow 落在非 @Composable 上下文里编译不过。
                        itemsIndexed(flatChunks, key = { i, _ -> "flat-$i" }) { chunkIndex, chunk ->
                            val req = flatRequests.getOrPut(chunkIndex) { FocusRequester() }
                            GridRow(
                                items = chunk.map { it.second },
                                columns = columns,
                                firstFocus = req,
                                onLongPress = { vod -> state.quickToggleFavorite(vod) }
                            ) { vod ->
                                // 卡上的 vod 已带上全部源站（sourceKeys），openSources 会先把它们摆出来
                                val site = chunk.firstOrNull { it.second.id == vod.id && it.second.name == vod.name }?.first
                                    ?: chunk.first().first
                                state.openSources(vod, site, rowKey = vod.name, origin = Screen.Wall)
                            }
                        }
                    } else state.rows.forEachIndexed { rowIndex, row ->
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
                                    firstFocus = if (ci == 0) firstCard else null,
                                    onLongPress = { vod -> state.quickToggleFavorite(vod, row.site) }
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
        Spacer(Modifier.width(16.dp))
        // 状态行是这页信息量最大的一行（「N 部片 · M 源 · 加载中」），
        // 之前用 weight(1f,fill=false)+宽上限，被两侧 Spacer 挤到只剩两百多 dp，
        // 真机上永远显示成「后台刷新：已出…」。现在剩余宽度全给它，靠右对齐。
        Text(
            text = state.status,
            color = TextDim,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(16.dp))
        if (state.sites.isNotEmpty()) {
            TextButton(onClick = { state.sites.firstOrNull()?.let { state.openCategory(it) } }) {
                Text("分类", color = Gold, fontSize = 14.sp)
            }
        }
        TextButton(onClick = { state.navigate(Screen.Live) }) {
            Text("直播", color = Gold, fontSize = 14.sp)
        }
        TextButton(onClick = { state.navigate(Screen.Search) }) {
            Text("搜索", color = Gold, fontSize = 14.sp)
        }
        TextButton(onClick = { state.navigate(Screen.Library) }) {
            Text("收藏 · 历史", color = Gold, fontSize = 14.sp)
        }
        TextButton(onClick = { state.navigate(Screen.Drive) }) {
            Text("网盘", color = Gold, fontSize = 14.sp)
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
    onLongPress: ((Vod) -> Unit)? = null,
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
                width = null,
                onLongPress = onLongPress?.let { cb -> { cb(vod) } }
            ) { onOpen(vod) }
        }
        repeat((columns - items.size).coerceAtLeast(0)) { Spacer(Modifier.weight(1f)) }
    }
}

@Composable
private fun HistoryGridRow(
    entries: List<HistoryEntry>,
    columns: Int,
    /** 补图钩子：历史记录里 pic 为空时按片名从海报库取（详见 AppState.withPoster）。 */
    patch: (Vod) -> Vod = { it },
    onLongPress: ((HistoryEntry) -> Unit)? = null,
    onOpen: (HistoryEntry) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Ui.pagePad, vertical = if (Ui.compact) 4.dp else 6.dp),
        horizontalArrangement = Arrangement.spacedBy(CardGap)
    ) {
        entries.forEach { entry ->
            PosterCard(
                vod = patch(entry.toVod()).copy(remarks = entry.progressText()),
                modifier = Modifier.weight(1f),
                width = null,
                onLongPress = onLongPress?.let { cb -> { cb(entry) } }
            ) { onOpen(entry) }
        }
        repeat((columns - entries.size).coerceAtLeast(0)) { Spacer(Modifier.weight(1f)) }
    }
}

/**
 * 片名归一：去掉空格、标点、大小写差异，只留字母数字与汉字。
 * 「名侦探柯南」「名侦探柯南 」在墙上应该是同一部片，而不是两张海报。
 */
private fun normName(s: String): String =
    s.lowercase().filter { it.isLetterOrDigit() }

/**
 * 把「按站点的行」摊成「一条混排流」——影视仓首页就是这么铺的：
 * 不告诉用户这部片是哪个站来的，直接把所有站的最新货堆在一起；
 * 跨站同名片只留一张，但把每个来源都记进 sourceKeys（卡片角标「N 源」，
 * 点进去的选源页也直接用这份清单，不用等 search 接口）。
 */
private fun flattenRows(rows: List<WallRow>): List<Pair<TvSite, Vod>> {
    val index = HashMap<String, Int>()
    val out = ArrayList<Pair<TvSite, Vod>>()
    // publishWall 交付给界面的其实只有「聚合行切成的多屏」（每段 aggregate=true），
    // 站点原行留在 wallSources 里。所以这里不能把 aggregate 行排除掉：
    // 非聚合行优先，没有就退回聚合行——否则整面墙会被判成空。
    val source = rows.filter { !it.aggregate }.ifEmpty { rows }
    source.forEach { row ->
        row.items.forEach { vod ->
            val key = normName(vod.name).ifEmpty { vod.id }
            val at = index[key]
            if (at == null) {
                index[key] = out.size
                out.add(row.site to vod.copy(sourceKeys = listOf(row.site.key), sourceCount = 1))
            } else {
                val (site, base) = out[at]
                if (!base.sourceKeys.contains(row.site.key)) {
                    val merged = base.copy(
                        sourceKeys = base.sourceKeys + row.site.key,
                        sourceCount = base.sourceKeys.size + 1,
                        // 有图的源优先：一张真海报 > 十张首字占位
                        pic = base.pic.ifBlank { vod.pic },
                        backdrop = base.backdrop.ifBlank { vod.backdrop },
                        score = base.score.ifBlank { vod.score }
                    )
                    out[at] = site to merged
                }
            }
        }
    }
    return out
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

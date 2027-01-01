package com.cinewall.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.cinewall.tv.data.Filters
import com.cinewall.tv.data.VodClass
import kotlinx.coroutines.delay

@Composable
fun CategoryScreen(state: AppState) {
    BackHandler { state.navigate(Screen.Wall) }

    val site = state.browseSite
    if (site == null) {
        state.navigate(Screen.Wall)
        return
    }
    val classes = state.siteClasses[site.key].orEmpty()
    val gridState = rememberLazyGridState()
    // 每张卡的 FocusRequester：从详情返回时把焦点还给「刚打开的那张」
    val itemRequests = remember { mutableMapOf<String, FocusRequester>() }

    LaunchedEffect(state.browseItems.size, state.browseClass?.typeId) {
        if (state.browseItems.isEmpty()) return@LaunchedEffect
        val target = state.takeFocus(Screen.Category.tag)
        val index = state.browseItems
            .indexOfFirst { "${site.key}|${it.id}" == target?.itemKey }
            .takeIf { it >= 0 } ?: 0
        if (index > 0) {
            runCatching { gridState.scrollToItem(index) }
            delay(60)
        }
        val key = "${site.key}|${state.browseItems[index].id}"
        itemRequests[key]?.let { runCatching { it.requestFocus() } }
    }

    // 滚到接近底部时自动加载下一页
    val needMore by remember {
        derivedStateOf {
            val last = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            last >= state.browseItems.size - 6
        }
    }
    LaunchedEffect(needMore, state.browseItems.size) {
        if (needMore && state.browseItems.isNotEmpty()) state.loadMoreCategory()
    }

    Column(Modifier.fillMaxSize().background(Bg)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Ui.pagePad, vertical = Ui.headerPadY),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(site.name, color = Gold, fontSize = Ui.headerSp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(12.dp))
            Text(
                text = state.browseClass?.typeName.orEmpty(),
                color = TextMain,
                fontSize = 15.sp
            )
            Spacer(Modifier.width(16.dp))
            Text(
                text = if (state.browseItems.isEmpty() && (state.browseLoading || state.browseClassesLoading)) {
                    "正在加载…"
                } else {
                    "第 ${state.browsePage} 页 · ${state.browseItems.size} 部"
                },
                color = TextDim,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.weight(1f))
            if (state.browseLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.width(22.dp).height(22.dp),
                    color = Gold,
                    strokeWidth = 2.dp
                )
                Spacer(Modifier.width(12.dp))
            }
            TextButton(onClick = { state.navigate(Screen.Wall) }) {
                Text("返回影视墙", color = Gold, fontSize = 14.sp)
            }
        }

        if (classes.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = Ui.pagePad),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(classes) { cls ->
                    ClassPill(cls, state.browseClass?.typeId == cls.typeId) { state.selectClass(cls) }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        // 筛选条（影视仓分类页那排「地区/年份/类型」）：配置里带 filters 才出现
        val filterGroups = state.browseFilterGroups
        if (filterGroups.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = Ui.pagePad),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 「清除」放最前面：筛选条是横向滚动的，排在几十个胶囊最后面时
                // 用户得一路滑到尾巴才找得到，等于没有这个入口。
                val summary = Filters.summary(state.browseFilter)
                if (summary.isNotEmpty()) {
                    item {
                        TextButton(onClick = { state.clearFilters() }) {
                            Text("清除（$summary）", color = Gold, fontSize = 12.sp)
                        }
                    }
                }
                filterGroups.forEach { group ->
                    item {
                        Text(group.name, color = TextDim, fontSize = 12.sp)
                    }
                    items(group.values, key = { "${group.key}|${it.v}" }) { value ->
                        val picked = state.browseFilter[group.key]
                        val selected = if (value.v.isBlank()) picked.isNullOrBlank() else picked == value.v
                        Pill(value.n, selected = selected) { state.selectFilter(group.key, value.v) }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        if (state.browseItems.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val classesMissing = classes.isEmpty()
                    val failing = state.browseError != null || state.browseClassesError != null
                    Text(
                        text = when {
                            state.browseLoading || state.browseClassesLoading -> "正在加载…"
                            failing -> (state.browseClassesError ?: state.browseError!!)
                            classesMissing -> "这个源没返回分类"
                            state.browseEmptyClass -> "这个分类站点本身就没放片，换上面别的分类看看"
                            else -> "该分类下没有内容"
                        },
                        color = TextDim,
                        fontSize = 15.sp
                    )
                    if (failing || classesMissing) {
                        Spacer(Modifier.height(12.dp))
                        TextButton(onClick = {
                            if (classesMissing) state.retryClasses() else state.retryCategory()
                        }) {
                            Text("重试", color = Gold, fontSize = 14.sp)
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "也可以返回影视墙换个源；同一部片在别的站往往能播",
                            color = TextDim,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        } else {
            LazyVerticalGrid(
                state = gridState,
                // Adaptive 而非 Fixed(6)：960dp 上仍是 6 列，窄屏自动降列、超宽屏自动增列，
                // 不会出现「6 列挤成 35dp 一条」或「6 列各留 130dp 空白」。
                columns = GridCells.Adaptive(minSize = Ui.gridMin),
                contentPadding = PaddingValues(start = Ui.pagePad, end = Ui.pagePad, top = 10.dp, bottom = Ui.pagePad),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                itemsIndexed(state.browseItems) { _, vod ->
                    val key = "${site.key}|${vod.id}"
                    val requester = remember(key) { FocusRequester() }
                    SideEffect { itemRequests[key] = requester }
                    PosterCard(
                        vod = vod,
                        modifier = Modifier.focusRequester(requester),
                        width = null,
                        onLongPress = { state.quickToggleFavorite(vod, site) }
                    ) {
                        state.openSources(
                            vod, site,
                            rowKey = state.browseClass?.typeId.orEmpty(),
                            origin = Screen.Category
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ClassPill(cls: VodClass, selected: Boolean, onClick: () -> Unit) {
    Pill(cls.typeName, selected = selected, onClick = onClick)
}

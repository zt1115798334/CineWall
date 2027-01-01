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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cinewall.tv.AppState
import com.cinewall.tv.Screen
import com.cinewall.tv.tag
import kotlinx.coroutines.delay

@Composable
fun SearchScreen(state: AppState) {
    BackHandler { state.navigate(Screen.Wall) }
    var query by remember { mutableStateOf(state.searchQuery) }
    // 用户是否真的动过输入框：进页面时的旧关键词不自动搜，免得一进来就打一轮 16 个站
    var typed by remember { mutableStateOf(false) }
    val gridState = rememberLazyGridState()
    val itemRequests = remember { mutableMapOf<String, FocusRequester>() }

    // 边输边搜（影视仓的 FastSearch）：停手 700ms 且至少 2 个字才发请求，
    // 否则每敲一个字母就会对十几个站各打一次接口，反而更慢。
    LaunchedEffect(query) {
        if (!typed) return@LaunchedEffect
        val q = query.trim()
        if (q.length < 2) return@LaunchedEffect
        delay(700)
        if (q == query.trim() && !state.searchLoading) state.runSearch()
    }

    // 从详情返回时，焦点落回刚打开的那张结果卡
    LaunchedEffect(state.searchResults.size) {
        if (state.searchResults.isEmpty()) return@LaunchedEffect
        val target = state.takeFocus(Screen.Search.tag)
        val index = state.searchResults
            .indexOfFirst { "${it.site.key}|${it.vod.id}" == target?.itemKey }
            .takeIf { it >= 0 } ?: 0
        if (index > 0) {
            runCatching { gridState.scrollToItem(index) }
            delay(60)
        }
        val item = state.searchResults[index]
        itemRequests["${item.site.key}|${item.vod.id}"]
            ?.let { runCatching { it.requestFocus() } }
    }

    Column(Modifier.fillMaxSize().background(Bg)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Ui.pagePad, vertical = Ui.headerPadY),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("跨站搜索", color = Gold, fontSize = Ui.headerSp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(16.dp))
            Text(
                text = state.searchInfo,
                color = TextDim,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).widthIn(max = 520.dp)
            )
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { state.navigate(Screen.Wall) }) {
                Text("返回影视墙", color = Gold, fontSize = 14.sp)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Ui.pagePad),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            TextField(
                value = query,
                onValueChange = {
                    query = it
                    typed = true
                    state.updateSearchQuery(it)
                },
                singleLine = true,
                label = { Text("片名 / 关键词") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { state.runSearch() }),
                modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(),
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
                onClick = { state.runSearch() },
                colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Color(0xFF17130E))
            ) {
                Text(if (state.searchLoading) "搜索中…" else "搜索", fontSize = 14.sp)
            }
        }

        // 最近搜索：电视上打字成本太高，能点回来的词比什么都值钱
        if (state.searchHistory.isNotEmpty() && query.isBlank()) {
            Spacer(Modifier.height(8.dp))
            LazyRow(
                contentPadding = PaddingValues(horizontal = Ui.pagePad),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                item {
                    Text("最近搜过", color = TextDim, fontSize = 12.sp)
                }
                items(state.searchHistory, key = { it }) { keyword ->
                    Pill(keyword) {
                        query = keyword
                        typed = true
                        state.updateSearchQuery(keyword)
                        state.runSearch()
                    }
                }
                item {
                    TextButton(onClick = { state.clearSearchHistory() }) {
                        Text("清空", color = TextDim, fontSize = 12.sp)
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        if (state.searchResults.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = when {
                        state.searchLoading -> "正在并发查询各站点…"
                        state.searchInfo.startsWith("没有找到") ->
                            "没搜到。片名去掉「第几季/副标题」再试，或者换个同义词、主演名\n电视上直接点上面的「最近搜过」也更快"
                        else -> "输入关键词后回车或点「搜索」"
                    },
                    color = TextDim,
                    fontSize = 15.sp
                )
            }
        } else {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(minSize = Ui.gridMin),
                contentPadding = PaddingValues(start = Ui.pagePad, end = Ui.pagePad, top = 12.dp, bottom = Ui.pagePad),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(state.searchResults) { item ->
                    val key = "${item.site.key}|${item.vod.id}"
                    val requester = remember(key) { FocusRequester() }
                    SideEffect { itemRequests[key] = requester }
                    PosterCard(
                        vod = item.vod,
                        modifier = Modifier.focusRequester(requester),
                        width = null,
                        onLongPress = { state.quickToggleFavorite(item.vod, item.site) }
                    ) {
                        state.openSources(item.vod, item.site, rowKey = item.site.key, origin = Screen.Search)
                    }
                }
            }
        }
    }
}

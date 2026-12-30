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
import com.cinewall.tv.data.VodClass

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
    val firstCardFocus = remember { FocusRequester() }
    var focusAsked by remember(site.key) { mutableStateOf(false) }

    // 第一页到位后把焦点落到第一张卡，否则遥控器没有焦点就没法滚动
    LaunchedEffect(state.browseItems.size, state.browseClass?.typeId) {
        if (!focusAsked && state.browseItems.isNotEmpty()) {
            focusAsked = true
            runCatching { firstCardFocus.requestFocus() }
        }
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
            modifier = Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(site.name, color = Gold, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(12.dp))
            Text(
                text = state.browseClass?.typeName.orEmpty(),
                color = TextMain,
                fontSize = 15.sp
            )
            Spacer(Modifier.width(16.dp))
            Text(
                text = "第 ${state.browsePage} 页 · ${state.browseItems.size} 部",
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
                contentPadding = PaddingValues(horizontal = 40.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(classes) { cls ->
                    ClassPill(cls, state.browseClass?.typeId == cls.typeId) { state.selectClass(cls) }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        if (state.browseItems.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = if (state.browseLoading) "正在加载…" else "该分类下没有内容",
                    color = TextDim,
                    fontSize = 15.sp
                )
            }
        } else {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(6),
                contentPadding = PaddingValues(start = 40.dp, end = 40.dp, top = 10.dp, bottom = 40.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                itemsIndexed(state.browseItems) { index, vod ->
                    PosterCard(
                        vod = vod,
                        modifier = if (index == 0) Modifier.focusRequester(firstCardFocus) else Modifier,
                        width = 168.dp
                    ) { state.openDetail(vod, site) }
                }
            }
        }
    }
}

@Composable
private fun ClassPill(cls: VodClass, selected: Boolean, onClick: () -> Unit) {
    Pill(cls.typeName, selected = selected, onClick = onClick)
}

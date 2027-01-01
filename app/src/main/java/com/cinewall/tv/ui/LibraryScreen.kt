package com.cinewall.tv.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cinewall.tv.AppState
import com.cinewall.tv.Screen

@Composable
fun LibraryScreen(state: AppState) {
    BackHandler { state.navigate(Screen.Wall) }

    Column(Modifier.fillMaxSize().background(Bg)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Ui.pagePad, vertical = Ui.headerPadY),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("收藏 · 观看记录", color = Gold, fontSize = Ui.headerSp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(16.dp))
            Text(
                text = "历史 ${state.history.size} 条 / 收藏 ${state.favorites.size} 部",
                color = TextDim,
                fontSize = 13.sp
            )
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { state.navigate(Screen.Wall) }) {
                Text("返回影视墙", color = Gold, fontSize = 14.sp)
            }
        }

        if (state.history.isEmpty() && state.favorites.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(horizontal = Ui.pagePad, vertical = if (Ui.compact) 14.dp else 24.dp)) {
                Text("还没有记录", color = TextMain, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Text(
                    "播放任意影片后会自动记录进度；在详情页点「☆ 收藏」即可加入收藏。",
                    color = TextDim,
                    fontSize = 13.sp
                )
            }
            return@Column
        }

        LazyColumn(contentPadding = PaddingValues(bottom = Ui.pagePad)) {
            if (state.history.isNotEmpty()) {
                item {
                    SectionHeader(
                        title = "继续观看",
                        count = "${state.history.size} 条 · 长按单张可删",
                        actionLabel = "清空历史"
                    ) { state.clearHistory() }
                }
                item {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = Ui.pagePad),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        items(state.history) { entry ->
                            PosterCard(
                                vod = state.withPoster(entry.toVod()).copy(remarks = entry.progressText()),
                                width = Ui.rowCard,
                                onClick = { state.resume(entry) },
                                onLongPress = { state.removeHistory(entry) }
                            )
                        }
                    }
                }
            }
            if (state.favorites.isNotEmpty()) {
                item {
                    Spacer(Modifier.height(20.dp))
                    SectionHeader(
                        title = "我的收藏",
                        count = "${state.favorites.size} 部 · 长按可取消收藏",
                        actionLabel = "清空收藏"
                    ) { state.clearFavorites() }
                }
                item {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = Ui.pagePad),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        items(state.favorites) { favorite ->
                            PosterCard(
                                vod = state.withPoster(favorite.toVod()),
                                width = Ui.rowCard,
                                onClick = { state.openDetail(favorite.toVod(), favorite.site.toSite()) },
                                onLongPress = { state.removeFavorite(favorite) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(
    title: String,
    count: String,
    actionLabel: String = "清空历史",
    action: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = Ui.pagePad, end = Ui.pagePad, top = 8.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, color = TextMain, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(10.dp))
        Text(count, color = TextDim, fontSize = 12.sp)
        Spacer(Modifier.weight(1f))
        if (action != null) {
            TextButton(onClick = action) { Text(actionLabel, color = TextDim, fontSize = 12.sp) }
        }
    }
}

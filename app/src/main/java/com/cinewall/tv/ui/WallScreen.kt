package com.cinewall.tv.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.cinewall.tv.Screen
import com.cinewall.tv.AppState
import com.cinewall.tv.data.Vod
import com.cinewall.tv.data.WallRow

@Composable
fun WallScreen(state: AppState) {
    Column(Modifier.fillMaxSize().background(Bg)) {
        Header(state)
        if (state.loading) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(3.dp),
                color = Gold,
                trackColor = CardBg
            )
        }
        if (state.rows.isEmpty()) {
            EmptyWall(state)
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 40.dp)
            ) {
                items(state.rows) { row ->
                    WallRowBlock(row) { vod -> state.openDetail(vod, row.site) }
                }
            }
        }
    }
}

@Composable
private fun Header(state: AppState) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("CineWall", color = Gold, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(12.dp))
        Text("影壁", color = TextDim, fontSize = 15.sp)
        Spacer(Modifier.weight(1f))
        Text(
            text = state.status,
            color = TextDim,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(520.dp)
        )
        Spacer(Modifier.width(16.dp))
        TextButton(onClick = { state.navigate(Screen.Config) }) {
            Text("资源设置", color = Gold, fontSize = 14.sp)
        }
    }
}

@Composable
private fun EmptyWall(state: AppState) {
    Column(Modifier.fillMaxSize().padding(horizontal = 40.dp, vertical = 24.dp)) {
        Text("影视墙还没有内容", color = TextMain, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(10.dp))
        Text(
            "先在「资源设置」里填一个 TVBox type 0/1 接口地址（如饭太硬单仓 JSON），" +
                "或填入你自建 MediaFusion 的 /api/v1/tvbox/config，保存后即可生成海报墙。",
            color = TextDim,
            fontSize = 14.sp
        )
        Spacer(Modifier.height(18.dp))
        TextButton(onClick = { state.navigate(Screen.Config) }) {
            Text("去配置资源接口", color = Gold, fontSize = 14.sp)
        }
    }
}

@Composable
private fun WallRowBlock(row: WallRow, onOpen: (Vod) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Row(
            modifier = Modifier.padding(start = 40.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(row.title, color = TextMain, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(10.dp))
            Text("${row.items.size} 部", color = TextDim, fontSize = 12.sp)
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            items(row.items) { vod -> PosterCard(vod) { onOpen(vod) } }
        }
    }
}

@Composable
private fun PosterCard(vod: Vod, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(targetValue = if (focused) 1.08f else 1f, label = "posterScale")

    Column(
        modifier = Modifier
            .width(158.dp)
            .onFocusChanged { focused = it.isFocused }
            .scale(scale)
            .clip(RoundedCornerShape(10.dp))
            .background(CardBg)
            .border(
                width = if (focused) 2.dp else 0.dp,
                color = if (focused) Gold else Color.Transparent,
                shape = RoundedCornerShape(10.dp)
            )
            .clickable(onClick = onClick)
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(Color(0xFF101014))) {
            AsyncImage(
                model = vod.pic,
                contentDescription = vod.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            if (vod.remarks.isNotBlank()) {
                Text(
                    text = vod.remarks,
                    color = Color.White,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                        .background(Color(0x99000000), RoundedCornerShape(4.dp))
                        .padding(horizontal = 5.dp, vertical = 2.dp)
                )
            }
        }
        Text(
            text = vod.name,
            color = TextMain,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 7.dp, bottom = 9.dp)
        )
    }
}

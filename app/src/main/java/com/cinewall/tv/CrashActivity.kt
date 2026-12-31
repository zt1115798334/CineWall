package com.cinewall.tv

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.cinewall.tv.data.Backup
import com.cinewall.tv.ui.Bg
import com.cinewall.tv.ui.CardBg
import com.cinewall.tv.ui.CineWallTheme
import com.cinewall.tv.ui.Gold
import com.cinewall.tv.ui.TextDim
import com.cinewall.tv.ui.TextMain
import com.cinewall.tv.ui.Ui

/**
 * 崩溃页：把「闪退了」变成一段可以复制的栈。
 * 不做花活——用户此刻只想回到能用的状态，所以主按钮是「重启应用」，
 * 次按钮是「复制崩溃信息」，退出放最后。
 */
class CrashActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        val report = CrashGuard.read(this)
        setContent {
            CineWallTheme {
                CrashUi(report)
            }
        }
    }

    @Composable
    private fun CrashUi(report: String) {
        val context = LocalContext.current
        val text = remember(report) { report.ifBlank { "没有抓到崩溃信息（可能是系统回收了进程）" } }
        val scroll = rememberScrollState()

        Column(
            Modifier.fillMaxSize().background(Bg).padding(horizontal = Ui.pagePad, vertical = Ui.pagePadY)
        ) {
            Text("CineWall 刚刚异常退出", color = Gold, fontSize = Ui.headerSp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(
                "这段信息可以直接发给我；发之前可以先点「复制崩溃信息」。",
                color = TextDim, fontSize = 13.sp
            )
            Spacer(Modifier.height(12.dp))

            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(CardBg)
                    .verticalScroll(scroll)
                    .padding(12.dp)
            ) {
                Text(
                    text = text,
                    color = Color(0xFFD6D6DE),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = {
                        // 重启一个干净的进程：崩溃现场的静态状态不可信
                        val intent = Intent(context, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                        runCatching { context.startActivity(intent) }
                        finish()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Color(0xFF17130E))
                ) { Text("重启应用", fontSize = 14.sp) }

                Button(
                    onClick = { Backup.copyToClipboard(context, text) },
                    colors = ButtonDefaults.buttonColors(containerColor = CardBg, contentColor = Gold)
                ) { Text("复制崩溃信息", fontSize = 14.sp) }

                TextButton(
                    onClick = {
                        CrashGuard.clear(context)
                        finish()
                    }
                ) { Text("清除并退出", color = TextDim, fontSize = 13.sp) }

                Spacer(Modifier.weight(1f))
                Text("CineWall ${BuildConfig.VERSION_NAME}", color = TextDim, fontSize = 12.sp)
            }
        }
    }
}

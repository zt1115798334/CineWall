package com.cinewall.tv

import android.app.PictureInPictureParams
import android.content.Context
import android.content.res.Configuration
import android.media.AudioManager
import android.os.Bundle
import android.view.KeyEvent
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UriUtil
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.cinewall.tv.data.Decode
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.upstream.BandwidthMeter
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.cinewall.tv.data.CmsClient
import com.cinewall.tv.data.DanLine
import com.cinewall.tv.data.Danmaku
import com.cinewall.tv.data.HistoryEntry
import com.cinewall.tv.data.Library
import com.cinewall.tv.data.ParseApi
import com.cinewall.tv.data.PlayParser
import com.cinewall.tv.data.PlayerSession
import com.cinewall.tv.data.Store
import com.cinewall.tv.data.Resolver
import com.cinewall.tv.data.SessionSite
import com.cinewall.tv.data.SessionSource
import com.cinewall.tv.data.SpiderRuntime
import com.cinewall.tv.data.SubtitleTrans
import com.cinewall.tv.ui.DanmakuLayer
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * 播放页 —— 控件与流程对齐影视仓的 `activity_play` + `player_vod_control_view`：
 *
 *  · 顶部信息：片名 · 集名、当前线路/源、倍速、系统时间
 *  · 中部进度：可拖的进度条 + 已播/总时长
 *  · 底部操作：上一集 / 播放暂停 / 下一集 / 选集 / 倍速 / 画面比例 / 换源 / 更多
 *  · 播放前走 [Resolver]：网盘直解 → 配置里的 `parses` → 页面直链
 *  · 播放失败把「哪一步不行」写在画面上，不在黑屏里干等
 *  · 播完自动下一集；暂停、退出、切集都落库进度
 */
class PlayerActivity : ComponentActivity() {

    private var player: ExoPlayer? = null
    private var entry: HistoryEntry? = null
    private var ticker: Job? = null

    private val sessionState = mutableStateOf<PlayerSession?>(null)
    private val titleState = mutableStateOf("")
    private val lineIndexState = mutableIntStateOf(0)
    private val episodeIndexState = mutableIntStateOf(0)

    private val resolving = mutableStateOf(false)
    private val errorText = mutableStateOf<String?>(null)
    private val trailText = mutableStateOf("")
    private val showControls = mutableStateOf(true)

    /** 最后一次按键/触摸时间：控制层靠它实现「6 秒无操作自动收起」。 */
    private var lastInteract = System.currentTimeMillis()
    private val speedState = mutableFloatStateOf(1f)   // 进 onCreate 时用 Store 里上次的值覆盖

    /** 跳过片头/片尾（毫秒，0 = 关）。开播时读一次，设置改了下次播放生效。 */
    private var skipIntroMs = 0L
    private var skipOutroMs = 0L

    /** 片尾只跳一次：跳完立刻切下一集，别在最后一集里反复触发。 */
    private var outroDone = false

    /** 长按确认键的临时 2 倍速状态，松手要还原成 [speedBeforeHold]。 */
    private var speedHolding = false
    private var speedBeforeHold = 1f
    /** 顶部 HUD：当前视频分辨率（ExoPlayer 拿到的 Format），空串表示还没拿到。 */
    private val videoSize = mutableStateOf("")
    /** 带宽估计（bps）：ExoPlayer 的 BandwidthMeter 给的滑动估计值，用来判断卡是不是网的问题。 */
    private val bandwidthBps = mutableLongStateOf(0L)
    /** 单集循环：看片头/片尾细节时不想让它自动跳下一集。 */
    private val looping = mutableStateOf(false)
    /** 当前可切换的轨道（音轨/字幕）：ExoPlayer 解出轨道才有内容，点开弹层时读它。 */
    private val tracksState = mutableStateOf<Tracks?>(null)
    /** 外挂字幕地址（srt/ass/vtt）：网盘片九成靠它，内嵌轨道常常是空的。 */
    // 不能在字段初始化里读 Store：那时 Activity 还没 attachBaseContext，this 的 mBase 是 null，
    // getSharedPreferences 直接 NPE，Activity 连创建都完不成（表现就是点播放立刻闪退）。
    // 真实值在 onCreate 里填。
    private val subtitleState = mutableStateOf("")

    /** 弹幕：开关、当前这一集的弹幕、正在拉取/翻译的提示（都在 onCreate 里从设置填充）。 */
    private val danOn = mutableStateOf(true)
    private val danLines = mutableStateOf<List<DanLine>>(emptyList())
    private val danNote = mutableStateOf("")
    private var danApi = ""
    private var danFile = ""
    private var danJob: Job? = null
    /** 字幕翻译：一次性动作，不持久化；翻译出来的 srt 落在 cacheDir/sub。 */
    private val subNote = mutableStateOf("")
    private var subJob: Job? = null

    /** 夸克有没有登录过：错误卡据此决定要不要摆「登录夸克」这个出口。 */
    private val quarkReady = mutableStateOf(false)
    /** 打开播放器那一刻的 Cookie 快照：从登录页回来时和它比，变了就说明刚登录成功。 */
    private var cookieAtOpen = ""
    /** 起播失败自动降级：默认开。三级顺序 = 重试当前线路 → 换下一条线路 → 换下一个源。 */
    private val autoFallback = mutableStateOf(true)
    /** 这一集已经自动救过几次：到 3 次就停手，避免在坏源之间无限打转。 */
    private var rescueCount = 0
    /** 已经去自己的网盘（AList）找过一次兜底片源了没有。 */
    private var alistTried = false
    /** 已经自动试过的线路下标：换线路时跳过它们，别在同一条死线路上来回撞。 */
    private val triedLines = mutableSetOf<Int>()
    /**
     * 解析看门狗。反爬源里 spider 的阻塞 HTTP 请求不响应协程取消，
     * 一旦卡住界面就永远停在「正在解析播放地址…」（真机实测过：秒数一直不涨，返回键才能脱身）。
     * 这里 25 秒后无条件把界面从「解析中」拽回错误卡，给出换线路/换源/返回三个出口。
     */
    private var watchJob: Job? = null
    /** 这次播的是直播频道（不是影片）：失败要把地址记进「上次不通」，成功要清掉。 */
    private var isLiveChannel = false
    private var liveChannelUrl = ""

    /** 上一次自动救火的原因，写在 HUD 上让用户看得见「它替我做了什么」。 */
    private val rescueNote = mutableStateOf("")
    private var bufferingSince = 0L

    /** 遥控左右/上下键、双击屏幕时的即时反馈（1.6 秒自动消失）。 */
    private val gestureHint = mutableStateOf("")
    private var hintJob: Job? = null
    /** 拖动预览的进度（0~1），-1 = 没在拖；用来在底部画一根预览进度条。 */
    private val dragPreview = mutableFloatStateOf(-1f)
    /** 播放手势的首次引导：只弹一次，看过就记进 Store。 */
    private val gestureTip = mutableStateOf(false)
    /** 试看倒计时（秒）。>0 表示这是「长按源行试看」的一次预览，到点自动退出。 */
    private val previewLeft = mutableIntStateOf(0)
    /** 小窗（画中画）里不画任何控制层：那点面积只放画面。 */
    private val inPip = mutableStateOf(false)
    private val audio by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private var rescuing = false
    private val scaleState = mutableIntStateOf(0)      // 同上：默认值会被 Store 覆盖
    private val posMs = mutableLongStateOf(0L)
    private val durMs = mutableLongStateOf(0L)
    private val playing = mutableStateOf(false)
    /** 当前打开的弹层：选集 / 倍速 / 换源 / 更多（线路）。 */
    private val sheet = mutableStateOf<String?>(null)

    private var parses: List<ParseApi> = emptyList()
    private var streamHeader: Map<String, String> = emptyMap()
    /** 最近一次取流的真实 HTTP 状态码。ExoPlayer 的异常只给「Source error」，
     *  真正的 416/403/404 只有 interceptor 看得到，记下来给错误页用人话解释。 */
    @Volatile private var lastStreamCode = 0

    /** 外部传进来的请求头（网盘 WebDAV 的 Basic Auth、直链的 Referer）：Drive/直播页用得上。 */
    private var extraHeader: Map<String, String> = emptyMap()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // 倍速与画面比例跟着上一次走：切集/换片/退出去再进来都保持，不用每次重设
        speedState.floatValue = Store.playSpeed(this)
        scaleState.intValue = Store.playScale(this)
        if (!Store.gestureTipShown(this)) {
            gestureTip.value = true
            lifecycleScope.launch {
                kotlinx.coroutines.delay(7000)
                gestureTip.value = false
                Store.markGestureTipShown(this@PlayerActivity)
            }
        }
        SpiderRuntime.attach(applicationContext)
        // 到这里 Context 才真正可用（见 subtitleState 上面的注释）
        subtitleState.value = Store.subtitleUrl(this)
        danOn.value = Store.danmakuOn(this)
        danApi = Store.danmakuApi(this)
        danFile = Store.danmakuFile(this)
        autoFallback.value = Store.autoFallback(this)
        cookieAtOpen = Store.quarkCookie(this)
        quarkReady.value = cookieAtOpen.isNotBlank()

        previewLeft.intValue = intent.getIntExtra(EXTRA_PREVIEW, 0)
        if (previewLeft.intValue > 0) {
            lifecycleScope.launch {
                while (previewLeft.intValue > 0) {
                    kotlinx.coroutines.delay(1000)
                    previewLeft.intValue -= 1
                }
                if (!isFinishing) finish()
            }
        }
        val url = intent.getStringExtra(EXTRA_URL).orEmpty()
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        isLiveChannel = intent.getBooleanExtra(EXTRA_LIVE, false)
        if (isLiveChannel) liveChannelUrl = url
        entry = Library.entryFromJson(intent.getStringExtra(EXTRA_PROGRESS))
        parses = decodeParses(intent.getStringExtra(EXTRA_PARSES))
        extraHeader = parseHeader(intent.getStringExtra(EXTRA_HEADER).orEmpty())
        val session = PlayerSession.fromJson(intent.getStringExtra(EXTRA_SESSION))
            .takeIf { it != null && (it.lines.isNotEmpty() || it.episode != null) }
        if (url.isBlank() && session?.episode == null) {
            finish()
            return
        }
        sessionState.value = session
        lineIndexState.intValue = session?.lineIndex ?: 0
        episodeIndexState.intValue = session?.episodeIndex ?: 0
        titleState.value = title.ifBlank { session?.vodName.orEmpty() }

        // 带宽估计：HUD 上直接显示，用户能自己区分「源慢」还是「网慢」，不必来问
        val meter = DefaultBandwidthMeter.Builder(this).build()
        meter.addEventListener(Handler(Looper.getMainLooper()), object : BandwidthMeter.EventListener {
            override fun onBandwidthSample(elapsedMs: Int, bytes: Long, bitrateEstimate: Long) {
                bandwidthBps.longValue = bitrateEstimate
            }
        })
        // 解码方式（设置里可切）：老盒子硬解 H.265 直接黑屏，用户能自己退到软解是刚需。
        val renderers = DefaultRenderersFactory(this).setEnableDecoderFallback(true).also { factory ->
            codecSelector(Decode.mode(this))?.let { factory.setMediaCodecSelector(it) }
        }
        // 缓冲倍率（设置页「缓冲时间」）：1/2/3 倍，值越大越抗卡，起播等得久一点
        val buffer = Store.bufferScale(this)
        val loadControl = androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                15_000 * buffer,   // 最低缓冲
                50_000 * buffer,   // 最高缓冲
                1_500 * buffer,    // 足够起播
                2_500 * buffer     // 卡顿后重新起播
            )
            .build()
        val exo = ExoPlayer.Builder(this, renderers)
            .setBandwidthMeter(meter)
            .setLoadControl(loadControl)
            .build()
        player = exo
        exo.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                val raw = error.message.orEmpty()
                // 416 几乎都不是「网络不通」，而是这个文件本身不完整：Matroska 的索引（Cues）
                // 指向的偏移超过了服务器上的实际字节数，取流就被拒。直接把原因写清楚，
                // 免得用户以为是 App 或服务器坏了，一遍遍点重试。
                val code = lastStreamCode
                val hint = when {
                    raw.contains("416") || code == 416 ->
                        "文件在服务器上不完整（播放器要读的位置超出了文件实际大小，通常是没下完/被截断），请重新下载这部片"
                    code == 401 || code == 403 ->
                        "服务器拒绝访问（HTTP $code）：链接签名过期或需要登录，回网盘页退出重登再试"
                    code == 404 ->
                        "服务器上找不到这个文件（HTTP 404），可能被移动或删掉了"
                    code in 500..599 ->
                        "服务器内部错误（HTTP $code），稍后重试或换个线路"
                    error.errorCodeName == "ERROR_CODE_UNSPECIFIED" && raw.isBlank() ->
                        "播放器内部错误"
                    else -> null
                }
                val message = if (hint != null) hint
                else "${error.errorCodeName}：${raw.take(120)}"
                Log.i(TAG, "player error ${error.errorCodeName} ${raw.take(200)}")
                // 直播频道播不动就把这条地址记下来：直播页 526 个频道里死链很多，
                // 不记的话用户每次都得从第一条开始一条条点（这正是上一版最被吐槽的点）。
                if (isLiveChannel && liveChannelUrl.isNotBlank()) {
                    Store.markLiveBad(this@PlayerActivity, liveChannelUrl)
                }
                errorText.value = message
                recover(message)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing.value = isPlaying
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) {
                    if (isLiveChannel && liveChannelUrl.isNotBlank()) {
                        Store.markLiveGood(this@PlayerActivity, liveChannelUrl)
                    }
                    errorText.value = null
                    durMs.longValue = exo.duration.coerceAtLeast(0L)
                    // 播出画面才算成功：到这里才清零，免得「失败→重试→再失败」被当成成功
                    rescueCount = 0
                    rescuing = false
                    triedLines.clear()
                    bufferingSince = 0L
                }
                if (state == Player.STATE_BUFFERING && bufferingSince == 0L) {
                    bufferingSince = System.currentTimeMillis()
                } else if (state != Player.STATE_BUFFERING) {
                    bufferingSince = 0L
                }
                if (state == Player.STATE_ENDED) autoNext()
            }
        })
        exo.setPlaybackSpeed(speedState.floatValue)

        val startMs = session?.startMs?.takeIf { it > 0 } ?: entry?.positionMs ?: 0L
        val startUrl = session?.episode?.url ?: url
        // 网盘/直播是「一个地址 + 一组请求头」，没有集数也没有站点，直接播
        if (startUrl.isNotBlank()) {
            if (session == null) openDirect(startUrl, startMs)
            else openEpisode(lineIndexState.intValue, episodeIndexState.intValue, startMs)
        } else errorText.value = "这条记录没有可用地址"

        startTicker()
        setContent { PlayerUi(exo) }
    }

    // ------------------------------------------------------------------ 播放

    /** 解析并起播某一集。解析链的全部结论都写进 [trailText]，失败时说清卡在哪一步。 */
    /** 直链播放（网盘文件 / 直播频道）：不走 Resolver，也不再依赖收藏历史。 */
    private fun openDirect(url: String, startMs: Long) {
        titleState.value = titleState.value.ifBlank {
            url.substringAfterLast('/').substringBefore('?').ifBlank { "直连播放" }
        }
        resolving.value = false
        errorText.value = null
        trailText.value = if (extraHeader.isEmpty()) "" else "带 ${extraHeader.keys.joinToString("、")} 请求头"
        playStream(url, extraHeader, startMs.coerceAtLeast(0L))
    }

    private fun openEpisode(lineIndex: Int, episodeIndex: Int, startMs: Long = 0L) {
        val session = sessionState.value
        val line = session?.lines?.getOrNull(lineIndex)
        val episode = line?.episodes?.getOrNull(episodeIndex)
        if (episode == null) {
            errorText.value = "没有这一集（线路 ${lineIndex + 1}，第 ${episodeIndex + 1} 集）"
            return
        }
        lineIndexState.intValue = lineIndex
        episodeIndexState.intValue = episodeIndex
        titleState.value = listOfNotNull(session?.vodName, episode.name)
            .joinToString(" ").ifBlank { titleState.value }

        var header = session?.site?.header.orEmpty() + extraHeader
        resolving.value = true
        errorText.value = null
        trailText.value = ""
        watchJob?.cancel()
        watchJob = lifecycleScope.launch {
            delay(15_000)
            if (!resolving.value) return@launch
            resolving.value = false
            errorText.value = "解析超时：这个源 15 秒没给出可播地址"
            Log.i(TAG, "resolve watchdog fired line=${line?.name} url=${episode.url.take(48)}")
            recoverResolveFailure(session, "解析超时")
        }
        lifecycleScope.launch {
            var target = episode.url
            var spiderNote = ""
            val site = session?.site
            Log.i(TAG, "openEpisode site=${site?.name} spider=${site?.spiderApi} line=${line?.name} url=${episode.url.take(48)}")
            // ① 先问 spider：花卷/多多这类站的 vod_play_url 是 base64 指令，不是地址，
            //    只有 spider.playerContent 才能把它换成真地址（影视仓同样是这一步在前）。
            if (site != null && site.spiderApi.isNotBlank()) {
                val pc = runCatching {
                    withTimeoutOrNull(12_000) {
                        SpiderRuntime.playerContent(site.toSite(), line?.name.orEmpty(), episode.url)
                    }
                }.getOrNull()
                val obj = pc?.takeIf { it.trimStart().startsWith("{") }
                    ?.let { runCatching { JSONObject(it) }.getOrNull() }
                if (obj != null) {
                    val url = obj.optString("url")
                    if (url.isNotBlank()) target = url
                    parseHeader(obj.optString("header")).forEach { (k, v) -> header = header + (k to v) }
                    val parse = obj.optInt("parse", 0)
                    spiderNote = when (parse) {
                        1 -> "spider 返回待解析地址"
                        2 -> "spider 返回专用播放器地址"
                        else -> if (url.isNotBlank()) "spider 直接给出地址" else "spider 没有给出地址"
                    }
                    // spider 有时把原因放在 msg 里（例如「还没有配置夸克 Cookie」），
                    // 这句比任何猜测都准，直接透给用户看。
                    val msg = obj.optString("msg")
                    if (msg.isNotBlank()) spiderNote += "（${msg.take(70)}）"
                } else if (!pc.isNullOrBlank()) {
                    // 个别 spider 直接回一个裸地址
                    if (pc.startsWith("http")) target = pc.trim()
                    spiderNote = "spider 返回裸地址"
                }
            }

            val result = Resolver.resolve(
                target, header, parses, this@PlayerActivity,
                builtinFallback = Store.builtinParse(this@PlayerActivity)
            )
            watchJob?.cancel()
            resolving.value = false
            trailText.value = (listOfNotNull(spiderNote.takeIf { it.isNotBlank() }) + result.trail.takeLast(3))
                .joinToString(" ｜ ")
            if (!result.ok) {
                errorText.value = "解析失败：${result.via}"
                Log.i(TAG, "resolve failed for ${episode.url} -> ${result.trail}")
                // 解析失败以前这里直接停住，用户必须自己点「换线路」。
                // 现在和播放器报错走同一条降级链路：换下一条没试过的线路 → 全试完再换源。
                recoverResolveFailure(session, result.via)
                return@launch
            }
            header = header + result.header
            playStream(result.url, header, startMs)
            if (result.url != episode.url) {
                trailText.value = "已通过「${result.via}」解出播放地址"
            }
            rememberCurrent()
        }
    }

    /** spider 的 header 有两种写法：JSON 对象串，或 `Referer=..&User-Agent=..` 这种 query 串。 */
    private fun parseHeader(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        val trimmed = raw.trim()
        return runCatching {
            if (trimmed.startsWith("{")) {
                val obj = JSONObject(trimmed)
                buildMap { obj.keys().forEach { k -> obj.optString(k).takeIf { it.isNotBlank() }?.let { put(k, it) } } }
            } else {
                trimmed.split("&").mapNotNull { pair ->
                    val i = pair.indexOf('=')
                    if (i <= 0) null else pair.substring(0, i) to pair.substring(i + 1)
                }.toMap()
            }
        }.getOrDefault(emptyMap())
    }

    private fun playStream(url: String, header: Map<String, String>, startMs: Long) {
        val exo = player ?: return
        watchJob?.cancel()
        streamHeader = header
        lastStreamCode = 0
        // UA 走设置页（FongMi 的「User-Agent」项）：部分采集源会按 UA 拦流/降清晰度
        val ua = Store.playerUserAgent(this).ifBlank { UA }
        // 用 OkHttp 取流（与 AList 的登录/列目录同一个 HTTP 栈）：DefaultHttpDataSource 底层是
        // HttpURLConnection，对 AList 带 sign 的长直链会 BAD_HTTP_STATUS，而同一个 URL 用 OkHttp
        // 请求就是 200/206（已用 HEAD 探针验证过），所以这里换掉。
        val okHttp = okhttp3.OkHttpClient.Builder()
            // 取流请求逐个打日志：ExoPlayer 只给「BAD_HTTP_STATUS」，真实状态码得自己捞。
            .addInterceptor { chain ->
                val req = chain.request()
                val resp = chain.proceed(req)
                lastStreamCode = resp.code
                Log.i(TAG, "stream http ${resp.code} range=${req.header("Range")} path=${req.url.encodedPath.takeLast(36)}")
                resp
            }
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        val dataSource = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(okHttp)
            .setUserAgent(ua)
            .setDefaultRequestProperties(header)
        // ExoPlayer 靠后缀猜流类型，采集源的 HLS 地址常常没有 .m3u8，猜错就是 UnrecognizedInputFormat。
        // 这里按形态显式给 mimeType，再交给 DefaultMediaSourceFactory——
        // 只有它会顺手把外挂字幕（subtitleConfigurations）合并成一个 MediaSource。
        val isHls = url.contains("m3u8", true) ||
            url.substringBefore('?').lowercase().let { it.endsWith(".m3u") || it.endsWith(".m3u8") }
        val builder = MediaItem.Builder().setUri(url)
        if (isHls) builder.setMimeType(MimeTypes.APPLICATION_M3U8)
        subtitleState.value.trim().takeIf { it.startsWith("http", true) || it.startsWith("file://", true) }?.let { sub ->
            runCatching {
                builder.setSubtitleConfigurations(
                    listOf(
                        MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse(sub))
                            .setMimeType(subtitleMime(sub))
                            .setLanguage("zh")
                            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                            .build()
                    )
                )
            }
        }
        val item = builder.build()
        val source: MediaSource = DefaultMediaSourceFactory(dataSource).createMediaSource(item)
        // 片头跳过：只在「还没看进去」（进度小于片头）时生效，
        // 已经看到 20 分钟的续播不能被推回 90 秒。
        skipIntroMs = Store.skipIntroSec(applicationContext) * 1000L
        skipOutroMs = Store.skipOutroSec(applicationContext) * 1000L
        outroDone = false
        val beginAt = if (skipIntroMs > 0 && startMs < skipIntroMs) skipIntroMs else startMs
        if (beginAt > startMs && beginAt > 0) flashHint("已跳过片头 ${beginAt / 1000} 秒")
        // 网盘/直链排障：ExoPlayer 报 BAD_HTTP_STATUS 时，先用同一个请求头做一次 HEAD 探针，
        // 把真实状态码打进日志，免得只能看到「Source error」这种没信息量的结论。
        runCatching {
            lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val builder = okhttp3.Request.Builder().url(url).head()
                    header.forEach { (k, v) -> builder.header(k, v) }
                    okhttp3.OkHttpClient.Builder().followRedirects(true).build()
                        .newCall(builder.build()).execute().use { r ->
                            Log.i(TAG, "preflight code=${r.code} type=${r.header("content-type")} len=${r.header("content-length")} url=$url")
                        }
                }.onFailure { Log.i(TAG, "preflight fail ${it.javaClass.simpleName}: ${it.message} url=$url") }
            }
        }
        exo.setMediaSource(source, beginAt.coerceAtLeast(0L))
        exo.prepare()
        exo.playWhenReady = true
        loadDanmaku()
    }

    /**
     * 拉这一集的弹幕。
     *
     * 顺序和影视仓一致：按「片名 + 集数」去弹弹Play 搜剧集 → 拉评论。
     * 拉不到就静默留空，绝不因为弹幕源挂了影响看片。
     * 每条弹幕自己的时间轴是相对视频开头的，播放器拖动进度后会自然对上。
     */
    private fun loadDanmaku() {
        danJob?.cancel()
        danLines.value = emptyList()
        if (!danOn.value) {
            danNote.value = ""
            return
        }
        // 兜底：从历史/继续观看直接起播时没有 PlayerSession，也要能按标题搜弹幕，
        // 否则「弹幕/线路/源信息」这些附加功能在续播场景里全部哑掉（真机上踩过）。
        val session = sessionState.value
        val episode = session?.line?.episodes?.getOrNull(episodeIndexState.intValue)
        val vodName = session?.vodName?.ifBlank { titleState.value }.orEmpty().ifBlank { titleState.value }
        val epName = episode?.name.orEmpty()
        val epIdx = if (episode != null) episodeIndexState.intValue else 0
        android.util.Log.i("cinewall", "danTry vod=$vodName ep=$epName idx=$epIdx sess=${session != null}")
        danNote.value = "弹幕加载中…"
        danJob = lifecycleScope.launch {
            val list = Danmaku.load(
                vodName,
                epName,
                epIdx,
                danApi,
                danFile
            )
            android.util.Log.i("cinewall", "danLoaded:${list.size} file=${danFile} api=${danApi}")
            danLines.value = list
            danNote.value = when {
                list.isEmpty() -> "本集没找到弹幕：可在下面贴一个弹幕 xml/json 地址"
                else -> "弹幕 ${list.size} 条"
            }
        }
    }

    /**
     * 载入内置样例弹幕（assets/danmu-sample.xml）。
     *
     * 用途：弹幕源普遍要 AppId/被墙，用户第一次打开很可能「一条都没有」，
     * 这里给一个本地样例，用来确认弹幕开关、字号/透明度/速度这些设置是不是真生效，
     * 也让用户一眼看到弹幕长什么样，不必先去找一个可用的 xml 地址。
     */
    private fun loadSampleDanmaku() {
        val text = try {
            assets.open("danmu-sample.xml").bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            ""
        }
        val list = Danmaku.parse(text)
        android.util.Log.i("cinewall", "danSample:${list.size}")
        danLines.value = list
        danNote.value = if (list.isEmpty()) "样例弹幕没读出来" else "样例弹幕 ${list.size} 条（本地演示）"
        if (list.isNotEmpty() && !danOn.value) {
            danOn.value = true
            Store.saveDanmakuOn(this, true)
        }
    }

    private fun toggleDanmaku() {
        danOn.value = !danOn.value
        Store.saveDanmakuOn(this, danOn.value)
        if (danOn.value) loadDanmaku() else danLines.value = emptyList()
    }

    /**
     * 外挂字幕一键中译（网盘片内嵌字幕基本是外语）。
     *
     * 走 [SubtitleTrans]：下载 → 按时间轴切块 → 分批翻译 → 写 cacheDir 的 srt，
     * 拿到本地文件后以它作外挂字幕从当前进度重开这一集，不丢进度。
     */
    private fun translateSubtitle() {
        val src = subtitleState.value.trim()
        if (src.isBlank()) {
            subNote.value = "先在上面填一个 srt/vtt 地址"
            return
        }
        val lang = Store.subtitleTranslateLang(this)
        subJob?.cancel()
        subNote.value = "翻译中…（字幕越多越久，别退出播放页）"
        subJob = lifecycleScope.launch {
            val file = SubtitleTrans.translate(applicationContext, src, lang)
            if (file == null) {
                subNote.value = "翻译失败：字幕下不来、或者翻译服务不可达"
                return@launch
            }
            subNote.value = "已翻译并载入：${file.name}（${file.length() / 1024} KB）"
            // 翻译产物在 cacheDir，不写进设置：清了缓存就是失效地址，别让它跟着进配置文件
            subtitleState.value = "file://${file.absolutePath}"
            sheet.value = null
            openEpisode(lineIndexState.intValue, episodeIndexState.intValue, posMs.longValue)
        }
    }

    private fun autoNext() {
        val session = sessionState.value ?: return
        val episodes = session.lines.getOrNull(lineIndexState.intValue)?.episodes.orEmpty()
        if (episodeIndexState.intValue + 1 < episodes.size) {
            openEpisode(lineIndexState.intValue, episodeIndexState.intValue + 1)
        } else {
            errorText.value = "这一线路已经播完最后一集，可在「更多」里换线路"
        }
    }

    /** 换源：拿该源自己的 id 重新拉详情，成功才切换，避免切过去变成空列表。 */
    private fun switchSource(source: SessionSource) {
        val session = sessionState.value ?: return
        val site = source.site.toSite()
        sheet.value = null
        resolving.value = true
        errorText.value = null
        lifecycleScope.launch {
            val detail = runCatching { CmsClient().detail(site, source.vodId) }.getOrNull()
            val lines = detail?.let { PlayParser.lines(it, site.api) }.orEmpty()
            resolving.value = false
            if (lines.isEmpty()) {
                errorText.value = "「${source.site.name}」这个源没有可用线路，换别的源试试"
                return@launch
            }
            rescuing = false
            // 换了源，线路表是另一套，之前「试过哪些线路」的记录必须清掉
            triedLines.clear()
            rescueCount = 0
            sessionState.value = session.copy(
                site = SessionSite.of(site),
                vodId = source.vodId,
                lines = lines,
                lineIndex = 0,
                episodeIndex = 0
            )
            openEpisode(0, 0, 0L)
        }
    }

    /** 切线路：换线路的第 1 集，不继承上一线路的进度（集数经常对不上）。 */
    private fun switchLine(index: Int) {
        sheet.value = null
        openEpisode(index, 0, 0L)
    }

    /**
     * 起播失败/长时间缓冲的自动降级：
     *   第 1 次 → 同一线路重试（网络抖动、源站偶发 502 大多一次就好）
     *   第 2 次 → 换下一条线路（同一部片的其它线路，通常换个 CDN）
     *   第 3 次 → 换下一个源（别的站点）
     * 每次都会把「为什么救、救到哪」写进轨迹，用户不会莫名其妙换了个线路。
     * 关掉开关就完全不插手，行为和以前一样。
     */
    private fun recover(reason: String) {
        if (!autoFallback.value || rescuing) return
        val session = sessionState.value ?: return
        rescuing = true
        val keep = posMs.longValue.coerceAtLeast(0L)
        lifecycleScope.launch {
            kotlinx.coroutines.delay(1200)
            // 先解锁：下一次尝试再失败要继续往下救，不能因为「正在救」把后续错误吞掉
            rescuing = false
            rescueCount += 1
            when (rescueCount) {
                1 -> {
                    rescueNote.value = "起播失败（$reason），重试当前线路"
                    openEpisode(lineIndexState.intValue, episodeIndexState.intValue, keep)
                }
                2 -> if (!autoNextLine(session, keep, reason)) rescueNextSource(session, keep, reason)
                3 -> rescueNextSource(session, keep, reason)
                else -> {
                    rescuing = true
                    errorText.value = "已自动试过重试、换线路、换源，仍然播不了：${reason.take(80)}"
                    rescueNote.value = ""
                }
            }
        }
    }

    /**
     * 解析阶段就失败（spider 给的是分享页、解析接口全无结果）时的降级。
     *
     * 和 [recover] 分开是因为这时播放器还没起播，没有「重试当前线路」的意义：
     * 同一条线路再解析一次通常还是同一个结果，直接换没试过的线路更划算。
     */
    private fun recoverResolveFailure(session: PlayerSession, reason: String) {
        if (!autoFallback.value || rescuing) return
        if (rescueCount > session.lines.size + 1) {
            // 降级链走到头：先看自己的网盘（AList）里有没有这部片，没有才停在错误卡上
            resolving.value = false
            alistFallback(session, reason)
            return
        }
        rescuing = true
        lifecycleScope.launch {
            kotlinx.coroutines.delay(600)
            rescuing = false
            rescueCount += 1
            if (!autoNextLine(session, 0L, reason)) rescueNextSource(session, 0L, reason)
        }
    }

    /**
     * 最后的兜底：去用户自己挂在 AList 上的片库里搜这部片。
     *
     * 为什么值得做：饭太硬上这批云盘源（花卷/多多/剧透）没有夸克登录态就永远换不出直链，
     * 第三方源又常常整站挂掉。用户自己的网盘里本来就有原盘，直接在 App 里搜到就能播，
     * 命中率不再依赖任何一个站点的登录态或存活情况。
     */
    private fun alistFallback(session: PlayerSession?, reason: String) {
        val base = Store.alistUrl(this).trim().trimEnd('/')
        val token = Store.alistToken(this).trim()
        val name = session?.vodName?.trim().orEmpty()
        if (alistTried || base.isEmpty() || token.isEmpty() || name.isEmpty()) {
            resolving.value = false
            errorText.value = "这个源没有能播的线路（${reason.take(20)}），换一个源试试"
            return
        }
        alistTried = true
        errorText.value = null
        resolving.value = true
        trailText.value = "站里的线路都不行，去我的网盘里搜「$name」…"
        watchJob?.cancel()
        lifecycleScope.launch {
            val hit = runCatching { alistFindStream(base, token, session!!) }.getOrNull()
            resolving.value = false
            if (hit.isNullOrBlank()) {
                errorText.value = "站里和网盘里都没找到能播的「$name」，换一个源试试"
                return@launch
            }
            flashHint("已从我的网盘起播")
            playStream(hit, emptyMap(), 0L)
        }
    }

    /** 在 AList 里按片名搜，优先挑和当前集名对得上的那个文件，拿到直链。 */
    private suspend fun alistFindStream(base: String, token: String, session: PlayerSession): String? {
        val client = com.cinewall.tv.data.DriveClient()
        val list = client.alistSearch(base, token, session.vodName.trim())
        val files = list.entries.filter { !it.dir && it.isVideo }
        if (files.isEmpty()) {
            Log.i(TAG, "alist search 没结果：${list.note}")
            return null
        }
        val want = session.episode?.name.orEmpty().trim()
        val pick = files.firstOrNull { want.isNotBlank() && it.name.contains(want) }
            ?: files.firstOrNull { it.name.contains(session.vodName.trim()) }
            ?: files.first()
        val link = client.alistLink(base, token, pick.path)
        Log.i(TAG, "alist 兜底 file=${pick.path} link=${link.take(90)}")
        return link.takeIf { it.startsWith("http") }
    }

    /**
     * 换到下一条**还没试过**的线路。返回 false 表示这部片的线路都试过了，该换源了。
     * 以前是「线路号 +1」，遇到 4 条线路里中间两条死、后面还有活的时候会跳过能用的，
     * 现在按下标遍历找第一个没碰过的。
     */
    private fun autoNextLine(session: PlayerSession, keep: Long, reason: String): Boolean {
        val current = lineIndexState.intValue
        val next = session.lines.indices.firstOrNull { it != current && it !in triedLines }
            ?: session.lines.indices.firstOrNull { it !in triedLines }
            ?: return false
        triedLines += next
        rescueNote.value = "「${reason.take(24)}」→ 换到线路 ${next + 1}「${session.lines[next].name}」"
        openEpisode(next, 0, keep)
        return true
    }

    private fun rescueNextSource(session: PlayerSession, keep: Long, reason: String) {
        val list = session.sources
        if (list.isEmpty()) {
            rescuing = false
            errorText.value = "这条线路播不了，也没有其它源可换：${reason.take(80)}"
            return
        }
        val current = list.indexOfFirst { it.site.key == session.site.key }
        val next = list.getOrNull(if (current >= 0) (current + 1) % list.size else 0)
        if (next == null || next.site.key == session.site.key) {
            rescuing = false
            errorText.value = "其它源都试过了，仍然播不了：${reason.take(80)}"
            return
        }
        rescueNote.value = "换到其它源「${next.site.name}」"
        switchSource(next)
    }

    /**
     * 解码偏好：
     *  - 自动 → 不干预，ExoPlayer 默认首选硬解、失败回退软解（`enableDecoderFallback`）；
     *  - 优先硬解 → 只允许 hardware codec；
     *  - 强制软解 → 只要 `softwareOnly` 的 codec（Android 自带的 c2.android.*，不需要 ffmpeg 扩展）。
     * 过滤结果为空时退回完整列表，宁可硬解也别放不出画面。
     */
    private fun codecSelector(mode: Int): MediaCodecSelector? {
        if (mode == Decode.AUTO) return null
        val wantSoftware = mode == Decode.SW
        return MediaCodecSelector { mimeType, requiresSecureDecoder, requiresTunnelingDecoder ->
            val all = MediaCodecSelector.DEFAULT
                .getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
            val picked = all.filter { it.softwareOnly == wantSoftware }
            picked.ifEmpty { all }
        }
    }

    /** 外挂字幕按后缀选 mime：猜错就是「字幕文件解析失败」。 */
    private fun subtitleMime(url: String): String {
        val path = url.substringBefore('?').lowercase()
        return when {
            path.endsWith(".ass") || path.endsWith(".ssa") -> MimeTypes.TEXT_SSA
            path.endsWith(".vtt") -> MimeTypes.TEXT_VTT
            path.endsWith(".ttml") || path.endsWith(".xml") -> MimeTypes.APPLICATION_TTML
            else -> MimeTypes.APPLICATION_SUBRIP
        }
    }

    /** 载入/清除外挂字幕：记到本地，然后从当前进度重开这一集（换字幕不丢进度）。 */
    private fun applySubtitle(url: String) {
        val clean = url.trim()
        subtitleState.value = clean
        Store.saveSubtitleUrl(this, clean)
        sheet.value = null
        openEpisode(lineIndexState.intValue, episodeIndexState.intValue, posMs.longValue)
    }

    /**
     * 音轨/字幕列表：直接读 ExoPlayer 解出来的轨道。
     * 网盘 4K 线路常常内嵌两三条音轨和一堆字幕，选不了就等于这功能不存在——
     * 影视仓也是靠一个个轨道 chip 让用户自己点，这里做同一件事。
     */
    @Composable
    private fun TrackSection(tracks: Tracks?, type: Int) {
        val isAudio = type == C.TRACK_TYPE_AUDIO
        val groups = tracks?.groups.orEmpty().filter { it.type == type }
        Spacer(Modifier.height(12.dp))
        Text(
            if (isAudio) "音轨" else "字幕",
            color = Color(0xFFF3C767), fontSize = 13.sp, fontWeight = FontWeight.SemiBold
        )
        if (groups.isEmpty()) {
            Text(
                if (isAudio) "这条线路只带一路声音" else "这条线路没有内嵌字幕（外挂字幕下一版接）",
                color = Color(0xFF8A8A8A), fontSize = 12.sp,
                modifier = Modifier.padding(top = 4.dp)
            )
            return
        }
        if (!isAudio) {
            val textDisabled = player?.trackSelectionParameters?.disabledTrackTypes?.contains(C.TRACK_TYPE_TEXT) == true
            Text(
                (if (textDisabled) "○ " else "● ") + "关闭字幕",
                color = Color(0xFFEAEAEA), fontSize = 13.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { setTextDisabled(true) }
                    .padding(vertical = 5.dp)
            )
        }
        groups.forEach { group ->
            for (i in 0 until group.length) {
                val format = group.getTrackFormat(i)
                val label = listOfNotNull(
                    format.label,
                    format.language?.let { "语言 $it" },
                    format.codecs?.substringBefore(",")
                ).joinToString(" · ").ifBlank { "轨道 ${i + 1}" }
                val selected = group.isTrackSelected(i)
                Text(
                    (if (selected) "● " else "○ ") + label,
                    color = if (selected) Color(0xFFF3C767) else Color(0xFFEAEAEA),
                    fontSize = 13.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { selectTrack(group, i) }
                        .padding(vertical = 5.dp)
                )
            }
        }
    }

    private fun selectTrack(group: Tracks.Group, trackIndex: Int) {
        val exo = player ?: return
        runCatching {
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
                .build()
        }.onFailure { errorText.value = "切换轨道失败：${it.message}" }
    }

    private fun setTextDisabled(disabled: Boolean) {
        val exo = player ?: return
        runCatching {
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, disabled)
                .build()
        }.onFailure { errorText.value = "字幕开关失败：${it.message}" }
    }

    /** 带宽估计转成人话：<1M 显示 kbps，避免出现「0.6 Mbps」这种还要心算的写法。 */
    private fun bandwidthText(): String {
        val bps = bandwidthBps.longValue
        if (bps <= 0) return ""
        val mbps = bps / 1_000_000.0
        return if (mbps >= 1.0) "%.1f Mbps".format(mbps) else "${bps / 1000} kbps"
    }

    /**
     * 遥控器手感：控制层收起时（沉浸看片），方向键直接干活——
     * 左/右 ±10 秒、上/下 音量、确认键 播放暂停；控制层展开时把方向键还给控件做焦点导航，
     * 否则用户永远移不到「选集/倍速」那些按钮上，这是最容易做坏的地方。
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) lastInteract = System.currentTimeMillis()
        val exo = player

        // 菜单键：任何时候都能直接开到选集（电视遥控器上没有「选集」，只有 MENU 最顺手）
        if (event.keyCode == KeyEvent.KEYCODE_MENU && exo != null) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                lastInteract = System.currentTimeMillis()
                showControls.value = true
                sheet.value = "选集"
            }
            return true
        }

        if (exo != null && !showControls.value && sheet.value == null) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (event.action == KeyEvent.ACTION_DOWN) nudge(-10)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (event.action == KeyEvent.ACTION_DOWN) nudge(10)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (event.action == KeyEvent.ACTION_DOWN) changeVolume(1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (event.action == KeyEvent.ACTION_DOWN) changeVolume(-1)
                    return true
                }
                // 确认键：短按播放/暂停，长按 2 倍速（松手恢复）——一个键两件事，遥控器够用
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    when {
                        event.action == KeyEvent.ACTION_DOWN && event.repeatCount >= 1 -> startSpeedHold()
                        event.action == KeyEvent.ACTION_UP ->
                            if (speedHolding) stopSpeedHold() else togglePlayPause()
                    }
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    if (event.action == KeyEvent.ACTION_DOWN) togglePlayPause()
                    return true
                }
                else -> {
                    // 数字键 0-9 直接跳百分比：0 从头，1-9 跳到 10%~90%
                    if (event.action == KeyEvent.ACTION_DOWN &&
                        event.keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9
                    ) {
                        seekPercent((event.keyCode - KeyEvent.KEYCODE_0) * 10)
                        return true
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun togglePlayPause() {
        val exo = player ?: return
        if (exo.isPlaying) exo.pause() else exo.play()
        flashHint(if (exo.isPlaying) "播放" else "暂停")
    }

    /** 长按确认键期间 2 倍速，松手回到原来的倍速（用户自己选的倍速不会被改掉）。 */
    private fun startSpeedHold() {
        val exo = player ?: return
        if (speedHolding) return
        speedHolding = true
        speedBeforeHold = speedState.floatValue
        exo.setPlaybackSpeed(2f)
        flashHint("2× 速播 · 松手恢复")
    }

    private fun stopSpeedHold() {
        speedHolding = false
        player?.setPlaybackSpeed(speedBeforeHold)
        flashHint("恢复 ${trimSpeed(speedBeforeHold)}×")
    }

    /** 数字键跳百分比：0 = 从头，1~9 = 10%~90%。 */
    private fun seekPercent(pct: Int) {
        val exo = player ?: return
        val duration = exo.duration
        if (duration <= 0L) return
        val target = duration * pct / 100
        exo.seekTo(target)
        posMs.longValue = target
        flashHint(if (pct == 0) "回到开头" else "跳到 $pct% · " + clock(target))
    }

    /** 快进/快退：夹在 0 与总时长之间，播完的片按右键不会跳成「已结束」。 */
    private fun nudge(deltaSec: Int) {
        val exo = player ?: return
        val duration = exo.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
        val target = (exo.currentPosition + deltaSec * 1000L).coerceIn(0L, duration)
        exo.seekTo(target)
        posMs.longValue = target
        flashHint(
            (if (deltaSec > 0) "快进 " else "快退 ") +
                (if (deltaSec > 0) deltaSec else -deltaSec) + " 秒 · " + clock(target)
        )
    }

    private fun changeVolume(delta: Int) {
        val manager = audio
        manager.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            if (delta > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
            AudioManager.FLAG_REMOVE_SOUND_AND_VIBRATE
        )
        val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val current = manager.getStreamVolume(AudioManager.STREAM_MUSIC)
        flashHint("音量 ${current * 100 / max}%")
    }

    /** 拖动过程中持续显示提示，不自动消失（松手后才交给 flashHint 收尾）。 */
    private fun holdHint(text: String) {
        hintJob?.cancel()
        gestureHint.value = text
    }

    private fun flashHint(text: String) {
        gestureHint.value = text
        hintJob?.cancel()
        hintJob = lifecycleScope.launch {
            kotlinx.coroutines.delay(1600)
            gestureHint.value = ""
        }
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = lifecycleScope.launch {
            while (true) {
                val exo = player
                if (exo != null) {
                    posMs.longValue = exo.currentPosition.coerceAtLeast(0L)
                    val d = exo.duration
                    if (d > 0) durMs.longValue = d
                    tracksState.value = runCatching { exo.currentTracks }.getOrNull()
                    val video = runCatching { exo.videoFormat }.getOrNull()
                    videoSize.value = if (video != null && video.width > 0 && video.height > 0) {
                        "${video.width}×${video.height}"
                    } else ""
                    // 片尾跳过：剩不到 N 秒就当这集看完，直接进下一集
                    if (skipOutroMs > 0 && !outroDone) {
                        val total = exo.duration
                        if (total > 0L && total - exo.currentPosition <= skipOutroMs) {
                            outroDone = true
                            flashHint("片尾已跳过")
                            autoNext()
                        }
                    }
                    // 一直转圈也是一种失败：转满 20 秒就按冲突处理，别让用户干等
                    if (bufferingSince > 0L && System.currentTimeMillis() - bufferingSince > 20_000L) {
                        bufferingSince = 0L
                        recover("缓冲超过 20 秒")
                    }
                }
                kotlinx.coroutines.delay(500)
            }
        }
    }

    // ------------------------------------------------------------------ 进度落库

    private fun rememberCurrent() {
        val session = sessionState.value ?: return
        val base = entry ?: return
        val episode = session.lines.getOrNull(lineIndexState.intValue)
            ?.episodes?.getOrNull(episodeIndexState.intValue) ?: return
        entry = base.copy(
            vodId = session.vodId.ifBlank { base.vodId },
            name = session.vodName.ifBlank { base.name },
            lineIndex = lineIndexState.intValue,
            lineName = session.lines.getOrNull(lineIndexState.intValue)?.name.orEmpty(),
            episodeIndex = episodeIndexState.intValue,
            episodeName = episode.name,
            episodeUrl = episode.url
        )
    }

    private fun persistProgress() {
        val exo = player ?: return
        val base = entry ?: return
        val position = exo.currentPosition.coerceAtLeast(0L)
        val duration = exo.duration.takeIf { it > 0L } ?: base.durationMs
        if (position <= 0L && duration <= 0L) return
        Library.upsertHistory(
            applicationContext,
            base.copy(
                positionMs = position,
                durationMs = duration,
                updatedAt = System.currentTimeMillis()
            )
        )
        entry = base.copy(positionMs = position, durationMs = duration)
    }

    /**
     * 从「登录夸克」回来：Cookie 变了就把当前这集重新解析一遍。
     * 以前用户必须在错误卡上按返回、回详情页、再点一次播放，等于登录完还得自己找回现场。
     */
    override fun onResume() {
        super.onResume()
        val now = Store.quarkCookie(this)
        val changed = now != cookieAtOpen
        cookieAtOpen = now
        quarkReady.value = now.isNotBlank()
        if (changed && now.isNotBlank() && sessionState.value != null && errorText.value != null) {
            triedLines.clear()
            rescueCount = 0
            flashHint("夸克已登录，正在重新解析这条线路")
            openEpisode(lineIndexState.intValue, episodeIndexState.intValue, 0L)
        }
    }

    override fun onPause() {
        persistProgress()
        // 长按 2 倍速时被切走（来电/返回），必须还原，否则回来还是 2 倍速
        if (speedHolding) {
            speedHolding = false
            player?.setPlaybackSpeed(speedBeforeHold)
        }
        super.onPause()
        // 后台播放（设置页开关）：开着就退到后台继续出声，关着照旧暂停
        if (!Store.backgroundPlay(this)) player?.pause()
    }

    override fun onDestroy() {
        persistProgress()
        ticker?.cancel()
        player?.release()
        player = null
        super.onDestroy()
    }

    // ------------------------------------------------------------------ UI

    @Composable
    private fun PlayerUi(exo: ExoPlayer) {
        val session = sessionState.value
        // 沉浸看片：6 秒没有任何按键/触摸就收起控制层，方向键随即交给「快进/音量」
        LaunchedEffect(Unit) {
            while (true) {
                kotlinx.coroutines.delay(400)
                if (showControls.value && System.currentTimeMillis() - lastInteract > 6000L) {
                    showControls.value = false
                }
            }
        }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = exo
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        setShutterBackgroundColor(android.graphics.Color.BLACK)
                    }
                },
                modifier = Modifier.fillMaxSize(),
                update = { view ->
                    view.resizeMode = when (scaleState.intValue) {
                        1 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        2 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                        else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                    }
                }
            )

            // 弹幕：压在画面上、控制层下面。宽度铺满、高度压在 62%，别糊住字幕区
            if (danOn.value && danLines.value.isNotEmpty()) {
                DanmakuLayer(
                    lines = danLines.value,
                    posMs = { player?.currentPosition ?: 0L },
                    alpha = Store.danmakuAlpha(this@PlayerActivity),
                    textScale = Store.danmakuScale(this@PlayerActivity),
                    speedSec = Store.danmakuSpeed(this@PlayerActivity),
                    laneCount = Store.danmakuLanes(this@PlayerActivity),
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(0.62f)
                        .align(Alignment.TopCenter)
                )
            }

            // 空白区手势（影视仓同样的交互：5 秒无操作自动收起控制层）
            // 单击 = 显隐控制层；双击左/右 1/3 = ±10 秒；双击中间 = 播放/暂停；
            // 拖动 = 横向快进快退（全屏宽 120 秒）、右半屏上下滑音量、左半屏上下滑亮度。
            // 平板/手机没有遥控器，「拖一下就能调」比翻「更多」菜单里的音量条快得多。
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        var axis = 0                 // 0 未定 1 横向进度 2 音量 3 亮度
                        var accX = 0f
                        var accY = 0f
                        var basePos = 0L
                        var target = 0L
                        var baseVol = 0
                        var maxVol = 1
                        var baseBright = 0.6f
                        val density = this.density
                        val slop = 14f * density
                        detectDragGestures(
                            onDragStart = { off ->
                                axis = 0; accX = 0f; accY = 0f
                                basePos = player?.currentPosition ?: 0L
                                target = basePos
                                maxVol = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                baseVol = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                                baseBright = window.attributes.screenBrightness.let { if (it < 0f) 0.6f else it }
                                dragPreview.floatValue = -1f
                                lastInteract = System.currentTimeMillis()
                            },
                            onDrag = { change, amount ->
                                change.consume()
                                accX += amount.x
                                accY += amount.y
                                if (axis == 0) {
                                    if (abs(accX) > slop || abs(accY) > slop) {
                                        axis = if (abs(accX) >= abs(accY)) 1
                                        else if (change.position.x > size.width / 2f) 2 else 3
                                    }
                                }
                                val h = size.height.toFloat().coerceAtLeast(1f)
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                when (axis) {
                                    1 -> {
                                        val dur = (player?.duration ?: 0L).let { if (it > 0L) it else 0L }
                                        val deltaMs = (accX / w * 120_000f).toLong()
                                        target = (basePos + deltaMs).coerceIn(0L, if (dur > 0L) dur else Long.MAX_VALUE)
                                        if (dur > 0L) dragPreview.floatValue = target.toFloat() / dur
                                        val diff = (target - basePos) / 1000
                                        holdHint(
                                            (if (diff >= 0) "快进 " else "快退 ") + abs(diff) + " 秒 · " + clock(target)
                                        )
                                    }
                                    2 -> {
                                        val v = (baseVol - accY / h * maxVol * 1.6f).roundToInt().coerceIn(0, maxVol)
                                        audio.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0)
                                        holdHint("音量 " + (v * 100 / maxVol) + "%")
                                    }
                                    3 -> {
                                        val b = (baseBright - accY / h * 1.2f).coerceIn(0.06f, 1f)
                                        val lp = window.attributes
                                        lp.screenBrightness = b
                                        window.attributes = lp
                                        holdHint("亮度 " + (b * 100).roundToInt() + "%")
                                    }
                                }
                            },
                            onDragEnd = {
                                if (axis == 1 && target != basePos) {
                                    player?.seekTo(target)
                                    posMs.longValue = target
                                }
                                dragPreview.floatValue = -1f
                                if (gestureHint.value.isNotBlank()) flashHint(gestureHint.value)
                                axis = 0
                            },
                            onDragCancel = {
                                dragPreview.floatValue = -1f
                                gestureHint.value = ""
                                axis = 0
                            }
                        )
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = {
                                android.util.Log.i("cinewall", "blankTap")
                                showControls.value = !showControls.value
                                lastInteract = System.currentTimeMillis()
                            },
                            onDoubleTap = { offset ->
                                val width = size.width.coerceAtLeast(1)
                                when {
                                    offset.x < width / 3f -> nudge(-10)
                                    offset.x > width * 2f / 3f -> nudge(10)
                                    else -> {
                                        val exo = player ?: return@detectTapGestures
                                        if (exo.isPlaying) exo.pause() else exo.play()
                                        flashHint(if (exo.isPlaying) "播放" else "暂停")
                                    }
                                }
                            }
                        )
                    }
            )

            if (showControls.value && !inPip.value) {
                Column(Modifier.fillMaxSize()) {
                    TopBar(session)
                    Spacer(Modifier.weight(1f))
                    BottomBar(session)
                }
            }

            // 拖动进度时底部给一根预览进度条：光看文字不知道拖到哪
            val previewF = dragPreview.floatValue
            if (previewF >= 0f) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(4.dp)
                        .background(Color(0x33FFFFFF))
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(previewF.coerceIn(0f, 1f))
                            .fillMaxHeight()
                            .background(Color(0xFFF3C767))
                    )
                }
            }

            val hint = gestureHint.value
            if (hint.isNotBlank()) {
                Text(
                    text = hint,
                    color = Color(0xFFF3C767),
                    fontSize = 15.sp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 110.dp)
                        .background(Color(0xC9000000), androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                        .padding(horizontal = 16.dp, vertical = 9.dp)
                )
            }

            if (previewLeft.intValue > 0 && !inPip.value) {
                Row(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 18.dp, end = 26.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xCC000000))
                        .clickable {
                            // 点一下就把「试看」升级成正式观看，不再自动退出
                            previewLeft.intValue = 0
                            flashHint("继续观看")
                        }
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("试看 ${previewLeft.intValue} 秒", color = Color(0xFFF3C767), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(10.dp))
                    Text("点此继续看", color = Color(0xFFEAEAEA), fontSize = 12.sp)
                }
            }

            if (gestureTip.value && !inPip.value) {
                Column(
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 26.dp, bottom = 96.dp)
                        .background(Color(0xD9000000), RoundedCornerShape(12.dp))
                        .padding(horizontal = 18.dp, vertical = 14.dp)
                ) {
                    Text("播放手势（只提示这一次）", color = Color(0xFFF3C767), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text("横向拖：快进 / 快退（全屏宽 120 秒）", color = Color(0xFFEAEAEA), fontSize = 12.sp)
                    Text("右半屏上下拖：音量", color = Color(0xFFEAEAEA), fontSize = 12.sp)
                    Text("左半屏上下拖：亮度", color = Color(0xFFEAEAEA), fontSize = 12.sp)
                    Text("双击左 / 右 1/3：±10 秒；双击中间：暂停", color = Color(0xFFEAEAEA), fontSize = 12.sp)
                }
            }

            val err = errorText.value
            if (!err.isNullOrBlank()) {
                Column(
                    Modifier
                        .align(Alignment.Center)
                        .background(Color(0xE6000000), RoundedCornerShape(12.dp))
                        .padding(horizontal = 28.dp, vertical = 22.dp)
                        .widthIn(max = 780.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        "播放失败：$err",
                        color = Color(0xFFFFB199),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center
                    )
                    if (trailText.value.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(trailText.value, color = Color(0xFFBFBFBF), fontSize = 12.sp, maxLines = 5, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        // 花卷/多多/剧透这些源的线路是网盘指令，没登录态永远换不出直链；
                        // 出口直接摆在报错页上，省得用户自己翻设置。
                        if (!quarkReady.value && session != null) {
                            OutlinedButton(onClick = {
                                runCatching {
                                    startActivity(android.content.Intent(this@PlayerActivity, NetdiskLoginActivity::class.java))
                                }
                            }) {
                                Text("登录夸克", color = Color(0xFFF3C767), fontSize = 13.sp)
                            }
                        }
                        OutlinedButton(onClick = { openEpisode(lineIndexState.intValue, episodeIndexState.intValue, posMs.longValue) }) {
                            Text("重试", color = Color.White, fontSize = 13.sp)
                        }
                        // 直链/网盘起播没有「线路」这回事，摆个换线路只会让人白点
                        if (session != null) {
                            OutlinedButton(onClick = { sheet.value = "更多" }) {
                                Text("换线路", color = Color.White, fontSize = 13.sp)
                            }
                        }
                        if ((session?.sources?.size ?: 0) > 0) {
                            OutlinedButton(onClick = { sheet.value = "换源" }) {
                                Text("换源", color = Color.White, fontSize = 13.sp)
                            }
                        }
                        // 三个都救不回来时总得有个出口，不用去摸返回键
                        OutlinedButton(onClick = { finish() }) {
                            Text("返回", color = Color.White, fontSize = 13.sp)
                        }
                    }
                }
            } else if (resolving.value) {
                Text(
                    "正在解析播放地址…",
                    color = Color(0xDDFFFFFF),
                    fontSize = 13.sp,
                    modifier = Modifier.align(Alignment.BottomStart).padding(24.dp)
                )
            }

            when (sheet.value) {
                "选集" -> EpisodeSheet(session)
                "倍速" -> SpeedSheet()
                "换源" -> SourceSheet(session)
                "更多" -> MoreSheet(session)
            }
        }
    }

    /** 缩成画中画小窗：16:9，退到桌面上继续播。 */
    private fun enterPip() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O) {
            flashHint("这台设备不支持画中画")
            return
        }
        val ok = runCatching {
            val builder = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                builder.setAutoEnterEnabled(false)
                builder.setSeamlessResizeEnabled(true)
            }
            enterPictureInPictureMode(builder.build())
        }.getOrDefault(false)
        if (!ok) flashHint("画中画进入失败，可能被系统设置关掉了")
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip.value = isInPictureInPictureMode
        if (isInPictureInPictureMode) {
            showControls.value = false
            sheet.value = null
            gestureHint.value = ""
            dragPreview.floatValue = -1f
        }
    }

    @Composable
    private fun TopBar(session: PlayerSession?) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color(0xCC000000), Color(0x00000000))))
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    titleState.value,
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                val line = session?.lines?.getOrNull(lineIndexState.intValue)?.name.orEmpty()
                Text(
                    listOfNotNull(
                        session?.site?.name?.takeIf { it.isNotBlank() }?.let { "源：$it" },
                        line.takeIf { it.isNotBlank() }?.let { "线路：$it" },
                        "倍速×${trimSpeed(speedState.floatValue)}",
                        videoSize.value.takeIf { it.isNotBlank() },
                        bandwidthText().takeIf { it.isNotBlank() },
                        if (looping.value) "循环" else null
                    ).joinToString("　"),
                    color = Color(0xCCEAEAEA),
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(clockOfDay(), color = Color(0xCCEAEAEA), fontSize = 12.sp)
        }
    }

    @Composable
    private fun BottomBar(session: PlayerSession?) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color(0x00000000), Color(0xE6000000))))
                // 底部 56dp 让位：真机上按钮行原本压在系统手势条热区里，
                // 手势区会先把触摸吃掉，表现就是「选集/倍速/更多 点了没反应」。
                .padding(start = 24.dp, end = 24.dp, top = 14.dp, bottom = 56.dp)
        ) {
            Slider(
                value = if (durMs.longValue > 0) (posMs.longValue.toFloat() / durMs.longValue).coerceIn(0f, 1f) else 0f,
                onValueChange = { fraction ->
                    val exo = player
                    if (exo != null && durMs.longValue > 0) {
                        posMs.longValue = (durMs.longValue * fraction).toLong()
                        exo.seekTo(posMs.longValue)
                    }
                },
                colors = SliderDefaults.colors(
                    thumbColor = Color(0xFFF3C767),
                    activeTrackColor = Color(0xFFF3C767),
                    inactiveTrackColor = Color(0x66FFFFFF)
                )
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(clock(posMs.longValue), color = Color.White, fontSize = 12.sp)
                // 直播/未知时长没有「总长」，摆个 00:00 只会让人以为片子坏了
                if (durMs.longValue > 0) {
                    Text(" / ${clock(durMs.longValue)}", color = Color(0x99FFFFFF), fontSize = 12.sp)
                } else {
                    Text("　直播", color = Color(0x99FFFFFF), fontSize = 12.sp)
                }
                Spacer(Modifier.weight(1f))
                if (trailText.value.isNotBlank()) {
                    Text(trailText.value, color = Color(0xAA9FB08A), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // 直播和单文件片没有「集」：摆一排 上一集/下一集/选集 1/0 纯属骗人
                val episodeTotal = session?.lines?.getOrNull(lineIndexState.intValue)?.episodes?.size ?: 0
                val hasEpisodes = episodeTotal > 1
                if (hasEpisodes) {
                    PlayerChip("上一集") {
                        if (episodeIndexState.intValue > 0) openEpisode(lineIndexState.intValue, episodeIndexState.intValue - 1)
                        else errorText.value = "已经是第一集"
                    }
                }
                PlayerChip(if (playing.value) "暂停" else "播放") {
                    val exo = player ?: return@PlayerChip
                    if (exo.isPlaying) exo.pause() else exo.play()
                }
                if (hasEpisodes) {
                    PlayerChip("下一集") { autoNext() }
                    PlayerChip("选集 ${episodeIndexState.intValue + 1}/$episodeTotal") {
                        sheet.value = "选集"
                    }
                }
                PlayerChip("倍速 ×${trimSpeed(speedState.floatValue)}") { sheet.value = "倍速" }
                PlayerChip("比例 ${scaleName(scaleState.intValue)}") {
                    scaleState.intValue = (scaleState.intValue + 1) % 3
                    Store.savePlayScale(this@PlayerActivity, scaleState.intValue)
                }
                if ((session?.sources?.size ?: 0) > 1) {
                    PlayerChip("换源") { sheet.value = "换源" }
                }
                PlayerChip("更多") { sheet.value = "更多" }
            }
        }
    }

    @Composable
    private fun PlayerChip(label: String, onClick: () -> Unit) {
        OutlinedButton(
            onClick = {
                android.util.Log.i("cinewall", "chipTap:$label")
                onClick()
            },
            border = BorderStroke(1.dp, Color(0x66FFFFFF)),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(label, color = Color.White, fontSize = 13.sp, maxLines = 1)
        }
    }

    /**
     * 弹层外壳：用页面内浮层，不用 Compose `Dialog`。
     *
     * 为什么不用 Dialog：真机（HyperOS / 小米平板）上 Dialog 窗口刚建起来就被 WindowManager 移除
     * （logcat 一串 `removeWindowToken: Attempted to remove non-existing token`），
     * 表现就是「点选集/更多，什么都不弹」。改成 Box 浮层后行为完全可控，也省掉一层窗口动画。
     */
    /**
     * 弹层外壳：右侧抽屉，不是居中小卡片。
     *
     * 三个坑都在真机上踩到过，这里一次规避：
     * ① 不用 Compose `Dialog` —— HyperOS 上窗口建起来就被 WindowManager 移除，点了完全不弹；
     *    ② 不居中 + 不限高 —— 居中小卡片用 heightIn 限高时内容会溢出到父边界之外，
     *    溢出部分的按钮视觉上看得见、hit test 却点不到（「载入/重拉弹幕」点了没反应就是这个）；
     * ③ 面板内部允许滚动，条目再多也不会撑出边界。
     */
    @Composable
    private fun SheetShell(title: String, content: @Composable () -> Unit) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0xB3000000))
                // 点遮罩关闭
                .pointerInput(Unit) { detectTapGestures { sheet.value = null } },
            contentAlignment = Alignment.CenterEnd
        ) {
            Column(
                Modifier
                    .fillMaxHeight()
                    .width(600.dp)
                    .background(Color(0xF0141414))
                    .padding(horizontal = 22.dp, vertical = 18.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, color = Color(0xFFF3C767), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { sheet.value = null }) {
                        Text("完成", color = Color(0xFFF3C767), fontSize = 14.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
                content()
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    @Composable
    /**
     * 选集：长剧按段切（每 120 集一段，290 集那种剧直接四段，翻页一次就到），
     * 默认停在「当前正在看的那一段」，切段按钮在顶部。
     *
     * 原来一屏 4 个 × 全长滚动：饭太硬里 290 集的剧要把弹层划七十多下才能看到中间集，
     * 影视仓那种做法就是分段 + 高亮当前集。
     */
    private fun EpisodeSheet(session: PlayerSession?) {
        val episodes = session?.lines?.getOrNull(lineIndexState.intValue)?.episodes.orEmpty()
        val size = episodes.size
        val perPage = 120
        val pages = if (size > perPage) (size + perPage - 1) / perPage else 1
        val currentPage = if (size > 0) (episodeIndexState.intValue.coerceAtLeast(0) / perPage) else 0
        val page = remember(size) { mutableIntStateOf(currentPage.coerceIn(0, pages - 1)) }
        SheetShell("选集 · ${session?.lines?.getOrNull(lineIndexState.intValue)?.name.orEmpty()}（$size）") {
            Column {
                if (pages > 1) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        repeat(pages) { i ->
                            val from = i * perPage + 1
                            val to = minOf(size, (i + 1) * perPage)
                            val on = page.intValue == i
                            Box(
                                Modifier
                                    .background(
                                        if (on) Color(0xFFF3C767) else Color(0xFF232323),
                                        RoundedCornerShape(7.dp)
                                    )
                                    .clickable { page.intValue = i }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    "$from-$to",
                                    color = if (on) Color(0xFF17130E) else Color(0xFFCFCFCF),
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                    val from = page.intValue * perPage
                    val to = minOf(size, from + perPage)
                    (from until to).toList().chunked(4).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { index ->
                                val selected = index == episodeIndexState.intValue
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .padding(vertical = 3.dp)
                                        .background(
                                            if (selected) Color(0xFFF3C767) else Color(0xFF232323),
                                            RoundedCornerShape(8.dp)
                                        )
                                        .clickable {
                                            sheet.value = null
                                            openEpisode(lineIndexState.intValue, index, 0L)
                                        }
                                        .padding(horizontal = 8.dp, vertical = 10.dp)
                                ) {
                                    Text(
                                        episodes[index].name.ifBlank { "第${index + 1}集" },
                                        color = if (selected) Color(0xFF17130E) else Color(0xFFEAEAEA),
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            // 末行不足 4 个时补齐，避免按钮被拉宽
                            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun SpeedSheet() {
        val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f)
        SheetShell("倍速") {
            Column {
                speeds.forEach { value ->
                    Text(
                        "×${trimSpeed(value)}",
                        color = if (speedState.floatValue == value) Color(0xFFF3C767) else Color(0xFFEAEAEA),
                        fontSize = 15.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                speedState.floatValue = value
                                player?.setPlaybackSpeed(value)
                                Store.savePlaySpeed(this@PlayerActivity, value)
                                sheet.value = null
                            }
                            .padding(vertical = 10.dp)
                    )
                }
            }
        }
    }

    @Composable
    private fun MoreSheet(session: PlayerSession?) {
        val lines = session?.lines.orEmpty()
        SheetShell("线路 · 音轨 · 字幕") {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
                lines.forEachIndexed { index, line ->
                    val selected = index == lineIndexState.intValue
                    Text(
                        "线路 ${index + 1}　${line.name.ifBlank { "未命名" }}　(${line.episodes.size} 集)",
                        color = if (selected) Color(0xFFF3C767) else Color(0xFFEAEAEA),
                        fontSize = 14.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { switchLine(index) }
                            .padding(vertical = 9.dp)
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "源：${session?.site?.name.orEmpty()}（${session?.site?.type?.let { "type $it" }.orEmpty()}）",
                    color = Color(0xFF9A9A9A), fontSize = 12.sp
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    "画中画：缩成小窗继续播，可以退出去翻别的片",
                    color = Color(0xFF9A9A9A), fontSize = 12.sp
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "进入画中画",
                    color = Color(0xFFF3C767), fontSize = 14.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            sheet.value = null
                            enterPip()
                        }
                        .padding(vertical = 9.dp)
                )
                TrackSection(tracksState.value, C.TRACK_TYPE_AUDIO)
                TrackSection(tracksState.value, C.TRACK_TYPE_TEXT)

                // 外挂字幕：内嵌轨道为空时（网盘片常见），这里贴一个 srt/ass 地址就能有字幕
                Spacer(Modifier.height(12.dp))
                Text(
                    if (subtitleState.value.isBlank()) "外挂字幕（可选）" else "外挂字幕：${subtitleState.value.take(60)}",
                    color = Color(0xFFF3C767), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
                var subInput by remember { mutableStateOf(if (subtitleState.value.isBlank()) "" else subtitleState.value) }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = subInput,
                        onValueChange = { subInput = it },
                        singleLine = true,
                        placeholder = { Text("https://…/sub.srt 或 .ass", color = Color(0xFF7A7A7A), fontSize = 12.sp) },
                        textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 12.sp),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(onClick = { applySubtitle(subInput) }) {
                        Text("载入", color = Color.White, fontSize = 13.sp)
                    }
                    if (subtitleState.value.isNotBlank()) {
                        OutlinedButton(onClick = { applySubtitle("") }) {
                            Text("清除", color = Color.White, fontSize = 13.sp)
                        }
                    }
                    // 外挂字幕一键中译：网盘片的内嵌字幕基本是外语，这里翻完直接换成本地 srt
                    if (subtitleState.value.isNotBlank()) {
                        OutlinedButton(onClick = { translateSubtitle() }) {
                            Text(if (subJob?.isActive == true) "翻译中…" else "翻译成中文", color = Color(0xFFF3C767), fontSize = 13.sp)
                        }
                    }
                }
                if (subNote.value.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(subNote.value, color = Color(0xFF9FB08A), fontSize = 11.sp)
                }

                // 弹幕：和影视仓一样是「这一集有没有弹幕」的实况，不是只给个开关
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { toggleDanmaku() }) {
                        Text("弹幕：${if (danOn.value) "开" else "关"}", color = Color.White, fontSize = 13.sp)
                    }
                    OutlinedButton(onClick = { loadSampleDanmaku() }) {
                        Text("样例弹幕", color = Color(0xFFF3C767), fontSize = 13.sp)
                    }
                    OutlinedButton(onClick = {
                        android.util.Log.i("cinewall", "danReloadTap")
                        if (danOn.value) loadDanmaku()
                    }) {
                        Text("重拉弹幕", color = Color.White, fontSize = 13.sp)
                    }
                    Text(
                        danNote.value.ifBlank { if (danOn.value) "等待弹幕源" else "弹幕已关闭" },
                        color = Color(0xFF9A9A9A), fontSize = 11.sp
                    )
                }

                // 外挂弹幕：内置源拉不到时，贴一个 B 站 XML 或弹弹Play JSON 地址就能有弹幕
                var danInput by remember { mutableStateOf(danFile) }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = danInput,
                        onValueChange = { danInput = it },
                        singleLine = true,
                        placeholder = { Text("弹幕文件：https://…/danmu.xml 或 .json（可选）", color = Color(0xFF7A7A7A), fontSize = 12.sp) },
                        textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 12.sp),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(onClick = {
                        android.util.Log.i("cinewall", "danLoadTap")
                        danFile = danInput.trim()
                        Store.saveDanmakuFile(this@PlayerActivity, danFile)
                        loadDanmaku()
                    }) { Text("载入", color = Color.White, fontSize = 13.sp) }
                    if (danFile.isNotBlank()) {
                        OutlinedButton(onClick = {
                            danFile = ""
                            danInput = ""
                            Store.saveDanmakuFile(this@PlayerActivity, "")
                            loadDanmaku()
                        }) { Text("清除", color = Color.White, fontSize = 13.sp) }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = {
                        val next = !autoFallback.value
                        autoFallback.value = next
                        Store.saveAutoFallback(this@PlayerActivity, next)
                    }) { Text("自动换线路：${if (autoFallback.value) "开" else "关"}", color = Color.White, fontSize = 13.sp) }
                    OutlinedButton(onClick = {
                        looping.value = !looping.value
                        player?.repeatMode =
                            if (looping.value) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                    }) { Text("循环播放：${if (looping.value) "开" else "关"}", color = Color.White, fontSize = 13.sp) }
                    OutlinedButton(onClick = {
                        sheet.value = null
                        openEpisode(lineIndexState.intValue, episodeIndexState.intValue, posMs.longValue)
                    }) { Text("重试当前集", color = Color.White, fontSize = 13.sp) }
                    if ((session?.sources?.size ?: 0) > 0) {
                        OutlinedButton(onClick = { sheet.value = "换源" }) {
                            Text("换源", color = Color.White, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun SourceSheet(session: PlayerSession?) {
        val sources = session?.sources.orEmpty()
        SheetShell("换源（${sources.size}）") {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                sources.forEach { source ->
                    val current = source.site.key == session?.site?.key
                    Text(
                        (if (current) "● " else "○ ") + source.site.name,
                        color = if (current) Color(0xFFF3C767) else Color(0xFFEAEAEA),
                        fontSize = 15.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { if (!current) switchSource(source) }
                            .padding(vertical = 11.dp)
                    )
                }
            }
        }
    }

    // ------------------------------------------------------------------ 小工具

    private fun clock(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    }

    private fun clockOfDay(): String {
        val c = java.util.Calendar.getInstance()
        return "%02d:%02d".format(c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE))
    }

    private fun trimSpeed(v: Float): String =
        if (v == v.toInt().toFloat()) v.toInt().toString() else v.toString()

    private fun scaleName(v: Int): String = when (v) {
        1 -> "填充"
        2 -> "拉伸"
        else -> "适应"
    }

    private fun decodeParses(raw: String?): List<ParseApi> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val url = o.optString("url")
                if (!url.startsWith("http")) null else ParseApi(
                    name = o.optString("name").ifBlank { "解析" },
                    type = o.optInt("type", 0),
                    url = url,
                    ext = o.optString("ext")
                )
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_PROGRESS = "progress"
        const val EXTRA_SESSION = "session"
        const val EXTRA_PARSES = "parses"
        const val EXTRA_HEADER = "header"
        const val EXTRA_PREVIEW = "preview_sec"

        /** 这次是直播频道：播放器据此维护「上次不通」的记录。 */
        const val EXTRA_LIVE = "live_channel"
        private const val TAG = "CineWallPlayer"
        private const val UA =
            "Mozilla/5.0 (Linux; Android 13; SM-A536B) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/120.0.0.0 Mobile Safari/537.36"
    }
}

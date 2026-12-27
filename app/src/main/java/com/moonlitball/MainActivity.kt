package com.moonlitball

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import com.moonlitball.rhythm.DanceLane
import com.moonlitball.rhythm.ChartNote
import com.moonlitball.rhythm.analyzeAudioFile
import com.moonlitball.rhythm.AudioAnalysisException
import com.moonlitball.rhythm.createManualChart
import com.moonlitball.rhythm.Judgement
import com.moonlitball.rhythm.RhythmEngine
import com.moonlitball.rhythm.RhythmSnapshot
import com.moonlitball.rhythm.createDemoChart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val Night = Color(0xFF090B1B)
private val Panel = Color(0xFF171A35)
private val Gold = Color(0xFFE8C982)
private val Lavender = Color(0xFFB8A7F5)
private val Muted = Color(0xFFAAA9C4)

private data class ImportedTrack(val uri: String, val title: String)
private const val HISTORY_PREFS = "moonlit_library"
private const val HISTORY_KEY = "import_history"

private fun loadImportHistory(context: android.content.Context): List<ImportedTrack> = try {
    val raw = context.getSharedPreferences(HISTORY_PREFS, android.content.Context.MODE_PRIVATE)
        .getString(HISTORY_KEY, "[]") ?: "[]"
    val json = JSONArray(raw)
    (0 until json.length()).mapNotNull { index ->
        val item = json.optJSONObject(index) ?: return@mapNotNull null
        val uri = item.optString("uri").takeIf { it.isNotBlank() } ?: return@mapNotNull null
        ImportedTrack(uri, item.optString("title").ifBlank { "已导入音乐" })
    }
} catch (_: Exception) { emptyList() }

private fun saveImportHistory(context: android.content.Context, tracks: List<ImportedTrack>) {
    val json = JSONArray()
    tracks.take(30).forEach { track ->
        json.put(JSONObject().put("uri", track.uri).put("title", track.title))
    }
    context.getSharedPreferences(HISTORY_PREFS, android.content.Context.MODE_PRIVATE)
        .edit().putString(HISTORY_KEY, json.toString()).apply()
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(9, 11, 27)
        window.navigationBarColor = android.graphics.Color.rgb(9, 11, 27)
        setContent { MoonlitApp() }
    }
}

@Composable
private fun MoonlitApp() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val player = remember {
        val renderers = DefaultRenderersFactory(context)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
        ExoPlayer.Builder(context, renderers).build()
    }
    val importHistory = remember { mutableStateListOf<ImportedTrack>().apply { addAll(loadImportHistory(context)) } }
    var songName by remember { mutableStateOf("尚未选择舞曲") }
    var songUri by remember { mutableStateOf<Uri?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var duration by remember { mutableStateOf(0L) }
    var position by remember { mutableStateOf(0L) }
    var screen by remember { mutableStateOf("home") }
    var engine by remember { mutableStateOf(RhythmEngine(createDemoChart())) }
    var analyzedChart by remember { mutableStateOf<List<ChartNote>?>(null) }
    var analysisLabel by remember { mutableStateOf("尚未分析节拍") }
    var isAnalyzing by remember { mutableStateOf(false) }
    var calibrationOffsetMs by remember { mutableStateOf(0) }
    var manualBpm by remember { mutableStateOf(120) }
    val scope = rememberCoroutineScope()

    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) { }
            val displayName = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')?.takeIf { it.isNotBlank() } ?: "已导入舞曲"
            songUri = uri
            importHistory.removeAll { it.uri == uri.toString() }
            importHistory.add(0, ImportedTrack(uri.toString(), displayName))
            saveImportHistory(context, importHistory)
            analyzedChart = null
            analysisLabel = "尚未分析节拍 · 可先使用演示谱"
            songName = displayName
            player.setMediaItem(MediaItem.fromUri(uri))
            player.prepare()
        }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) duration = player.duration.coerceAtLeast(0L)
                if (state == Player.STATE_ENDED) {
                    engine.finish()
                    isPlaying = false
                }
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }

    LaunchedEffect(player) {
        while (true) {
            position = player.currentPosition.coerceAtLeast(0L)
            delay(50)
        }
    }

    MaterialTheme {
        Surface(Modifier.fillMaxSize(), color = Night) {
            Box(Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color(0xFF17152F), Night, Color(0xFF090B1B)))
            )) {
                if (screen == "dance") {
                    DanceScreen(
                        songName = songName,
                        player = player,
                        isPlaying = isPlaying,
                        engine = engine,
                        onBack = { player.pause(); screen = "home" },
                        onPause = { if (player.isPlaying) player.pause() else player.play() }
                    )
                } else {
                    HomeScreen(
                        songName, isPlaying, position, duration, songUri != null,
                        history = importHistory.toList(),
                        onSelectHistory = { track ->
                            val selected = Uri.parse(track.uri)
                            songUri = selected
                            songName = track.title
                            analyzedChart = null
                            analysisLabel = "已从导入历史载入 · 尚未分析节拍"
                            player.setMediaItem(MediaItem.fromUri(selected))
                            player.prepare()
                        },
                        calibrationOffsetMs = calibrationOffsetMs,
                        onCalibrationOffsetChange = { calibrationOffsetMs = it },
                        manualBpm = manualBpm,
                        onManualBpmChange = { manualBpm = it },
                        onManualChart = {
                            analyzedChart = createManualChart(manualBpm, duration)
                            analysisLabel = "手动 BPM：$manualBpm · 已生成 ${analyzedChart?.size ?: 0} 个舞步"
                        },
                        onImport = { audioPicker.launch(arrayOf("audio/*")) },
                        onPlay = { if (player.isPlaying) player.pause() else player.play() },
                        onAnalyze = {
                            val selectedUri = songUri
                            if (selectedUri != null && !isAnalyzing) {
                                scope.launch {
                                    isAnalyzing = true
                                    analysisLabel = "正在解码音乐并分析节拍…"
                                    try {
                                        val result = analyzeAudioFile(context, selectedUri)
                                        analyzedChart = result.chart
                                        val tempoValues = result.beatAnalysis.tempoSegments.map { it.bpm }
                                        val tempoRange = if (tempoValues.isEmpty()) "" else " · 速度范围 ${tempoValues.minOrNull()}–${tempoValues.maxOrNull()} BPM"
                                        analysisLabel = "检测 BPM：${result.beatAnalysis.bpm}$tempoRange · 置信度 ${(result.beatAnalysis.confidence * 100).toInt()}% · ${result.chart.size} 个舞步"
                                    } catch (error: AudioAnalysisException) {
                                        analysisLabel = "分析失败（${error.stage}）：${error.message}"
                                    } catch (error: Exception) {
                                        analysisLabel = "分析失败（未知阶段）：${error.message ?: error.javaClass.simpleName}"
                                    } finally {
                                        isAnalyzing = false
                                    }
                                }
                            }
                        },
                        analysisLabel = analysisLabel,
                        isAnalyzing = isAnalyzing,
                        onStartDance = {
                            if (songUri != null) {
                                val sourceChart = analyzedChart ?: createDemoChart()
                                val calibratedChart = sourceChart.map {
                                    it.copy(timeMs = (it.timeMs + calibrationOffsetMs).coerceAtLeast(0L))
                                }
                                engine = RhythmEngine(calibratedChart)
                                screen = "dance"
                                player.seekTo(0)
                                player.play()
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeScreen(
    songName: String, isPlaying: Boolean, position: Long, duration: Long, hasSong: Boolean,
    history: List<ImportedTrack>, onSelectHistory: (ImportedTrack) -> Unit,
    calibrationOffsetMs: Int, onCalibrationOffsetChange: (Int) -> Unit,
    manualBpm: Int, onManualBpmChange: (Int) -> Unit, onManualChart: () -> Unit,
    onImport: () -> Unit, onPlay: () -> Unit, onAnalyze: () -> Unit,
    analysisLabel: String, isAnalyzing: Boolean, onStartDance: () -> Unit
) {
    Row(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(0.40f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text("MOONLIT BALL", color = Gold, fontSize = 11.sp, letterSpacing = 4.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("月 下 舞 会", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Light)
            Text("在月光与乐声中，开启今夜的舞会", color = Muted, fontSize = 11.sp)
            Spacer(Modifier.height(14.dp))
            BallroomEmblem()
            Spacer(Modifier.height(12.dp))
            Text("节奏 · 舞步 · 默契", color = Color(0xFF77758F), fontSize = 10.sp, letterSpacing = 3.sp)
        }
        Spacer(Modifier.width(18.dp))
        Column(Modifier.weight(0.60f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            CardPanel {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("我的舞曲", color = Gold, fontSize = 13.sp, letterSpacing = 2.sp)
                    Text("本地音乐库 · 最多保留 30 条", color = Muted, fontSize = 9.sp)
                }
                Spacer(Modifier.height(7.dp))
                Text(songName, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(if (hasSong) "本地音乐 · 原文件播放" else "支持 FLAC / WAV / MP3 / M4A / AAC / OGG", color = Muted, fontSize = 10.sp)
                if (hasSong) Text("${formatTime(position)} / ${formatTime(duration)}", color = Muted, fontSize = 10.sp)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onImport, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF39345F))) { Text("＋ 导入音乐", color = Color.White) }
                    Button(onClick = onPlay, enabled = hasSong, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Gold, disabledContainerColor = Color(0xFF514B42))) { Text(if (isPlaying) "暂停试听" else "试听", color = Night) }
                }
            }
            if (history.isNotEmpty()) {
                CardPanel {
                    Text("最近导入", color = Gold, fontSize = 12.sp, letterSpacing = 1.sp)
                    history.take(5).forEach { track ->
                        TextButton(onClick = { onSelectHistory(track) }, modifier = Modifier.fillMaxWidth().height(32.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                            Text("♫  ${track.title}", color = Color.White, fontSize = 11.sp, maxLines = 1, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
            OutlinedButton(onClick = onAnalyze, enabled = hasSong && !isAnalyzing, modifier = Modifier.fillMaxWidth().height(40.dp), colors = ButtonDefaults.outlinedButtonColors(contentColor = Gold)) { Text(if (isAnalyzing) "正在分析…" else "分析歌曲节拍") }
            Text(analysisLabel, color = if (analysisLabel.startsWith("分析失败")) Color(0xFFFF8B9A) else Muted, fontSize = 10.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("手动 BPM", color = Gold, fontSize = 10.sp)
                Text("$manualBpm BPM", color = Color.White, fontSize = 10.sp)
            }
            Slider(value = manualBpm.toFloat(), onValueChange = { onManualBpmChange(it.toInt()) }, valueRange = 60f..180f, steps = 119, modifier = Modifier.fillMaxWidth().height(22.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onManualChart, enabled = hasSong && !isAnalyzing, modifier = Modifier.weight(1f).height(38.dp), colors = ButtonDefaults.outlinedButtonColors(contentColor = Lavender)) { Text("生成备用谱", fontSize = 11.sp) }
                Button(onClick = onStartDance, enabled = hasSong && !isAnalyzing, modifier = Modifier.weight(1f).height(38.dp), shape = RoundedCornerShape(12.dp), colors = ButtonDefaults.buttonColors(containerColor = Gold, disabledContainerColor = Color(0xFF514B42))) {
                    Text(if (analysisLabel.startsWith("检测 BPM") || analysisLabel.startsWith("手动 BPM")) "进入舞会" else "使用演示谱", color = Night, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("判定偏移", color = Gold, fontSize = 10.sp)
                Text("${if (calibrationOffsetMs > 0) "+" else ""}${calibrationOffsetMs} ms", color = Color.White, fontSize = 10.sp)
            }
            Slider(value = calibrationOffsetMs.toFloat(), onValueChange = { onCalibrationOffsetChange(it.toInt()) }, valueRange = -200f..200f, steps = 15, modifier = Modifier.fillMaxWidth().height(22.dp))
        }
    }
}

@Composable
private fun DanceScreen(
    songName: String,
    player: ExoPlayer,
    isPlaying: Boolean,
    engine: RhythmEngine,
    onBack: () -> Unit,
    onPause: () -> Unit
) {
    var state by remember(engine) { mutableStateOf(engine.snapshot(player.currentPosition)) }
    var lastOffset by remember { mutableStateOf<Long?>(null) }
    var soundEnabled by remember { mutableStateOf(true) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val soundEffects = remember { DanceSoundEffects(context) }

    DisposableEffect(soundEffects) {
        onDispose { soundEffects.release() }
    }

    LaunchedEffect(engine, isPlaying) {
        if (!isPlaying) {
            state = engine.snapshot(player.currentPosition)
        } else {
            while (isPlaying) {
                val previousMisses = state.miss
                state = engine.advance(player.currentPosition)
                if (state.miss > previousMisses) soundEffects.play(Judgement.MISS)
                delay(16)
            }
        }
    }

    fun press(lane: DanceLane) {
        if (!isPlaying) return
        val result = engine.hit(lane, player.currentPosition)
        if (soundEnabled) soundEffects.play(result.judgement)
        lastOffset = result.offsetMs
        state = engine.snapshot(player.currentPosition)
        if (result.noteId == null) {
            // An off-beat tap gives immediate MISS feedback without consuming a chart note.
        }
    }

    Column(
        Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("离开", color = Muted) }
            Text("月下舞会", color = Gold, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            TextButton(onClick = onPause) { Text(if (isPlaying) "暂停" else "继续", color = Muted) }
        }
        Text(songName, color = Muted, fontSize = 10.sp, maxLines = 1)
        TextButton(
            onClick = { soundEnabled = !soundEnabled; soundEffects.setEnabled(soundEnabled) },
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
        ) {
            Text(if (soundEnabled) "判定音效：开启" else "判定音效：关闭", color = if (soundEnabled) Gold else Muted, fontSize = 11.sp)
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Stat("SCORE", state.score.toString())
            Stat("COMBO", state.combo.toString())
            Stat("ACCURACY", "${"%.1f".format(state.accuracy)}%")
        }
        Spacer(Modifier.height(12.dp))
        Box(
            Modifier.fillMaxWidth().weight(1f)
                .background(Brush.verticalGradient(listOf(Color(0xFF29234D), Panel, Color(0xFF101329))), RoundedCornerShape(24.dp))
                .border(1.dp, Color(0xFF5D527C), RoundedCornerShape(24.dp))
        ) {
            RhythmTrack(
                notes = state.activeNotes,
                positionMs = player.currentPosition,
                modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp)
            )
            Column(
                Modifier.align(Alignment.TopCenter).padding(top = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("✦  月光舞池  ✦", color = Gold, fontSize = 13.sp, letterSpacing = 3.sp)
                Text("双人共舞", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Light)
            }
            Column(
                Modifier.align(Alignment.Center).padding(top = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Dancer("你", true, isPlaying)
                    Text("✧", color = Gold, fontSize = 24.sp)
                    Dancer("舞伴", false, isPlaying)
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    state.lastJudgement?.displayName() ?: if (isPlaying) "跟随节拍" else "已暂停",
                    color = state.lastJudgement?.displayColor() ?: Gold,
                    fontSize = 20.sp, fontWeight = FontWeight.Bold
                )
                Text(
                    lastOffset?.let { "偏差 ${if (it > 0) "+" else ""}${it} ms" } ?: "在底部判定线上完成舞步",
                    color = Muted, fontSize = 10.sp
                )
            }
            Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                DanceLane.values().forEach { lane ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(lane.label, color = Lavender, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        Text("────────", color = Color(0xFF777091), fontSize = 8.sp)
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        if (state.finished) {
            Text(
                "舞会结束 · ${state.score} 分 · 最高连击 ${state.maxCombo}",
                color = Gold, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
        } else {
            Text("按谱面提示输入舞步", color = Muted, fontSize = 10.sp, letterSpacing = 2.sp)
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DanceLane.values().forEach { lane ->
                Button(
                    onClick = { press(lane) }, enabled = isPlaying && !state.finished,
                    modifier = Modifier.weight(1f).height(66.dp),
                    shape = RoundedCornerShape(13.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF39345F),
                        disabledContainerColor = Panel
                    )
                ) {
                    Text(lane.label, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "PERFECT ${state.perfect}   GREAT ${state.great}   GOOD ${state.good}   MISS ${state.miss}",
            color = Muted, fontSize = 10.sp, textAlign = TextAlign.Center
        )
    }
}

private fun Judgement.displayName(): String = when (this) {
    Judgement.PERFECT -> "PERFECT"
    Judgement.GREAT -> "GREAT"
    Judgement.GOOD -> "GOOD"
    Judgement.MISS -> "MISS"
}
private fun Judgement.displayColor(): Color = when (this) {
    Judgement.PERFECT -> Color(0xFFFFE5A3)
    Judgement.GREAT -> Lavender
    Judgement.GOOD -> Color(0xFF8ED8C1)
    Judgement.MISS -> Color(0xFFFF7E91)
}

@Composable
private fun RhythmTrack(
    notes: List<ChartNote>,
    positionMs: Long,
    modifier: Modifier = Modifier
) {
    val laneColors = listOf(
        Color(0xFFB8A7F5), Color(0xFF8ED8C1),
        Color(0xFFFFD58A), Color(0xFFFF9EBA)
    )
    Canvas(modifier) {
        val laneWidth = size.width / 4f
        val hitY = size.height * 0.82f
        val travelMs = 2200f
        for (index in 0..4) {
            val x = laneWidth * index
            drawLine(
                color = Color(0x447F79A8),
                start = androidx.compose.ui.geometry.Offset(x, 0f),
                end = androidx.compose.ui.geometry.Offset(x, size.height),
                strokeWidth = 1.dp.toPx()
            )
        }
        drawLine(
            color = Gold.copy(alpha = 0.9f),
            start = androidx.compose.ui.geometry.Offset(0f, hitY),
            end = androidx.compose.ui.geometry.Offset(size.width, hitY),
            strokeWidth = 3.dp.toPx()
        )
        for (index in 0..3) {
            val centerX = laneWidth * (index + 0.5f)
            drawCircle(
                color = laneColors[index].copy(alpha = 0.16f),
                radius = 20.dp.toPx(),
                center = androidx.compose.ui.geometry.Offset(centerX, hitY)
            )
        }
        notes.forEach { note ->
            val laneIndex = note.lane.ordinal
            val remaining = (note.timeMs - positionMs).toFloat()
            if (remaining in -180f..2200f) {
                val progress = 1f - (remaining / travelMs)
                val y = hitY - progress * hitY
                val x = laneWidth * (laneIndex + 0.5f)
                val color = laneColors[laneIndex]
                drawCircle(color.copy(alpha = 0.18f), 19.dp.toPx(), androidx.compose.ui.geometry.Offset(x, y))
                drawCircle(color, 12.dp.toPx(), androidx.compose.ui.geometry.Offset(x, y))
                drawCircle(Color.White.copy(alpha = 0.9f), 12.dp.toPx(), androidx.compose.ui.geometry.Offset(x, y), style = Stroke(1.5.dp.toPx()))
                drawIntoCanvas { canvas ->
                    val paint = android.graphics.Paint().apply {
                        this.color = Color(0xFF17152F).toArgb()
                        textSize = 12.sp.toPx()
                        textAlign = android.graphics.Paint.Align.CENTER
                        typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
                        isAntiAlias = true
                    }
                    canvas.nativeCanvas.drawText(note.lane.label, x, y + paint.textSize * 0.36f, paint)
                }
            }
        }
    }
}

@Composable
private fun BallroomEmblem() {
    Box(Modifier.size(190.dp).border(1.dp, Color(0xFF6E5D8D), CircleShape).padding(12.dp).border(1.dp, Color(0xFFB49A70), CircleShape), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("✧", color = Gold, fontSize = 36.sp)
            Text("☾", color = Lavender, fontSize = 62.sp)
            Text("✦  ✦  ✦", color = Gold, fontSize = 14.sp)
        }
    }
}
@Composable
private fun Dancer(label: String, glow: Boolean, isPlaying: Boolean) {
    val transition = rememberInfiniteTransition(label = "dance-sway")
    val phase = if (label == "你") 0f else 180f
    val sway by transition.animateFloat(
        initialValue = -1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 760, delayMillis = phase.toInt()),
            repeatMode = RepeatMode.Reverse
        ),
        label = "sway"
    )
    val motion = if (isPlaying) sway else 0f
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(82.dp)
                .graphicsLayer {
                    rotationZ = motion * 5.5f
                    translationY = kotlin.math.abs(motion) * -3.dp.toPx()
                }
                .background(if (glow) Color(0xFF66558E) else Color(0xFF3B426B), CircleShape)
                .border(2.dp, if (glow) Gold else Lavender, CircleShape),
            contentAlignment = Alignment.Center
        ) { Text("♟", color = Color.White, fontSize = 42.sp) }
        Spacer(Modifier.height(6.dp))
        Text(label, color = Color.White, fontSize = 11.sp)
    }
}
@Composable
private fun Stat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Muted, fontSize = 8.sp, letterSpacing = 1.sp)
        Text(value, color = Gold, fontSize = 19.sp, fontWeight = FontWeight.Bold)
    }
}
@Composable
private fun CardPanel(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(20.dp))
            .border(1.dp, Color(0xFF383451), RoundedCornerShape(20.dp)).padding(18.dp),
        content = content
    )
}
private fun formatTime(ms: Long): String {
    val seconds = (ms / 1000).coerceAtLeast(0)
    return String.format(java.util.Locale.US, "%d:%02d", seconds / 60, seconds % 60)
}

package com.moonlitball

import android.net.Uri
import android.provider.OpenableColumns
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
            val displayName = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }?.takeIf { it.isNotBlank() } ?: "已导入舞曲"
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
    DisposableEffect(soundEffects) { onDispose { soundEffects.release() } }

    LaunchedEffect(engine, isPlaying) {
        if (!isPlaying) {
            state = engine.snapshot(player.currentPosition)
        } else {
            while (isPlaying) {
                val previousMisses = state.miss
                state = engine.advance(player.currentPosition)
                if (state.miss > previousMisses && soundEnabled) soundEffects.play(Judgement.MISS)
                delay(16)
            }
        }
    }

    fun press(lane: DanceLane) {
        if (!isPlaying || state.finished) return
        val result = engine.hit(lane, player.currentPosition)
        if (soundEnabled) soundEffects.play(result.judgement)
        lastOffset = result.offsetMs
        state = engine.snapshot(player.currentPosition)
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF080D1B))) {
        BallroomBackdrop(Modifier.fillMaxSize())
        Row(Modifier.fillMaxSize().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(0.78f).fillMaxHeight()) {
                Row(
                    Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onBack, contentPadding = PaddingValues(horizontal = 10.dp)) {
                        Text("‹ 离开舞会", color = Color(0xFFE8D6A7), fontSize = 13.sp)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("THE GRAND BALLROOM", color = Color(0xFFE6C987), fontSize = 9.sp, letterSpacing = 3.sp, fontWeight = FontWeight.Bold)
                        Text(songName, color = Color(0xFFD5C9B0), fontSize = 10.sp, maxLines = 1)
                    }
                    TextButton(onClick = onPause, contentPadding = PaddingValues(horizontal = 10.dp)) {
                        Text(if (isPlaying) "Ⅱ 暂停" else "▶ 继续", color = Color(0xFFE8D6A7), fontSize = 13.sp)
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    BallroomStat("分数", state.score.toString())
                    BallroomStat("连击", state.combo.toString())
                    BallroomStat("准确率", "%.1f%%".format(state.accuracy))
                    BallroomStat("失误", state.miss.toString())
                }
                Box(
                    Modifier.fillMaxWidth().weight(1f)
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .border(1.dp, Color(0x997E6945), RoundedCornerShape(20.dp))
                ) {
                    // The falling-note lanes are integrated into the ballroom floor rather than placed in a separate game panel.
                    RhythmTrack(
                        notes = state.activeNotes,
                        positionMs = player.currentPosition,
                        modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 10.dp)
                    )
                    Column(
                        Modifier.align(Alignment.TopCenter).padding(top = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("✦  月 光 舞 池  ✦", color = Color(0xFFF0D89F), fontSize = 13.sp, letterSpacing = 4.sp, fontWeight = FontWeight.SemiBold)
                        Text("在乐声中，与舞伴共舞", color = Color(0xFFBDB6A5), fontSize = 9.sp, letterSpacing = 1.sp)
                    }
                    Row(
                        Modifier.align(Alignment.Center).padding(top = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(26.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BallroomDancer("你", true, isPlaying)
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("✧", color = Color(0xFFF0D89F), fontSize = 32.sp)
                            Text(state.lastJudgement?.displayName() ?: if (isPlaying) "跟随乐声" else "舞会暂停", color = state.lastJudgement?.displayColor() ?: Color(0xFFE8D6A7), fontSize = 19.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                            Text(lastOffset?.let { "节奏偏差  \${if (it > 0) "+" else ""}\${it} ms" } ?: "等待下一段旋律", color = Color(0xFFC7B99A), fontSize = 9.sp)
                        }
                        BallroomDancer("舞伴", false, isPlaying)
                    }
                    if (state.finished) {
                        Column(
                            Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("舞会圆满结束", color = Color(0xFFF0D89F), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Text("\${state.score} 分  ·  最高连击 \${state.maxCombo}", color = Color(0xFFE0D2B5), fontSize = 11.sp)
                        }
                    }
                    if (!isPlaying && !state.finished) {
                        Text("PAUSED", Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp), color = Color(0x99F0D89F), fontSize = 9.sp, letterSpacing = 4.sp)
                    }
                }
            }
            Column(
                Modifier.weight(0.22f).fillMaxHeight()
                    .background(Brush.verticalGradient(listOf(Color(0xE61A2030), Color(0xE60D1422))), RoundedCornerShape(18.dp))
                    .border(1.dp, Color(0x997E6945), RoundedCornerShape(18.dp))
                    .padding(horizontal = 10.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Text("舞 步", color = Color(0xFFF0D89F), fontSize = 16.sp, letterSpacing = 4.sp, fontWeight = FontWeight.Bold)
                Text("随旋律触碰符文", color = Color(0xFFBDB6A5), fontSize = 9.sp)
                Spacer(Modifier.height(2.dp))
                DanceLane.values().forEachIndexed { index, lane ->
                    RuneDanceButton(
                        lane = lane,
                        index = index,
                        enabled = isPlaying && !state.finished,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        onClick = { press(lane) }
                    )
                }
                Text("P  \${state.perfect}     G  \${state.great}", color = Color(0xFFE8D6A7), fontSize = 9.sp)
                Text("M  \${state.miss}", color = Color(0xFFBDB6A5), fontSize = 9.sp)
                HorizontalDivider(color = Color(0x667E6945))
                TextButton(
                    onClick = { soundEnabled = !soundEnabled; soundEffects.setEnabled(soundEnabled) },
                    contentPadding = PaddingValues(2.dp)
                ) {
                    Text(if (soundEnabled) "♫ 音效开启" else "♫ 音效关闭", color = if (soundEnabled) Color(0xFFE8D6A7) else Color(0xFF8F8B83), fontSize = 10.sp)
                }
            }
        }
    }
}

@Composable
private fun BallroomBackdrop(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawRect(Brush.verticalGradient(listOf(Color(0xFF101B32), Color(0xFF17243A), Color(0xFF080D18))))
        // Tall gothic windows and their moonlit panes.
        for (i in 0..6) {
            val x = w * (0.07f + i * 0.145f)
            val top = h * 0.08f
            val bottom = h * 0.70f
            val half = w * 0.052f
            drawLine(Color(0x665C7291), androidx.compose.ui.geometry.Offset(x-half, bottom), androidx.compose.ui.geometry.Offset(x-half, top+h*0.10f), 2.dp.toPx())
            drawLine(Color(0x665C7291), androidx.compose.ui.geometry.Offset(x+half, bottom), androidx.compose.ui.geometry.Offset(x+half, top+h*0.10f), 2.dp.toPx())
            drawArc(Color(0x887D8AA0), 180f, 180f, false, androidx.compose.ui.geometry.Offset(x-half, top), androidx.compose.ui.geometry.Size(half*2, h*0.20f), style=Stroke(2.dp.toPx()))
            drawLine(Color(0x445F789B), androidx.compose.ui.geometry.Offset(x, top+h*0.08f), androidx.compose.ui.geometry.Offset(x, bottom), 1.dp.toPx())
            drawLine(Color(0x445F789B), androidx.compose.ui.geometry.Offset(x-half, h*0.38f), androidx.compose.ui.geometry.Offset(x+half, h*0.38f), 1.dp.toPx())
            drawRect(Color(0x182F5C88), androidx.compose.ui.geometry.Offset(x-half+3.dp.toPx(), top+h*0.12f), androidx.compose.ui.geometry.Size(half*2-6.dp.toPx(), bottom-top-h*0.12f))
        }
        // Distant candlelight.
        for (i in 0..16) {
            val x = w * ((i * 37 % 97) / 100f + 0.015f)
            val y = h * (0.13f + (i % 4) * 0.105f)
            drawCircle(Color(0x55F2C878), 8.dp.toPx(), androidx.compose.ui.geometry.Offset(x,y))
            drawCircle(Color(0xFFFFDFA0), 2.dp.toPx(), androidx.compose.ui.geometry.Offset(x,y))
            drawLine(Color(0x99D7B77B), androidx.compose.ui.geometry.Offset(x,y+3.dp.toPx()), androidx.compose.ui.geometry.Offset(x,y+14.dp.toPx()), 1.dp.toPx())
        }
        // Marble ballroom floor with perspective lines and a central inlaid medallion.
        val floorTop = h * 0.69f
        drawRect(Brush.verticalGradient(listOf(Color(0xAA19243A), Color(0xEE080D18)), startY=floorTop, endY=h), androidx.compose.ui.geometry.Offset(0f,floorTop), androidx.compose.ui.geometry.Size(w,h-floorTop))
        for (i in -7..7) {
            val x = w/2f + i*w*0.11f
            drawLine(Color(0x557F704F), androidx.compose.ui.geometry.Offset(w/2f,floorTop), androidx.compose.ui.geometry.Offset(x,h), 1.dp.toPx())
        }
        for (i in 1..5) {
            val y = floorTop + (h-floorTop) * (i/5f)
            drawLine(Color(0x447F704F), androidx.compose.ui.geometry.Offset(0f,y), androidx.compose.ui.geometry.Offset(w,y), 1.dp.toPx())
        }
        drawCircle(Color(0x557F704F), w*0.13f, androidx.compose.ui.geometry.Offset(w/2f,h*0.88f), style=Stroke(2.dp.toPx()))
        drawCircle(Color(0x447F704F), w*0.105f, androidx.compose.ui.geometry.Offset(w/2f,h*0.88f), style=Stroke(1.dp.toPx()))
        drawLine(Color(0x667F704F), androidx.compose.ui.geometry.Offset(w*0.37f,h*0.88f), androidx.compose.ui.geometry.Offset(w*0.63f,h*0.88f), 1.dp.toPx())
    }
}

@Composable
private fun BallroomStat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Color(0xFFBDB6A5), fontSize = 8.sp, letterSpacing = 1.sp)
        Text(value, color = Color(0xFFF0D89F), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun RuneDanceButton(
    lane: DanceLane,
    index: Int,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val runeColors = listOf(Color(0xFF9FB9D8), Color(0xFFA8C9B8), Color(0xFFE3C58A), Color(0xFFD6A6B5))
    val color = runeColors[index % runeColors.size]
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = RoundedCornerShape(13.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, color.copy(alpha = if (enabled) 0.8f else 0.25f)),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = Color(0x553A4050),
            contentColor = Color(0xFFF3E6C8),
            disabledContentColor = Color(0xFF777779),
            disabledContainerColor = Color(0x33232B38)
        ),
        contentPadding = PaddingValues(3.dp)
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(listOf("✧", "◇", "✦", "❖")[index % 4], color = color, fontSize = 19.sp)
            Text(lane.label, color = if (enabled) Color(0xFFF3E6C8) else Color(0xFF777779), fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun BallroomDancer(label: String, glow: Boolean, isPlaying: Boolean) {
    val transition = rememberInfiniteTransition(label = "ballroom-dance")
    val sway by transition.animateFloat(
        initialValue = -1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 920, delayMillis = if (glow) 0 else 460),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ballroom-sway"
    )
    val motion = if (isPlaying) sway else 0f
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(width = 76.dp, height = 112.dp).graphicsLayer {
                rotationZ = motion * 4.5f
                translationY = kotlin.math.abs(motion) * -3.dp.toPx()
            },
            contentAlignment = Alignment.Center
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val cx = size.width / 2f
                val robe = if (glow) Color(0xFF7183A2) else Color(0xFF8C6F78)
                drawCircle(Color(0x33F0D89F), size.width*0.43f, androidx.compose.ui.geometry.Offset(cx,size.height*0.34f))
                drawCircle(Color(0xFFE4C9A0), size.width*0.115f, androidx.compose.ui.geometry.Offset(cx,size.height*0.18f))
                drawLine(Color(0xFF332C35), androidx.compose.ui.geometry.Offset(cx,size.height*0.29f), androidx.compose.ui.geometry.Offset(cx,size.height*0.56f), size.width*0.22f)
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(cx-size.width*0.10f,size.height*0.31f)
                    lineTo(cx-size.width*0.31f,size.height*0.87f)
                    quadraticTo(cx,size.height*0.99f,cx+size.width*0.31f,size.height*0.87f)
                    lineTo(cx+size.width*0.10f,size.height*0.31f)
                    close()
                }
                drawPath(path, Brush.verticalGradient(listOf(robe, robe.copy(alpha=0.45f))))
                drawLine(Color(0xFFE6CB8E), androidx.compose.ui.geometry.Offset(cx-size.width*0.12f,size.height*0.39f), androidx.compose.ui.geometry.Offset(cx+size.width*0.12f,size.height*0.39f), 2.dp.toPx())
                drawLine(Color(0xFFD8C7A8), androidx.compose.ui.geometry.Offset(cx-size.width*0.10f,size.height*0.42f), androidx.compose.ui.geometry.Offset(cx-size.width*0.34f,size.height*0.52f), 3.dp.toPx())
                drawLine(Color(0xFFD8C7A8), androidx.compose.ui.geometry.Offset(cx+size.width*0.10f,size.height*0.42f), androidx.compose.ui.geometry.Offset(cx+size.width*0.34f,size.height*0.52f), 3.dp.toPx())
            }
        }
        Text(label, color = Color(0xFFE6D9BE), fontSize = 10.sp, letterSpacing = 2.sp)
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

package com.moonlitball

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.delay

private val Night = Color(0xFF090B1B)
private val Panel = Color(0xFF171A35)
private val Gold = Color(0xFFE8C982)
private val Lavender = Color(0xFFB8A7F5)
private val Muted = Color(0xFFAAA9C4)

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
    var songName by remember { mutableStateOf("尚未选择舞曲") }
    var songUri by remember { mutableStateOf<Uri?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var duration by remember { mutableStateOf(0L) }
    var position by remember { mutableStateOf(0L) }
    var screen by remember { mutableStateOf("home") }
    var score by remember { mutableStateOf(0) }
    var combo by remember { mutableStateOf(0) }
    var beatFlash by remember { mutableStateOf(false) }

    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) { }
            songUri = uri
            songName = uri.lastPathSegment?.substringAfterLast('/') ?: "已导入舞曲"
            player.setMediaItem(MediaItem.fromUri(uri))
            player.prepare()
            isPlaying = false
        }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) duration = player.duration.coerceAtLeast(0L)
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
            delay(100)
        }
    }
    LaunchedEffect(screen, isPlaying) {
        if (screen == "dance" && isPlaying) {
            while (true) {
                beatFlash = !beatFlash
                delay(500)
            }
        } else beatFlash = false
    }

    MaterialTheme {
        Surface(Modifier.fillMaxSize(), color = Night) {
            Box(Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color(0xFF17152F), Night, Color(0xFF090B1B)))
            )) {
                if (screen == "dance") {
                    DanceScreen(
                        songName, isPlaying, beatFlash, score, combo,
                        onBack = { player.pause(); screen = "home" },
                        onTap = { if (isPlaying) { score += 100; combo += 1 } },
                        onPause = { if (player.isPlaying) player.pause() else player.play() }
                    )
                } else {
                    HomeScreen(
                        songName, isPlaying, position, duration, songUri != null,
                        onImport = { audioPicker.launch(arrayOf("audio/*", "application/octet-stream")) },
                        onPlay = { if (player.isPlaying) player.pause() else player.play() },
                        onStartDance = {
                            if (songUri != null) {
                                score = 0; combo = 0; screen = "dance"
                                player.seekTo(0); player.play()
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
    onImport: () -> Unit, onPlay: () -> Unit, onStartDance: () -> Unit
) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("MOONLIT BALL", color = Gold, fontSize = 12.sp, letterSpacing = 5.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(18.dp))
        Text("月 下 舞 会", color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Light)
        Text("在月光与乐声中，开启今夜的舞会", color = Muted, fontSize = 13.sp)
        Spacer(Modifier.height(30.dp))
        BallroomEmblem()
        Spacer(Modifier.height(28.dp))
        CardPanel {
            Text("我的舞曲", color = Gold, fontSize = 13.sp, letterSpacing = 2.sp)
            Spacer(Modifier.height(12.dp))
            Text(songName, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(if (hasSong) "本地音乐 · 原文件播放" else "支持 FLAC / WAV / MP3 / M4A / AAC / OGG", color = Muted, fontSize = 11.sp)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onImport, modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF39345F))
                ) { Text("导入音乐", color = Color.White) }
                Button(
                    onClick = onPlay, enabled = hasSong, modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Gold, disabledContainerColor = Color(0xFF514B42))
                ) { Text(if (isPlaying) "暂停试听" else "试听", color = Night) }
            }
            if (hasSong) {
                Spacer(Modifier.height(8.dp))
                Text("${formatTime(position)} / ${formatTime(duration)}", color = Muted, fontSize = 11.sp)
            }
        }
        Spacer(Modifier.height(18.dp))
        Button(
            onClick = onStartDance, enabled = hasSong,
            modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Gold, disabledContainerColor = Color(0xFF514B42))
        ) { Text("进入舞会", color = Night, fontSize = 17.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp) }
        Spacer(Modifier.weight(1f))
        Text("节奏 · 舞步 · 默契", color = Color(0xFF77758F), fontSize = 11.sp, letterSpacing = 3.sp)
    }
}

@Composable
private fun DanceScreen(
    songName: String, isPlaying: Boolean, beatFlash: Boolean, score: Int, combo: Int,
    onBack: () -> Unit, onTap: () -> Unit, onPause: () -> Unit
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = onBack, colors = ButtonDefaults.buttonColors(containerColor = Panel)) { Text("离开", color = Color.White) }
            Text("月光圆舞曲", color = Gold, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Button(onClick = onPause, colors = ButtonDefaults.buttonColors(containerColor = Panel)) { Text(if (isPlaying) "暂停" else "继续", color = Color.White) }
        }
        Spacer(Modifier.height(12.dp))
        Text(songName, color = Muted, fontSize = 11.sp, maxLines = 1)
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Stat("SCORE", score.toString()); Stat("COMBO", combo.toString()); Stat("RANK", if (score > 5000) "A" else "—")
        }
        Spacer(Modifier.height(20.dp))
        Box(
            Modifier.fillMaxWidth().weight(1f)
                .background(Brush.verticalGradient(listOf(Color(0xFF29234D), Panel, Color(0xFF101329))), RoundedCornerShape(26.dp))
                .border(1.dp, Color(0xFF5D527C), RoundedCornerShape(26.dp)),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("✦", color = Gold, fontSize = 30.sp)
                Text("双人共舞", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Light)
                Text("PARTNER DANCE", color = Lavender, fontSize = 10.sp, letterSpacing = 4.sp)
                Spacer(Modifier.height(28.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Dancer("你", beatFlash); Text("✧", color = Gold, fontSize = 30.sp); Dancer("舞伴", !beatFlash)
                }
                Spacer(Modifier.height(24.dp))
                Text(if (isPlaying) "跟随节拍，点击下方舞步" else "已暂停", color = Gold, fontSize = 13.sp)
            }
        }
        Spacer(Modifier.height(18.dp))
        Text("节奏输入", color = Muted, fontSize = 11.sp, letterSpacing = 3.sp)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf("左", "下", "上", "右").forEach { label ->
                Button(
                    onClick = onTap, enabled = isPlaying,
                    modifier = Modifier.weight(1f).height(64.dp), shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF39345F), disabledContainerColor = Panel)
                ) { Text(label, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("基础操作原型：正式谱面判定与舞步动画将在后续迭代接入", color = Color(0xFF77758F), fontSize = 10.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun BallroomEmblem() {
    Box(Modifier.size(190.dp).border(1.dp, Color(0xFF6E5D8D), CircleShape).padding(12.dp).border(1.dp, Color(0xFFB49A70), CircleShape), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("✧", color = Gold, fontSize = 36.sp); Text("☾", color = Lavender, fontSize = 62.sp); Text("✦  ✦  ✦", color = Gold, fontSize = 14.sp)
        }
    }
}
@Composable
private fun Dancer(label: String, glow: Boolean) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(88.dp).background(if (glow) Color(0xFF66558E) else Color(0xFF3B426B), CircleShape).border(2.dp, if (glow) Gold else Lavender, CircleShape), contentAlignment = Alignment.Center) {
            Text("♟", color = Color.White, fontSize = 44.sp)
        }
        Spacer(Modifier.height(8.dp)); Text(label, color = Color.White, fontSize = 12.sp)
    }
}
@Composable
private fun Stat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Muted, fontSize = 9.sp, letterSpacing = 2.sp)
        Text(value, color = Gold, fontSize = 21.sp, fontWeight = FontWeight.Bold)
    }
}
@Composable
private fun CardPanel(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(20.dp)).border(1.dp, Color(0xFF383451), RoundedCornerShape(20.dp)).padding(18.dp), content = content)
}
private fun formatTime(ms: Long): String {
    val seconds = (ms / 1000).coerceAtLeast(0)
    return String.format(java.util.Locale.US, "%d:%02d", seconds / 60, seconds % 60)
}

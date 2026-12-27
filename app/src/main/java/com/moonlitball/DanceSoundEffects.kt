package com.moonlitball

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import com.moonlitball.rhythm.Judgement
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.sin

/** Small synthesized judgement cues; no external sound assets are required. */
class DanceSoundEffects(context: Context) {
    private val pool = SoundPool.Builder()
        .setMaxStreams(4)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()
    private val sounds = mutableMapOf<Judgement, Int>()
    private val loadedSoundIds = mutableSetOf<Int>()
    private var loaded = false
    private var enabled = true

    init {
        val cues = mapOf(
            Judgement.PERFECT to listOf(880.0, 1320.0),
            Judgement.GREAT to listOf(740.0),
            Judgement.GOOD to listOf(520.0),
            Judgement.MISS to listOf(220.0, 165.0)
        )
        val files = cues.mapValues { (judgement, frequencies) ->
            val file = File(context.cacheDir, "moonlit-${judgement.name.lowercase()}.wav")
            FileOutputStream(file).use { it.write(makeWave(frequencies)) }
            file
        }
        pool.setOnLoadCompleteListener { _, sampleId, status ->
            if (status == 0) {
                loadedSoundIds += sampleId
                loaded = sounds.isNotEmpty() && loadedSoundIds.size == sounds.size
            }
        }
        files.forEach { (judgement, file) ->
            sounds[judgement] = pool.load(file.absolutePath, 1)
        }
    }

    fun setEnabled(value: Boolean) { enabled = value }

    fun play(judgement: Judgement) {
        if (enabled && loaded) sounds[judgement]?.let { pool.play(it, 0.72f, 0.72f, 1, 0, 1f) }
    }

    fun release() {
        pool.release()
    }

    private fun makeWave(frequencies: List<Double>): ByteArray {
        val sampleRate = 22050
        val durationMs = if (frequencies.size > 1) 190 else 135
        val count = sampleRate * durationMs / 1000
        val pcm = ByteArrayOutputStream(count * 2)
        for (i in 0 until count) {
            val t = i.toDouble() / sampleRate
            val fadeIn = (i / (sampleRate * 0.008)).coerceIn(0.0, 1.0)
            val fadeOut = ((count - i).toDouble() / (sampleRate * 0.045)).coerceIn(0.0, 1.0)
            val envelope = fadeIn * fadeOut
            val sample = frequencies.sumOf { sin(2.0 * PI * it * t) } / frequencies.size
            val value = (sample * envelope * 10500).toInt().coerceIn(-32768, 32767)
            pcm.write(value and 0xff)
            pcm.write((value shr 8) and 0xff)
        }
        val data = pcm.toByteArray()
        val header = ByteArrayOutputStream(44)
        fun ascii(value: String) { header.write(value.toByteArray(Charsets.US_ASCII)) }
        fun le(value: Int) {
            header.write(value and 0xff); header.write((value shr 8) and 0xff)
            header.write((value shr 16) and 0xff); header.write((value shr 24) and 0xff)
        }
        ascii("RIFF"); le(36 + data.size); ascii("WAVE")
        ascii("fmt "); le(16); header.write(1); header.write(0)
        header.write(1); header.write(0); le(sampleRate); le(sampleRate * 2)
        header.write(2); header.write(0); header.write(16); header.write(0)
        ascii("data"); le(data.size); header.write(data)
        return header.toByteArray()
    }
}

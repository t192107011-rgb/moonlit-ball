package com.moonlitball.rhythm

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.sqrt

class AudioAnalysisException(val stage: String, message: String, cause: Throwable? = null) : Exception(message, cause)

data class AudioTrackAnalysis(
    val beatAnalysis: BeatAnalysis,
    val chart: List<ChartNote>
)

/**
 * Decodes the selected local audio through Android's platform codecs and analyzes
 * up to the first 90 seconds. Only a compact RMS envelope is retained in memory.
 */
suspend fun analyzeAudioFile(
    context: Context,
    uri: Uri,
    analysisLimitMs: Long = 90_000L
): AudioTrackAnalysis = withContext(Dispatchers.IO) {
    require(analysisLimitMs in 15_000L..180_000L)

    val extractor = MediaExtractor()
    var codec: MediaCodec? = null
    var stage = "读取音频文件"
    try {
        stage = "读取音频文件"
        extractor.setDataSource(context, uri, null)
        var audioTrack = -1
        var audioFormat: MediaFormat? = null
        for (index in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(index)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) {
                audioTrack = index
                audioFormat = format
                break
            }
        }
        require(audioTrack >= 0 && audioFormat != null) { "没有找到可解码的音轨。请确认文件包含音频轨道。" }

        stage = "初始化音频解码器"
        val mime = audioFormat.getString(MediaFormat.KEY_MIME)!!
        val trackDurationMs = if (audioFormat.containsKey(MediaFormat.KEY_DURATION)) {
            (audioFormat.getLong(MediaFormat.KEY_DURATION) / 1000L).coerceAtLeast(0L)
        } else 0L
        extractor.selectTrack(audioTrack)
        codec = MediaCodec.createDecoderByType(mime)
        codec.configure(audioFormat, null, null, 0)
        codec.start()

        val envelope = ArrayList<Float>()
        val lowEnvelope = ArrayList<Float>()
        val midEnvelope = ArrayList<Float>()
        val highEnvelope = ArrayList<Float>()
        var sampleRate = audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
        var lowAlpha = (1.0 - kotlin.math.exp(-2.0 * Math.PI * 180.0 / sampleRate)).coerceIn(0.0, 1.0)
        var midAlpha = (1.0 - kotlin.math.exp(-2.0 * Math.PI * 2_000.0 / sampleRate)).coerceIn(0.0, 1.0)
        var inputDone = false
        var outputDone = false
        var frameCount = 0L
        var blockFrames = 0
        var blockEnergy = 0.0
        var lowEnergy = 0.0
        var midEnergy = 0.0
        var highEnergy = 0.0
        var lowState = 0.0
        var midLowState = 0.0
        val framesPerBlock = 1024
        val limitFrames = analysisLimitMs * sampleRate / 1000L
        val info = MediaCodec.BufferInfo()
        var lastProgressAt = SystemClock.elapsedRealtime()

        stage = "解码 PCM 音频数据"
        while (!outputDone && frameCount < limitFrames) {
            coroutineContext.ensureActive()
            if (SystemClock.elapsedRealtime() - lastProgressAt > 30_000L) {
                throw IllegalStateException("解码器连续 30 秒没有处理进展，可能不支持该音频编码。")
            }

            if (!inputDone) {
                val inputIndex = codec.dequeueInputBuffer(10_000)
                if (inputIndex >= 0) {
                    val input = codec.getInputBuffer(inputIndex)!!
                    input.clear()
                    val size = extractor.readSampleData(input, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(
                            inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                        )
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(
                            inputIndex, 0, size, extractor.sampleTime, 0
                        )
                        extractor.advance()
                        lastProgressAt = SystemClock.elapsedRealtime()
                    }
                }
            }

            when (val outputIndex = codec.dequeueOutputBuffer(info, 10_000)) {
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val outputFormat = codec.outputFormat
                    sampleRate = outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    require(sampleRate > 0 && channels in 1..8) { "解码器返回了无效的采样率或声道数。" }
                    lowAlpha = (1.0 - kotlin.math.exp(-2.0 * Math.PI * 180.0 / sampleRate)).coerceIn(0.0, 1.0)
                    midAlpha = (1.0 - kotlin.math.exp(-2.0 * Math.PI * 2_000.0 / sampleRate)).coerceIn(0.0, 1.0)
                    if (outputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                        pcmEncoding = outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                    }
                    require(pcmEncoding in setOf(AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_8BIT, AudioFormat.ENCODING_PCM_16BIT)) {
                        "暂不支持解码器输出的 PCM 格式：$pcmEncoding"
                    }
                    lastProgressAt = SystemClock.elapsedRealtime()
                }
                MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                else -> if (outputIndex >= 0) {
                    lastProgressAt = SystemClock.elapsedRealtime()
                    val output = codec.getOutputBuffer(outputIndex)
                    if (output != null && info.size > 0) {
                        output.position(info.offset)
                        output.limit(info.offset + info.size)
                        val pcm = output.slice().order(ByteOrder.LITTLE_ENDIAN)
                        val bytesPerSample = when (pcmEncoding) {
                            AudioFormat.ENCODING_PCM_FLOAT -> 4
                            AudioFormat.ENCODING_PCM_8BIT -> 1
                            else -> 2
                        }
                        val frameBytes = channels * bytesPerSample
                        while (pcm.remaining() >= frameBytes && frameCount < limitFrames) {
                            var monoSample = 0.0
                            repeat(channels) {
                                val value = when (pcmEncoding) {
                                    AudioFormat.ENCODING_PCM_FLOAT -> pcm.float.toDouble()
                                    AudioFormat.ENCODING_PCM_8BIT -> ((pcm.get().toInt() and 0xff) - 128) / 128.0
                                    else -> pcm.short / 32768.0
                                }
                                monoSample += value / channels
                            }
                            lowState += lowAlpha * (monoSample - lowState)
                            midLowState += midAlpha * (monoSample - midLowState)
                            val midSample = midLowState - lowState
                            val highSample = monoSample - midLowState
                            blockEnergy += monoSample * monoSample
                            lowEnergy += lowState * lowState
                            midEnergy += midSample * midSample
                            highEnergy += highSample * highSample
                            blockFrames++
                            frameCount++
                            if (blockFrames == framesPerBlock) {
                                envelope += sqrt(blockEnergy / blockFrames).toFloat()
                                lowEnvelope += sqrt(lowEnergy / blockFrames).toFloat()
                                midEnvelope += sqrt(midEnergy / blockFrames).toFloat()
                                highEnvelope += sqrt(highEnergy / blockFrames).toFloat()
                                blockEnergy = 0.0
                                lowEnergy = 0.0
                                midEnergy = 0.0
                                highEnergy = 0.0
                                blockFrames = 0
                            }
                        }
                    }
                    outputDone = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    codec.releaseOutputBuffer(outputIndex, false)
                }
            }
        }

        if (blockFrames > 0) {
            envelope += sqrt(blockEnergy / blockFrames).toFloat()
            lowEnvelope += sqrt(lowEnergy / blockFrames).toFloat()
            midEnvelope += sqrt(midEnergy / blockFrames).toFloat()
            highEnvelope += sqrt(highEnergy / blockFrames).toFloat()
        }
        val minimumAnalysisFrames = (8_000.0 * sampleRate / (framesPerBlock * 1000.0)).toInt()
        require(envelope.size >= minimumAnalysisFrames) {
            "有效音频不足 8 秒，无法可靠估算节拍。请使用更长的片段，或改用手动 BPM 制谱。"
        }
        stage = "识别节拍与 BPM"
        val hopMs = framesPerBlock * 1000.0 / sampleRate
        val beatAnalysis = BeatAnalyzer.analyze(
            BeatFeatureEnvelope(envelope, lowEnvelope, midEnvelope, highEnvelope),
            hopMs
        )
        AudioTrackAnalysis(
            beatAnalysis,
            BeatAnalyzer.createChart(beatAnalysis, trackDurationMs.takeIf { it > 0L })
        )
    } catch (error: CancellationException) {
        throw error
    } catch (error: AudioAnalysisException) {
        throw error
    } catch (error: Exception) {
        val detail = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
        throw AudioAnalysisException(stage, detail, error)
    } finally {
        try { codec?.stop() } catch (_: IllegalStateException) { }
        codec?.release()
        extractor.release()
    }
}

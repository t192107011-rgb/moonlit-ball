package com.moonlitball.rhythm

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot

data class FrequencyBandEnergy(
    val broadband: Float,
    val low: Float,
    val mid: Float,
    val high: Float
)

/**
 * Stateful 1024-point radix-2 FFT spectral-flux extractor.
 * Bands are split at 150 Hz and 2 kHz; only positive magnitude changes count,
 * making attacks more prominent than sustained tones.
 */
class FrequencyFeatureExtractor(
    private val sampleRate: Int,
    private val frameSize: Int = 1024
) {
    private val previousMagnitude = DoubleArray(frameSize / 2 + 1)
    private val real = DoubleArray(frameSize)
    private val imaginary = DoubleArray(frameSize)

    init {
        require(sampleRate > 0)
        require(frameSize >= 256 && (frameSize and (frameSize - 1)) == 0) {
            "FFT frame size must be a power of two"
        }
    }

    fun analyze(samples: DoubleArray): FrequencyBandEnergy {
        require(samples.size == frameSize)
        var rms = 0.0
        for (i in 0 until frameSize) {
            val sample = samples[i].coerceIn(-1.0, 1.0)
            rms += sample * sample
            val window = 0.5 - 0.5 * cos(2.0 * PI * i / (frameSize - 1))
            real[i] = sample * window
            imaginary[i] = 0.0
        }
        fft()
        var low = 0.0
        var mid = 0.0
        var high = 0.0
        val nyquist = sampleRate / 2.0
        for (bin in 1 until previousMagnitude.size) {
            val frequency = bin * sampleRate.toDouble() / frameSize
            val magnitude = hypot(real[bin], imaginary[bin]) / frameSize
            val flux = (magnitude - previousMagnitude[bin]).coerceAtLeast(0.0)
            previousMagnitude[bin] = magnitude
            when {
                frequency < 150.0 -> low += flux
                frequency < 2_000.0 -> mid += flux
                else -> high += flux
            }
        }
        val broadband = low + mid + high
        return FrequencyBandEnergy(
            kotlin.math.sqrt(rms / frameSize).toFloat(),
            low.toFloat(), mid.toFloat(), high.toFloat()
        ).let { it.copy(broadband = (broadband + it.broadband * 0.05).toFloat()) }
    }

    private fun fft() {
        var j = 0
        for (i in 1 until frameSize) {
            var bit = frameSize shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val r = real[i]; real[i] = real[j]; real[j] = r
                val im = imaginary[i]; imaginary[i] = imaginary[j]; imaginary[j] = im
            }
        }
        var length = 2
        while (length <= frameSize) {
            val angle = -2.0 * PI / length
            val stepReal = cos(angle)
            val stepImaginary = kotlin.math.sin(angle)
            var start = 0
            while (start < frameSize) {
                var wr = 1.0
                var wi = 0.0
                for (offset in 0 until length / 2) {
                    val even = start + offset
                    val odd = even + length / 2
                    val tr = wr * real[odd] - wi * imaginary[odd]
                    val ti = wr * imaginary[odd] + wi * real[odd]
                    real[odd] = real[even] - tr
                    imaginary[odd] = imaginary[even] - ti
                    real[even] += tr
                    imaginary[even] += ti
                    val nextWr = wr * stepReal - wi * stepImaginary
                    wi = wr * stepImaginary + wi * stepReal
                    wr = nextWr
                }
                start += length
            }
            length = length shl 1
        }
    }
}

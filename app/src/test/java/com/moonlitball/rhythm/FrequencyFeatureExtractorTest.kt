package com.moonlitball.rhythm

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class FrequencyFeatureExtractorTest {
    private fun tone(bin: Int, amplitude: Double = 0.8): DoubleArray =
        DoubleArray(1024) { index ->
            amplitude * sin(2.0 * PI * bin * index / 1024.0)
        }

    @Test fun separatesLowMidAndHighFrequencyAttacks() {
        val low = FrequencyFeatureExtractor(44_100).analyze(tone(2))
        val mid = FrequencyFeatureExtractor(44_100).analyze(tone(32))
        val high = FrequencyFeatureExtractor(44_100).analyze(tone(128))

        assertTrue("low tone should dominate low band", low.low > low.mid * 4f)
        assertTrue("mid tone should dominate mid band", mid.mid > mid.low * 4f)
        assertTrue("high tone should dominate high band", high.high > high.mid * 4f)
    }

    @Test fun spectralFluxRespondsToAttacksNotOnlySustainedEnergy() {
        val extractor = FrequencyFeatureExtractor(44_100)
        val first = extractor.analyze(tone(32))
        val sustained = extractor.analyze(tone(32))
        assertTrue(first.mid > 0f)
        assertTrue(sustained.mid < first.mid * 0.05f)
        assertTrue(sustained.broadband > 0f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonPowerOfTwoFftSize() {
        FrequencyFeatureExtractor(44_100, 1000)
    }
}

package dev.openassist.core.wake

import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeWordMatcherTest {
    private fun sequence(count: Int, dims: Int = 26, seed: Int = 0): List<FloatArray> =
        List(count) { frame ->
            FloatArray(dims) { d ->
                sin((frame + 1) * 0.31f * (d + 1) + seed * 0.17f) * 2f
            }
        }

    @Test
    fun identicalSequenceScoresNearZero() {
        val frames = sequence(40)
        val template = WakeWordTemplate.fromFrames(frames)
        val matcher = WakeWordMatcher(template, threshold = 0.5f)
        val score = matcher.score(frames)
        assertTrue("score was $score", score < 0.001f)
        assertTrue(matcher.matches(frames))
    }

    @Test
    fun matchesTemplateWhenCommandFollowsWakePhrase() {
        val wake = sequence(40, seed = 1)
        val command = sequence(80, seed = 9)
        val template = WakeWordTemplate.fromFrames(wake)
        val matcher = WakeWordMatcher(template, threshold = 0.5f)
        assertTrue(matcher.matches(wake + command))
    }

    @Test
    fun differentSequenceDoesNotMatch() {
        val template = WakeWordTemplate.fromFrames(sequence(40, seed = 2))
        val matcher = WakeWordMatcher(template, threshold = 0.5f)
        val other = sequence(40, seed = 5)
        val score = matcher.score(other)
        assertTrue("score was $score", score > 0.5f)
        assertFalse(matcher.matches(other))
    }

    @Test
    fun tooShortCandidateIsRejected() {
        val template = WakeWordTemplate.fromFrames(sequence(60))
        val matcher = WakeWordMatcher(template, threshold = 10f)
        assertEquals(Float.POSITIVE_INFINITY, matcher.score(sequence(5)))
    }

    @Test
    fun rejectsWakeTemplateBuriedInsideLongerSpeech() {
        val candidate = sequence(30, seed = 3) + sequence(40, seed = 1)
        val template = WakeWordTemplate.fromFrames(sequence(40, seed = 1))
        val matcher = WakeWordMatcher(template, threshold = 0.5f)
        assertFalse(matcher.matches(candidate))
    }
}

class WakeWordTemplateCodecTest {
    @Test
    fun encodeDecodeRoundTrip() {
        val frames = List(12) { i -> FloatArray(26) { d -> i + d * 0.25f } }
        val template = WakeWordTemplate.fromFrames(frames)
        val raw = template.encode()
        val decoded = WakeWordTemplate.decode(raw)
        assertNotNull(decoded)
        assertEquals(12, decoded!!.frameCount)
        assertEquals(26, decoded.featureDim)
        for (i in frames.indices) {
            for (d in frames[i].indices) {
                assertEquals(frames[i][d], decoded.frames[i][d], 0.0001f)
            }
        }
    }

    @Test
    fun decodeRejectsGarbage() {
        assertEquals(null, WakeWordTemplate.decode(""))
        assertEquals(null, WakeWordTemplate.decode("not-base64!!"))
        assertEquals(null, WakeWordTemplate.decode("AAAA"))
    }
}

class MfccExtractorTest {
    private fun tone(freq: Double, durationMs: Int, amplitude: Double = 0.35): ShortArray {
        val count = 16_000 * durationMs / 1000
        return ShortArray(count) { i ->
            (sin(2 * PI * freq * i / 16_000.0) * amplitude * 32767).toInt().toShort()
        }
    }

    @Test
    fun extractsFiniteFramesWithDeltas() {
        val extractor = MfccExtractor()
        val frames = extractor.extractPcm(tone(440.0, 200))
        assertTrue(frames.isNotEmpty())
        for (frame in frames) {
            assertEquals(extractor.featureDim, frame.features.size)
            assertTrue(frame.features.all { it.isFinite() })
            assertTrue(frame.db.isFinite())
        }
    }

    @Test
    fun streamingMatchesBatchExtraction() {
        val extractor = MfccExtractor()
        val pcm = tone(330.0, 300) + tone(660.0, 300)
        val batch = extractor.extractPcm(pcm)
        val stream = MfccStream(extractor)
        val streamed = ArrayList<FeatureFrame>()
        var offset = 0
        while (offset < pcm.size) {
            val count = minOf(1600, pcm.size - offset)
            streamed += stream.push(pcm, offset, count)
            offset += count
        }
        assertEquals(batch.size, streamed.size)
        for (i in batch.indices) {
            assertEquals(batch[i].db, streamed[i].db, 0.01f)
            for (d in batch[i].features.indices) {
                assertEquals(batch[i].features[d], streamed[i].features[d], 0.001f)
            }
        }
    }
}

class WakeWordDetectorTest {
    private fun tone(freq: Double, durationMs: Int, amplitude: Double = 0.35): ShortArray {
        val count = 16_000 * durationMs / 1000
        return ShortArray(count) { i ->
            (sin(2 * PI * freq * i / 16_000.0) * amplitude * 32767).toInt().toShort()
        }
    }

    private fun silence(durationMs: Int) = ShortArray(16_000 * durationMs / 1000)

    @Test
    fun detectsEnrolledPhraseFromStreamedAudio() {
        val phrase = tone(440.0, 180) + tone(880.0, 180) + tone(660.0, 180)
        val recording = silence(250) + phrase + silence(450)
        val template = WakeWordTemplate.fromPcm(recording)
        assertNotNull(template)

        val detector = WakeWordDetector(template!!, sensitivity = 1f)
        val stream = MfccStream()
        val audio = silence(350) + phrase + silence(500)
        var detected = false
        var offset = 0
        while (offset < audio.size && !detected) {
            val count = minOf(1600, audio.size - offset)
            for (frame in stream.push(audio, offset, count)) {
                if (detector.onFrame(frame)) {
                    detected = true
                    break
                }
            }
            offset += count
        }
        assertTrue(detected)
    }

    @Test
    fun ignoresSilenceAndUnrelatedAudio() {
        val phrase = tone(440.0, 180) + tone(880.0, 180) + tone(660.0, 180)
        val template = WakeWordTemplate.fromPcm(silence(250) + phrase + silence(450))!!
        val detector = WakeWordDetector(template, sensitivity = 1f)
        val stream = MfccStream()
        val audio = silence(800) + tone(1200.0, 150) + tone(300.0, 150) + silence(600)
        var detected = false
        var offset = 0
        while (offset < audio.size) {
            val count = minOf(1600, audio.size - offset)
            for (frame in stream.push(audio, offset, count)) {
                if (detector.onFrame(frame)) detected = true
            }
            offset += count
        }
        assertFalse(detected)
    }

    @Test
    fun sensitivityMapsToHigherThreshold() {
        assertTrue(
            WakeWordDetector.thresholdForSensitivity(1f) >
                WakeWordDetector.thresholdForSensitivity(0f)
        )
    }

}

class WakeSessionPolicyTest {
    @Test
    fun continuesWithinTwoMinutes() {
        val now = 1_000_000L
        assertTrue(WakeSessionPolicy.shouldContinueConversation(now, now))
        assertTrue(
            WakeSessionPolicy.shouldContinueConversation(
                now - WakeSessionPolicy.CONTINUE_WINDOW_MS,
                now
            )
        )
    }

    @Test
    fun startsNewAfterTwoMinutesOrWithoutHistory() {
        val now = 1_000_000L
        assertFalse(
            WakeSessionPolicy.shouldContinueConversation(
                now - WakeSessionPolicy.CONTINUE_WINDOW_MS - 1,
                now
            )
        )
        assertFalse(WakeSessionPolicy.shouldContinueConversation(null, now))
        assertFalse(WakeSessionPolicy.shouldContinueConversation(now + 1, now))
    }

    @Test
    fun supportsCustomWindow() {
        val now = 1_000_000L
        assertTrue(WakeSessionPolicy.shouldContinueConversation(now - 30_000, now, windowMs = 60_000))
        assertFalse(WakeSessionPolicy.shouldContinueConversation(now - 61_000, now, windowMs = 60_000))
    }

    @Test
    fun `remaining window time counts down to zero and ignores missing activity`() {
        val now = 1_000_000L
        assertEquals(null, WakeSessionPolicy.remainingMs(null, now, windowMs = 60_000))
        assertEquals(60_000L, WakeSessionPolicy.remainingMs(now, now, windowMs = 60_000))
        assertEquals(30_000L, WakeSessionPolicy.remainingMs(now - 30_000, now, windowMs = 60_000))
        assertEquals(0L, WakeSessionPolicy.remainingMs(now - 61_000, now, windowMs = 60_000))
        assertEquals(60_000L, WakeSessionPolicy.remainingMs(now + 1_000, now, windowMs = 60_000))
    }
}

class WakePhrasesTest {
    @Test
    fun recognizesDismissPhrases() {
        assertTrue(WakePhrases.isDismissPhrase("Stop."))
        assertTrue(WakePhrases.isDismissPhrase("  Never mind! "))
        assertTrue(WakePhrases.isDismissPhrase("that's all"))
        assertFalse(WakePhrases.isDismissPhrase("what's the weather"))
    }
}

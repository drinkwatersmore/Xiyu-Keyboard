package com.yuanzhe.kotomo.ime

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Covers the synthesized key clicks and their WAV files. */
class KeySoundTest {
    @Test
    fun clicksAreShortLoudAtOnceAndDecay() {
        for (click in KeySound.Click.entries) {
            val pcm = click.pcm()
            assertEquals(KeySound.RATE * click.lengthMs / 1000, pcm.size)
            val first = pcm.take(pcm.size / 4).maxOf { kotlin.math.abs(it.toInt()) }
            val last = pcm.takeLast(pcm.size / 4).maxOf { kotlin.math.abs(it.toInt()) }
            assertTrue("${click}: audible", first > Short.MAX_VALUE / 8)
            assertTrue("${click}: decays", last < first / 4)
            assertArrayEquals("${click}: the same every time", pcm, click.pcm())
        }
    }

    @Test
    fun wavHeaderDescribesMono16Bit() {
        val wav = KeySound.wav(shortArrayOf(1, -1, 2))
        assertEquals(44 + 6, wav.size)
        assertEquals("RIFF", String(wav, 0, 4))
        assertEquals("WAVE", String(wav, 8, 4))
        assertEquals(1, wav[22].toInt()) // one channel
        assertEquals(16, wav[34].toInt()) // bits per sample
    }

    @Test
    fun readyCueIsShortSoftAndFades() {
        val pcm = KeySound.chimePcm()
        assertEquals((KeySound.RATE * 0.18).toInt(), pcm.size)
        // No click at the start: the first 2 ms stay well under the peak.
        assertTrue("soft start", pcm.take(KeySound.RATE / 500).maxOf { kotlin.math.abs(it.toInt()) } < pcm.maxOf { kotlin.math.abs(it.toInt()) } / 2)
        val peak = pcm.maxOf { kotlin.math.abs(it.toInt()) }
        assertTrue("audible", peak > Short.MAX_VALUE / 4)
        assertTrue("fades out", pcm.takeLast(pcm.size / 10).maxOf { kotlin.math.abs(it.toInt()) } < peak / 6)
    }
}

package com.mochyy.mochymusic.crossmix

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.mochyy.mochymusic.constants.TransportEffect
import com.mochyy.mochymusic.playback.audio.CrossmixTransitionAudioProcessor
import com.mochyy.mochymusic.playback.tailFade
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

class TransportMovesTest {

    // every move starts where the music is and ends where it should: silent after leaving, dry after arriving
    @Test
    fun `moves start and end at the right level`() {
        val p = FxParams()
        for (effect in TransportEffect.entries) {
            for (lengthMs in listOf(500f, 2_000f, 10_000f)) {
                val name = "${effect.label} ${lengthMs}ms"
                effect.evaluate(CrossmixRole.Outgoing, 0f, lengthMs, p)
                assertTrue("$name out starts loud (${p.gain})", p.gain >= 0.7f)
                effect.evaluate(CrossmixRole.Outgoing, 1f, lengthMs, p)
                assertTrue("$name out ends silent (${p.gain})", p.gain <= 0.02f)

                effect.evaluate(CrossmixRole.Incoming, 0f, lengthMs, p)
                assertTrue("$name in starts silent (${p.gain})", p.gain <= 0.02f)
                effect.evaluate(CrossmixRole.Incoming, 1f, lengthMs, p)
                assertTrue("$name in ends at full level (${p.gain})", p.gain >= 0.98f)
                assertEquals("$name in ends without echo", 0f, p.echoSend, 1e-3f)
                assertEquals("$name in ends without reverb", 0f, p.reverbSend, 1e-3f)
                assertTrue("$name in ends unfiltered", p.lowCutHz < 1f && p.highCutHz >= FxParams.OpenHz - 1f)
                assertEquals("$name in ends uncrushed", 0f, p.crush, 1e-3f)
                assertEquals("$name in ends on the live deck", FxParams.Deck.Live, p.deck)
                assertEquals("$name in ends ungated", 0f, p.gateDepth, 1e-3f)
                assertEquals("$name in ends without flanger", 0f, p.flangerMix, 1e-3f)
                assertEquals("$name in ends without noise", 0f, p.noiseLevel, 1e-3f)
                assertEquals("$name in ends centred", 0f, p.orbit, 1e-3f)
                assertEquals("$name in makes no sound of its own", 0f, p.synthLevel, 0f)

                for (step in 0..100) {
                    for (role in CrossmixRole.entries) {
                        effect.evaluate(role, step / 100f, lengthMs, p)
                        assertFalse("$name $role NaN at $step", p.gain.isNaN() || p.highCutHz.isNaN() || p.lowCutHz.isNaN())
                    }
                }
            }
        }
    }

    // run through the real crossmix renderer: no clicks, no clipping, and silence once the leaving side is done
    @Test
    fun `moves render cleanly through the crossmix renderer`() {
        for (effect in TransportEffect.entries) {
            for (role in CrossmixRole.entries) {
                val lengthMs = 2_000f
                val out = render(effect, role, lengthMs, seconds = 3.5)
                val name = "${effect.label} $role"
                var maxJump = 0f
                for (i in 1 until out.size) {
                    assertFalse("$name NaN at $i", out[i].isNaN())
                    assertTrue("$name clipped at $i", abs(out[i]) <= 1f)
                    maxJump = maxOf(maxJump, abs(out[i] - out[i - 1]))
                }
                assertTrue("$name jump $maxJump", maxJump < 0.6f)
                val rate = 44_100
                // anchored at 1 s: the fade runs 1..3 s
                if (role == CrossmixRole.Outgoing) {
                    assertTrue("$name loud before the fade", rms(out, 0, rate) > 0.25f)
                    assertTrue("$name silent once done", rms(out, (3.25 * rate).toInt(), out.size) < 1e-3f)
                } else {
                    assertTrue("$name quiet as it arrives", rms(out, rate, (rate * 1.05).toInt()) < 0.12f)
                    assertTrue("$name full once arrived", rms(out, (3.1 * rate).toInt(), out.size) > 0.3f)
                }
            }
        }
    }

    // on a phone the effect is armed with up to three quarters of a second already sent ahead, and both songs play at once
    @Test
    fun `a scratch is heard over the next song, whatever the length`() {
        val rate = 44_100
        for (effect in listOf(TransportEffect.SCRATCH, TransportEffect.SCRATCH_WASH)) for (lengthMs in listOf(2_000f, 5_000f, 10_000f)) {
            val seconds = 1.0 + lengthMs / 1_000.0
            val out = render(effect, CrossmixRole.Outgoing, lengthMs, seconds, armedLateMs = 750)
            val next = render(effect, CrossmixRole.Incoming, lengthMs, seconds)
            var heard = 0
            for (i in 0 until (seconds * 16).toInt()) {
                val from = i * rate / 16
                val to = min(from + rate / 16, out.size)
                val crossings = (from + 1 until to).count { (out[it] >= 0f) != (out[it - 1] >= 0f) }
                val volume = tailFade(((i / 16f - 1f) * 1_000f / lengthMs).coerceIn(0f, 1f))
                if (abs(crossings - 55) > 12 && rms(out, from, to) * volume > rms(next, from, to)) heard++
            }
            // in sixteenths of a second: at least half a second of it on a short fade, over a second on the rest
            assertTrue("${effect.label} $lengthMs ms: only $heard sixteenths heard", heard >= if (lengthMs < 3_000f) 6 else 16)
        }
    }

    @Test
    fun `a sound keeps its beginning when the first of the fade was already sent`() {
        val rate = 44_100
        for (effect in listOf(TransportEffect.SIREN, TransportEffect.LASER)) {
            val out = render(effect, CrossmixRole.Outgoing, 5_000f, 6.0, armedLateMs = 750)
            // armed at 1.75 s, so it should be going from 1.9 s, in sixteenths of a second
            val heard = (0 until 6).count { i ->
                val from = ((1.92 + i / 16.0) * rate).toInt()
                abs((from + 1 until from + rate / 16).count { (out[it] >= 0f) != (out[it - 1] >= 0f) } - 55) > 8
            }
            assertTrue("${effect.label} heard in $heard of 6", heard >= 4)
        }
    }

    // the slack above allows for noise and crushing; a scratch of a plain note has neither, so any step in it is a click
    @Test
    fun `a scratch never clicks, however it is timed`() {
        for (effect in listOf(TransportEffect.SCRATCH, TransportEffect.SCRATCH_WASH)) for (late in listOf(0, 250, 750)) for (block in listOf(1_024, 1_153, 33)) {
            val out = render(effect, CrossmixRole.Outgoing, 5_000f, 6.5, armedLateMs = late, block = block)
            val jump = ((1_000 + late) * 44_100 / 1_000 + 1 until out.size).maxOf { abs(out[it] - out[it - 1]) }
            assertTrue("${effect.label} armed $late ms late in blocks of $block steps by $jump", jump < 0.2f)
        }
    }

    private fun render(effect: TransportEffect, role: CrossmixRole, lengthMs: Float, seconds: Double, armedLateMs: Int = -1_000, block: Int = 1_024): FloatArray {
        val rate = 44_100
        val firstFrame = (1_000 + armedLateMs) * rate / 1_000
        val processor = CrossmixTransitionAudioProcessor()
        processor.configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_16BIT))
        processor.flush()
        processor.arm(
            CrossmixTransitionAudioProcessor.Script(
                role = role,
                style = CrossmixStyle.SilkBlend,
                variation = 0,
                lengthBeats = 1f,
                anchorMs = 1_000.0,
                mediaPerBeatMs = lengthMs.toDouble(),
                musicalBeatMs = 500.0,
                endBeat = if (role == CrossmixRole.Outgoing) 1.5f else 1f,
                calibrationMs = 0.0,
                calibrationNanos = 0L,
                transport = effect,
                transportLengthMs = lengthMs,
            )
        )
        val frames = (seconds * rate).toInt()
        val output = FloatArray(frames)
        var frame = firstFrame
        var settled = false
        while (frame < frames) {
            val count = minOf(block, frames - frame)
            val buffer = ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder())
            for (i in 0 until count) {
                val s = (0.5 * sin(2 * PI * 440.0 * (frame + i) / rate) * 32_767).toInt().toShort()
                buffer.putShort(s); buffer.putShort(s)
            }
            buffer.flip()
            // the controller fades the leaving side's tails out once the move is over, as here
            if (role == CrossmixRole.Outgoing && frame >= (1.0 + lengthMs / 1_000.0) * rate && !settled) {
                processor.fadeOutNow()
                settled = true
            }
            processor.onInputTimestamp(frame * 1_000_000L / rate)
            processor.queueInput(buffer)
            val out = processor.output
            for (i in 0 until count) {
                output[frame + i] = out.getShort() / 32_768f
                out.getShort()
            }
            frame += count
        }
        return output
    }

    private fun rms(x: FloatArray, from: Int, to: Int): Float {
        var sum = 0.0
        for (i in from until to) sum += x[i] * x[i]
        return sqrt(sum / (to - from).coerceAtLeast(1)).toFloat()
    }
}

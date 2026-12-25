package com.mochyy.mochymusic.crossmix

import com.mochyy.mochymusic.constants.TransportEffect
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// rewind and tape stop read back through what just played, which only holds about 8 seconds
private const val RewindMaxMs = 2_500f
private const val TapeStopMaxMs = 3_000f
private const val LoopRollMaxMs = 2_400f
// one turn around the listener takes about this long
private const val SpinTurnMs = 2_000f
// a scratch: how soon it starts, how long it goes on, how long one stroke takes and how far it pulls the record
private const val ScratchDelayMs = 500f
private const val ScratchMaxMs = 2_500f
private const val ScratchStrokeMs = 250f
private const val ScratchDepthMs = 200f

// one side of a pause, play or skip fade at progress p (0..1 across lengthMs), drawn with crossmix's own effects
fun TransportEffect.evaluate(role: CrossmixRole, p: Float, lengthMs: Float, out: FxParams) {
    out.reset()
    val t = p.coerceIn(0f, 1f)
    val leaving = role == CrossmixRole.Outgoing
    when (this) {
        TransportEffect.OFF -> out.gain = if (leaving) 1f - smooth(t) else smooth(t)

        TransportEffect.ECHO -> if (leaving) {
            // the voice lets go early and its repeats carry the rest of the fade, darker as they go
            out.gain = 1f - smooth(ramp(t, 0.05f, 0.7f))
            out.echoBeats = 0.75f
            out.echoSend = 0.85f * smooth(ramp(t, 0f, 0.4f))
            out.echoFeedback = 0.55f + 0.2f * ramp(t, 0.3f, 0.75f)
            out.echoTone = 0.55f - 0.25f * ramp(t, 0.5f, 1f)
            out.highCutHz = sweepDown(ramp(t, 0.45f, 1f), FxParams.OpenHz, 4_500f)
        } else {
            // the first notes come in as echoes that settle into the song
            out.gain = smooth(ramp(t, 0f, 0.75f))
            out.echoBeats = 0.5f
            out.echoSend = 0.6f * smooth(ramp(t, 0f, 0.15f)) * (1f - smooth(ramp(t, 0.15f, 0.85f)))
            out.echoFeedback = 0.45f
            out.echoTone = 0.5f
            out.lowCutHz = sweepDown(ramp(t, 0f, 0.6f), 300f, 0f)
        }

        TransportEffect.REWIND -> if (leaving) {
            // a dj pulling the record back: a gentle dip first, then the spin over the last stretch
            val spinStart = 1f - min(RewindMaxMs / lengthMs, 0.6f)
            val spin = ramp(t, spinStart, 1f)
            if (spin > 0f) { out.deck = FxParams.Deck.SpinBack; out.deckAmount = spin }
            out.highCutHz = sweepDown(spin, FxParams.OpenHz, 2_400f)
            out.reverbSend = 0.35f * spin
            out.gain = (1f - 0.25f * smooth(ramp(t, 0f, spinStart))) * (1f - smooth(ramp(spin, 0.6f, 1f)))
        } else {
            out.gain = smooth(ramp(t, 0f, 0.8f))
            out.highCutHz = sweepUp(ramp(t, 0f, 0.9f), 700f, FxParams.OpenHz)
            out.reverbSend = 0.4f * smooth(ramp(t, 0f, 0.15f)) * (1f - ramp(t, 0.3f, 1f))
        }

        TransportEffect.TAPE_STOP -> if (leaving) {
            // the tape slows to a halt; the level goes with it, since a stopped tape holds one sample
            val stopStart = 1f - min(TapeStopMaxMs / lengthMs, 0.7f)
            val stop = ramp(t, stopStart, 1f)
            if (stop > 0f) { out.deck = FxParams.Deck.TapeStop; out.deckAmount = stop }
            out.highCutHz = sweepDown(stop, FxParams.OpenHz, 1_600f)
            out.gain = (1f - 0.2f * smooth(ramp(t, 0f, stopStart))) * (1f - smooth(ramp(stop, 0.7f, 1f)))
        } else {
            out.gain = smooth(ramp(t, 0f, 0.7f))
            out.highCutHz = sweepUp(ramp(t, 0f, 1f), 900f, FxParams.OpenHz)
            out.crush = 0.3f * (1f - ramp(t, 0f, 0.6f))
        }

        TransportEffect.FAR_AWAY -> if (leaving) {
            out.gain = 1f - smooth(ramp(t, 0.5f, 1f))
            out.recede(smooth(ramp(t, 0f, 0.85f)), side = -1f)
        } else {
            out.gain = smooth(ramp(t, 0f, 0.35f))
            out.recede(1f - smooth(ramp(t, 0.1f, 0.95f)), side = 1f)
        }

        TransportEffect.REVERB -> if (leaving) {
            out.gain = 1f - smooth(ramp(t, 0.1f, 0.75f))
            out.reverbSend = 0.9f * smooth(ramp(t, 0f, 0.6f))
            out.reverbSize = 0.9f
            out.reverbFreeze = 0.6f * ramp(t, 0.7f, 1f)
            out.highCutHz = sweepDown(ramp(t, 0.2f, 1f), FxParams.OpenHz, 2_200f)
        } else {
            out.gain = smooth(ramp(t, 0.15f, 0.9f))
            out.reverbSend = 0.6f * smooth(ramp(t, 0f, 0.15f)) * (1f - smooth(ramp(t, 0.3f, 1f)))
            out.highCutHz = sweepUp(ramp(t, 0.1f, 0.9f), 1_200f, FxParams.OpenHz)
        }

        TransportEffect.FILTER -> if (leaving) {
            out.highCutHz = sweepDown(smooth(t), FxParams.OpenHz, 260f)
            out.resonance = 0.707f + 0.55f * sin(PI.toFloat() * t)
            out.gain = 1f - smooth(ramp(t, 0.55f, 1f))
        } else {
            out.lowCutHz = sweepDown(smooth(t), 1_400f, 0f)
            out.resonance = 0.707f + 0.35f * sin(PI.toFloat() * t)
            out.gain = smooth(ramp(t, 0f, 0.5f))
        }

        TransportEffect.LOOP_ROLL -> if (leaving) {
            // the last moment caught in a loop that halves four times, half a beat down to a sixteenth of one
            val rollStart = 1f - min(LoopRollMaxMs / lengthMs, 0.75f)
            val roll = ramp(t, rollStart, 1f)
            if (roll > 0f) {
                val step = (roll * 4f).toInt().coerceIn(0, 3)
                out.deck = FxParams.Deck.Loop
                out.deckAmount = 0.5f / (1 shl step)
                out.deckMark = rollStart + (1f - rollStart) * step / 4f
            }
            out.lowCutHz = sweepUp(roll, 20f, 900f)
            out.gain = 1f - smooth(ramp(t, 0.8f, 1f))
        } else {
            // lands like a drop: in quickly, the bass a moment behind
            out.gain = smooth(ramp(t, 0f, 0.3f))
            out.lowCutHz = sweepDown(ramp(t, 0f, 0.4f), 400f, 0f)
        }

        TransportEffect.GATE -> {
            // chopped in time with the song: the slices thin out as it leaves and fill in as it arrives
            val chop = if (leaving) smooth(ramp(t, 0f, 0.3f)) else 1f - smooth(ramp(t, 0.5f, 0.95f))
            out.gateDivision = 4f
            out.gateDepth = 0.95f * chop
            out.gateDuty = if (leaving) 0.7f - 0.4f * t else 0.4f + 0.5f * t
            out.gain = if (leaving) 1f - smooth(ramp(t, 0.5f, 1f)) else smooth(ramp(t, 0f, 0.6f))
        }

        TransportEffect.FLANGER -> {
            // the jet-plane whoosh
            out.flangerMix = if (leaving) 0.9f * smooth(ramp(t, 0f, 0.35f)) else 0.9f * (1f - smooth(ramp(t, 0.4f, 1f)))
            out.flangerRateHz = 0.4f
            out.gain = if (leaving) 1f - smooth(ramp(t, 0.45f, 1f)) else smooth(ramp(t, 0f, 0.6f))
        }

        TransportEffect.HIGH_PASS -> if (leaving) {
            // the bass goes first and the rest lifts away after it
            out.lowCutHz = sweepUp(smooth(t), 20f, 3_500f)
            out.resonance = 0.707f + 0.4f * sin(PI.toFloat() * t)
            out.gain = 1f - smooth(ramp(t, 0.6f, 1f))
        } else {
            out.highCutHz = sweepUp(smooth(t), 400f, FxParams.OpenHz)
            out.resonance = 0.707f + 0.4f * sin(PI.toFloat() * t)
            out.gain = smooth(ramp(t, 0f, 0.5f))
        }

        TransportEffect.DUB_ECHO -> {
            // long dark repeats thrown from side to side
            out.echoPingPong = true
            out.echoBeats = 0.5f
            out.echoTone = 0.25f
            if (leaving) {
                out.gain = 1f - smooth(ramp(t, 0.05f, 0.55f))
                out.echoSend = 0.9f * smooth(ramp(t, 0f, 0.3f)) * (1f - smooth(ramp(t, 0.55f, 0.85f)))
                out.echoFeedback = 0.75f
                out.reverbSend = 0.2f * smooth(ramp(t, 0.1f, 0.6f)) * (1f - smooth(ramp(t, 0.6f, 0.9f)))
            } else {
                out.gain = smooth(ramp(t, 0f, 0.7f))
                out.echoSend = 0.6f * smooth(ramp(t, 0f, 0.15f)) * (1f - smooth(ramp(t, 0.2f, 0.8f)))
                out.echoFeedback = 0.5f
            }
        }

        TransportEffect.RISER -> if (leaving) {
            // a rush of noise climbing over the song as its bass drains away
            out.noiseLevel = 0.25f * smooth(ramp(t, 0.05f, 0.8f)) * (1f - smooth(ramp(t, 0.85f, 1f)))
            out.noiseHz = sweepUp(t, 350f, 9_000f)
            out.lowCutHz = sweepUp(ramp(t, 0.1f, 1f), 20f, 1_100f)
            out.gain = 1f - smooth(ramp(t, 0.5f, 1f))
        } else {
            // and the same rush falling away as the next one lands
            out.noiseLevel = 0.12f * smooth(ramp(t, 0f, 0.1f)) * (1f - smooth(ramp(t, 0.1f, 0.7f)))
            out.noiseHz = sweepDown(ramp(t, 0f, 0.7f), 7_000f, 300f)
            out.gain = smooth(ramp(t, 0f, 0.4f))
        }

        TransportEffect.BITCRUSH -> if (leaving) {
            // falls apart into an old game console
            out.crush = 0.75f * smooth(ramp(t, 0f, 0.7f))
            out.highCutHz = sweepDown(ramp(t, 0.2f, 1f), FxParams.OpenHz, 3_000f)
            out.gain = 1f - smooth(ramp(t, 0.4f, 1f))
        } else {
            out.crush = 0.6f * (1f - smooth(ramp(t, 0.1f, 0.85f)))
            out.gain = smooth(ramp(t, 0f, 0.6f))
        }

        TransportEffect.SPIN_8D -> {
            // circles the listener, best on headphones; t runs 0..1, so a turn is a share of the fade
            out.orbit = if (leaving) 0.9f * smooth(ramp(t, 0f, 0.25f)) else 0.9f * (1f - smooth(ramp(t, 0.5f, 1f)))
            out.orbitBeats = 1f / max(1f, lengthMs / SpinTurnMs)
            out.reverbSend = if (leaving) 0.3f * smooth(ramp(t, 0f, 0.5f)) else 0.25f * smooth(ramp(t, 0f, 0.15f)) * (1f - smooth(ramp(t, 0.3f, 1f)))
            out.gain = if (leaving) 1f - smooth(ramp(t, 0.4f, 1f)) else smooth(ramp(t, 0f, 0.6f))
        }

        TransportEffect.SCRATCH, TransportEffect.SCRATCH_WASH -> {
            val wash = this == TransportEffect.SCRATCH_WASH
            // near the press and for a set time, whatever the length: late in a long fade the other song is already on top of it
            val start = min(ScratchDelayMs / lengthMs, 0.15f)
            val end = min((ScratchDelayMs + ScratchMaxMs) / lengthMs, 0.75f)
            val strokes = max(1, ((end - start) * lengthMs / ScratchStrokeMs).roundToInt())
            if (leaving) {
                // held on one spot and worked back and forth, out in front, then cut
                val e = t - start
                if (e > 0f) out.scratch(e + stroke(min(e, end - start), ScratchDepthMs / lengthMs, strokes / (end - start)))
                out.lowCutHz = sweepUp(ramp(t, start, start + 0.05f), 20f, 160f)
                out.gain = 1f - smooth(ramp(t, end - 0.06f, end))
                if (wash) {
                    // the strokes fill a room as they go, and when the record is cut the room rings on over the next song
                    out.reverbSend = 0.6f * smooth(ramp(t, start, start + (end - start) * 0.6f)) * (1f - ramp(t, end - 0.02f, end))
                    out.reverbSize = 0.9f
                    out.reverbFreeze = 0.6f * ramp(t, end - 0.02f, end) * (1f - ramp(t, end, 1f))
                }
            } else {
                // the next song waits underneath as the beat to scratch over, then steps up as the scratch is cut
                out.gain = 0.35f * smooth(ramp(t, 0f, start)) + 0.65f * smooth(ramp(t, end - 0.1f, end + 0.05f))
                // muffled underneath, it opens up out of the wash
                if (wash) out.highCutHz = sweepUp(ramp(t, end - 0.15f, min(end + 0.15f, 1f)), 2_000f, FxParams.OpenHz)
            }
        }

        TransportEffect.SIREN, TransportEffect.AIR_HORN, TransportEffect.LASER, TransportEffect.SUB_DROP -> {
            // the sound over the change of songs: soon after the press, at its own speed whatever the length
            val soundMs = when (this) {
                TransportEffect.SIREN -> 2_400f
                TransportEffect.AIR_HORN -> 1_700f
                TransportEffect.LASER -> 1_200f
                else -> 2_000f
            }
            val start = min(ScratchDelayMs / lengthMs, 0.15f)
            val end = min((ScratchDelayMs + soundMs) / lengthMs, 0.75f)
            if (leaving) {
                val ms = (t - start) * lengthMs
                val open = ramp(ms, 0f, 15f) * (1f - ramp(t, end - 0.02f, end))
                when (this) {
                    TransportEffect.SIREN -> {
                        out.siren(ms, open)
                        out.throwEcho(if (t > start) 0.45f * (1f - ramp(t, end - 0.02f, end)) else 0f)
                    }
                    // the club call: three short blasts and a long one
                    TransportEffect.AIR_HORN -> out.horn(open * if (ms < 600f) 1f - ramp(ms % 200f, 135f, 150f) + ramp(ms % 200f, 185f, 200f) else 1f)
                    TransportEffect.LASER -> {
                        val shot = (ms.coerceAtLeast(0f) % 300f) / 300f
                        out.synth = FxParams.Synth.Laser
                        out.synthLevel = 0.28f * open * ramp(shot, 0f, 0.03f) * (1f - ramp(shot, 0.6f, 0.9f))
                        out.synthHz = sweepDown(ramp(shot, 0f, 0.8f), 3_600f, 220f)
                        out.throwEcho(if (t > start) 0.35f * (1f - ramp(t, end - 0.02f, end)) else 0f)
                    }
                    else -> {
                        // high enough to be felt on a phone's own speaker before it goes under
                        val fall = ramp(t, start, end)
                        out.synth = FxParams.Synth.Sub
                        out.synthLevel = 0.38f * open * (1f - smooth(ramp(fall, 0.6f, 1f)))
                        out.synthHz = sweepDown(fall, 260f, 42f)
                        out.noiseLevel = 0.2f * open * (1f - smooth(ramp(fall, 0f, 0.5f)))
                        out.noiseHz = sweepDown(fall, 3_000f, 200f)
                    }
                }
                // the old song steps back for the sound and is gone by the end of it
                out.gain = 1f - 0.5f * smooth(ramp(t, start, start + 0.05f)) - 0.5f * smooth(ramp(t, start + (end - start) * 0.4f, end))
            } else {
                out.gain = 0.35f * smooth(ramp(t, 0f, start)) + 0.65f * smooth(ramp(t, end - 0.1f, end + 0.05f))
            }
        }
    }
}

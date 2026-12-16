package com.hvplayer.app

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import com.hvplayer.app.Prefs.audioChannelMode
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Stereo / Mono / Left / Right channel mapping for decoded PCM audio.
 *
 * In Stereo mode (default) the processor is inactive and bypassed.
 * Changing Audio output in the player restarts playback at the same
 * position so the new mode applies from configure time. Output keeps the input channel count:
 * Mono writes the channel average to every channel, Left writes the
 * first channel everywhere and Right writes the second channel
 * everywhere. This works for PCM 16-bit and PCM float, which is what
 * Media3 normally hands audio processors after decoding. Other
 * encodings pass through unchanged. Note: HW+ tunneling can bypass
 * audio processing on some devices, so channel mapping may not apply
 * while tunneling is active.
 */
class ChannelAudioProcessor(context: Context) : BaseAudioProcessor() {

    private val appContext = context.applicationContext
    private var supported = false

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        // Only claim formats we can map byte-exactly. Sample rate and
        // channel count pass through unchanged, so the output format is
        // always identical to the input format.
        supported = (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT) &&
            inputAudioFormat.sampleRate > 0 &&
            inputAudioFormat.channelCount in 1..8
        return inputAudioFormat
    }

    override fun isActive(): Boolean =
        // Stereo (the default) bypasses this processor entirely: normal
        // MP4 playback then uses the untouched DefaultAudioSink path.
        // Changing Audio output restarts playback so the new mode is
        // picked up at configure time.
        supported && appContext.audioChannelMode != Prefs.AUDIO_STEREO &&
            outputAudioFormat != AudioProcessor.AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        val mode = appContext.audioChannelMode
        val channels = inputAudioFormat.channelCount
        val remaining = inputBuffer.remaining()
        if (!supported || mode == Prefs.AUDIO_STEREO || channels < 2 || remaining == 0) {
            val out = replaceOutputBuffer(remaining)
            out.put(inputBuffer)
            out.flip()
            return
        }

        val input = inputBuffer.duplicate().order(ByteOrder.nativeOrder())
        val out = replaceOutputBuffer(remaining).order(ByteOrder.nativeOrder())
        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT -> {
                val frameBytes = channels * 2
                val frames = remaining / frameBytes
                for (frame in 0 until frames) {
                    val base = input.position() + frame * frameBytes
                    var sum = 0
                    for (ch in 0 until channels) sum += input.getShort(base + ch * 2).toInt()
                    val chosen = when (mode) {
                        Prefs.AUDIO_MONO -> (sum / channels).toShort()
                        Prefs.AUDIO_LEFT -> input.getShort(base)
                        Prefs.AUDIO_RIGHT -> input.getShort(base + 2)
                        else -> 0
                    }
                    for (ch in 0 until channels) out.putShort(chosen)
                }
                // Preserve any trailing partial frame byte-for-byte.
                val consumed = frames * frameBytes
                if (remaining > consumed) {
                    val tail = input.duplicate()
                    tail.position(input.position() + consumed)
                    out.put(tail)
                }
            }
            C.ENCODING_PCM_FLOAT -> {
                val frameBytes = channels * 4
                val frames = remaining / frameBytes
                for (frame in 0 until frames) {
                    val base = input.position() + frame * frameBytes
                    var sum = 0f
                    for (ch in 0 until channels) sum += input.getFloat(base + ch * 4)
                    val chosen = when (mode) {
                        Prefs.AUDIO_MONO -> sum / channels
                        Prefs.AUDIO_LEFT -> input.getFloat(base)
                        Prefs.AUDIO_RIGHT -> input.getFloat(base + 4)
                        else -> 0f
                    }
                    for (ch in 0 until channels) out.putFloat(chosen)
                }
                val consumed = frames * frameBytes
                if (remaining > consumed) {
                    val tail = input.duplicate()
                    tail.position(input.position() + consumed)
                    out.put(tail)
                }
            }
            else -> out.put(inputBuffer.duplicate())
        }
        inputBuffer.position(inputBuffer.limit())
        out.flip()
    }
}

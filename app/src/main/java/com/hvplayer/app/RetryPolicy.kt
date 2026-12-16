package com.hvplayer.app

/**
 * Playback error auto-retry chain (pure logic, unit-testable).
 *
 * Stage 0: normal config (user decoder + stereo channel processor).
 * Stage 1: custom audio processor disabled, same decoder.
 * Stage 2: processor disabled + software decoder, tunneling off.
 * Stage 3: plain ExoPlayer defaults (no custom renderers/track selector).
 * After stage 3 fails, the error dialog is shown.
 */
object RetryPolicy {
    const val MAX_STAGE = 3

    data class Config(
        val disableAudioProcessor: Boolean,
        val forceSoftwareDecoder: Boolean,
        val plainDefaults: Boolean
    )

    fun configForStage(stage: Int): Config = when (stage.coerceIn(0, MAX_STAGE)) {
        0 -> Config(disableAudioProcessor = false, forceSoftwareDecoder = false, plainDefaults = false)
        1 -> Config(disableAudioProcessor = true, forceSoftwareDecoder = false, plainDefaults = false)
        2 -> Config(disableAudioProcessor = true, forceSoftwareDecoder = true, plainDefaults = false)
        else -> Config(disableAudioProcessor = true, forceSoftwareDecoder = false, plainDefaults = true)
    }

    /** Next stage to try, or null when the chain is exhausted. */
    fun nextStage(stage: Int): Int? =
        if (stage < MAX_STAGE) stage + 1 else null
}

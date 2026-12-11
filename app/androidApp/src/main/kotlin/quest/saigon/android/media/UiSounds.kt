package quest.saigon.android.media

import android.media.AudioManager
import android.media.ToneGenerator

object UiSounds {
    private var generator: ToneGenerator? = null

    private fun generator(): ToneGenerator? {
        if (generator == null) {
            generator = try {
                ToneGenerator(AudioManager.STREAM_MUSIC, 55)
            } catch (_: Throwable) {
                null
            }
        }
        return generator
    }

    fun tap() = blip(ToneGenerator.TONE_PROP_BEEP, 35)

    fun toggle() = blip(ToneGenerator.TONE_PROP_BEEP2, 35)

    fun success() = blip(ToneGenerator.TONE_PROP_ACK, 60)

    private fun blip(tone: Int, durationMs: Int) {
        try {
            generator()?.startTone(tone, durationMs)
        } catch (_: Throwable) {
        }
    }
}

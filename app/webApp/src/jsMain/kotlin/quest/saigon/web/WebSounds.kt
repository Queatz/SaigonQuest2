package quest.saigon.web

import web.window.window

internal fun playUiBlip(frequencies: DoubleArray, gainPeak: Double = 0.05) {
    try {
        val context = js("new (window.AudioContext || window.webkitAudioContext)()")
        if (context.state == "suspended") context.resume()
        val start = context.currentTime as Double
        for (index in frequencies.indices) {
            val noteStart = start + index * 0.09
            val oscillator = context.createOscillator()
            val gain = context.createGain()
            oscillator.type = "triangle"
            oscillator.frequency.setValueAtTime(frequencies[index], noteStart)
            gain.gain.setValueAtTime(0.0001, noteStart)
            gain.gain.exponentialRampToValueAtTime(gainPeak, noteStart + 0.012)
            gain.gain.exponentialRampToValueAtTime(0.0001, noteStart + 0.075)
            oscillator.connect(gain)
            gain.connect(context.destination)
            oscillator.start(noteStart)
            oscillator.stop(noteStart + 0.08)
        }
        window.asDynamic().setTimeout({ context.close() }, 320)
    } catch (_: Throwable) {
    }
}

internal fun soundTap() = playUiBlip(doubleArrayOf(784.0), 0.04)

internal fun soundSuccess() = playUiBlip(doubleArrayOf(659.25, 987.77), 0.055)

internal fun soundSend() = playUiBlip(doubleArrayOf(659.25, 830.61, 987.77), 0.06)

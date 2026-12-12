package app.skufinder

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** Strong vibration plus a loud beep, so a match is noticed in a noisy warehouse. */
class Alerter(context: Context) {
    private val vibrator: Vibrator =
        if (Build.VERSION.SDK_INT >= 31) (context.getSystemService(VibratorManager::class.java)).defaultVibrator
        else @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)

    private val tone: ToneGenerator? = runCatching { ToneGenerator(AudioManager.STREAM_ALARM, 100) }.getOrNull()

    fun fire() {
        val timings = longArrayOf(0, 350, 120, 350, 120, 500)
        val amps = intArrayOf(0, 255, 0, 255, 0, 255)
        runCatching {
            if (vibrator.hasAmplitudeControl()) vibrator.vibrate(VibrationEffect.createWaveform(timings, amps, -1))
            else vibrator.vibrate(VibrationEffect.createWaveform(timings, -1))
        }
        runCatching { tone?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 700) }
    }

    fun release() { tone?.release() }
}

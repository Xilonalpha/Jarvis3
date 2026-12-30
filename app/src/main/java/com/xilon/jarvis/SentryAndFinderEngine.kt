package com.xilon.jarvis

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Hardware-backed Acoustic Phone Finder ("Jarvis, unde ești?") + Accelerometer Sentry Mode.
 */
class SentryAndFinderEngine(
    private val context: Context,
    private val onSentryTriggered: (String) -> Unit,
    private val onFinderFinished: () -> Unit = {},
) : SensorEventListener {

    private val sensorManager = context.getSystemService(SensorManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var sentryArmed: Boolean = false
        private set

    @Volatile
    var finderActive: Boolean = false
        private set

    private var armedAtMs = 0L
    private var lastAlertAtMs = 0L
    private var motionStrikes = 0
    private var lastGravityMag = 9.81f
    private var finderThread: Thread? = null

    fun triggerPhoneFinder(): String {
        stopPhoneFinder()
        finderActive = true
        boostVolumeToMax()

        finderThread = Thread({
            val deviceActions = DeviceActions(context)
            var tone: ToneGenerator? = null
            try {
                tone = ToneGenerator(AudioManager.STREAM_MUSIC, 100)
                for (cycle in 0 until 8) {
                    if (!finderActive) break
                    runCatching { deviceActions.setTorch(true) }
                    runCatching { tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 320) }
                    Thread.sleep(360)
                    if (!finderActive) break
                    runCatching { deviceActions.setTorch(false) }
                    Thread.sleep(240)
                }
            } catch (_: InterruptedException) {
            } finally {
                runCatching { deviceActions.setTorch(false) }
                runCatching { tone?.release() }
                finderActive = false
                mainHandler.post { onFinderFinished() }
            }
        }, "xilon-phone-finder").apply { start() }

        return "Sunt aici! Am pornit lanterna intermitentă și semnalul sonor la volum maxim ca să mă găsești."
    }

    fun stopPhoneFinder() {
        finderActive = false
        finderThread?.interrupt()
        finderThread = null
        runCatching { DeviceActions(context).setTorch(false) }
    }

    fun startSentry(): String {
        if (sentryArmed) return "Modul Santinelă este deja armat și supraveghează telefonul."
        val sensor = sensorManager?.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            ?: return "Nu am detectat senzor de mișcare (accelerometru) pe acest dispozitiv."

        motionStrikes = 0
        armedAtMs = SystemClock.elapsedRealtime() + ARM_GRACE_MS
        lastAlertAtMs = 0L
        lastGravityMag = 9.81f
        sentryArmed = true
        sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
        return "Mod Santinelă armat în 3 secunde. Așază telefonul pe masă — dacă cineva îl mișcă, declanșez alarma vocală și blițul."
    }

    fun stopSentry(): String {
        val wasArmed = sentryArmed
        sentryArmed = false
        runCatching { sensorManager?.unregisterListener(this) }
        stopPhoneFinder()
        return if (wasArmed) "Mod Santinelă dezactivat." else "Modul Santinelă nu era activ."
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (!sentryArmed || event == null) return
        val now = SystemClock.elapsedRealtime()
        if (now < armedAtMs) return

        val x = event.values.getOrElse(0) { 0f }
        val y = event.values.getOrElse(1) { 0f }
        val z = event.values.getOrElse(2) { 0f }
        val mag = sqrt(x * x + y * y + z * z)

        val linearDelta = if (event.sensor.type == Sensor.TYPE_LINEAR_ACCELERATION) {
            mag
        } else {
            val delta = abs(mag - lastGravityMag)
            lastGravityMag = lastGravityMag * 0.85f + mag * 0.15f
            delta
        }

        if (isMovementAlarmThreshold(linearDelta)) {
            motionStrikes++
            if (motionStrikes >= 2 && (now - lastAlertAtMs) > ALERT_COOLDOWN_MS) {
                lastAlertAtMs = now
                motionStrikes = 0
                boostVolumeToMax()
                flashWarningBurst()
                LocalNotificationCache.add("Santinelă", "Alertă Mișcare", "Dispozitivul a fost mișcat de pe masă!")
                mainHandler.post {
                    onSentryTriggered("Atenție! Telefon protejat de XILON. Te rog pune dispozitivul înapoi!")
                }
            }
        } else if (motionStrikes > 0) {
            motionStrikes--
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun boostVolumeToMax() {
        runCatching {
            val am = context.getSystemService(AudioManager::class.java)
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, max, 0)
        }
    }

    private fun flashWarningBurst() {
        Thread({
            val dev = DeviceActions(context)
            runCatching {
                repeat(3) {
                    dev.setTorch(true)
                    Thread.sleep(160)
                    dev.setTorch(false)
                    Thread.sleep(120)
                }
            }
        }, "xilon-sentry-flash").start()
    }

    fun close() {
        stopSentry()
        stopPhoneFinder()
    }

    companion object {
        private const val ARM_GRACE_MS = 3_000L
        private const val ALERT_COOLDOWN_MS = 7_500L
        const val MOVEMENT_THRESHOLD_MS2 = 2.6f

        fun isMovementAlarmThreshold(linearAccelMs2: Float): Boolean =
            linearAccelMs2 >= MOVEMENT_THRESHOLD_MS2
    }
}

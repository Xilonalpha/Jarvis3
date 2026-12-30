package com.xilon.jarvis

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class SensorSnapshot(
    val lightLux: Float? = null,
    val lightLabel: String = "Indisponibil",
    val azimuthDeg: Int? = null,
    val cardinalDirection: String = "--",
    val accelG: Float = 1.0f,
    val motionState: String = "Stabil",
    val pressureHpa: Float? = null,
    val estimatedAltitudeM: Int? = null,
    val batteryTempC: Float? = null,
    val batteryVoltageMv: Int? = null,
    val isCharging: Boolean = false,
    val activeSensorsCount: Int = 0,
    val pitchDeg: Float = 0f,
    val rollDeg: Float = 0f,
) {
    fun formatSpokenReport(): String {
        val parts = mutableListOf<String>()
        lightLux?.let {
            parts += "Lumina ambientală este ${it.roundToInt()} lucși, adică $lightLabel."
        }
        azimuthDeg?.let {
            parts += "Busola indică $it grade spre $cardinalDirection."
        }
        parts += "Telefonul este în stare: $motionState."
        batteryTempC?.let {
            val chargingText = if (isCharging) "și se încarcă" else "pe baterie"
            parts += "Temperatura bateriei este ${String.format("%.1f", it)} grade Celsius $chargingText."
        }
        pressureHpa?.let {
            val alt = estimatedAltitudeM?.let { m -> ", altitudine estimată $m metri" } ?: ""
            parts += "Presiunea atmosferică este ${it.roundToInt()} hectopascali$alt."
        }
        return if (parts.isEmpty()) {
            "Nu am detectat senzori activi pe acest dispozitiv."
        } else {
            parts.joinToString(" ")
        }
    }
}

class SensorFusionEngine(private val context: Context) : SensorEventListener {
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val _snapshot = MutableStateFlow(SensorSnapshot())
    val snapshot: StateFlow<SensorSnapshot> = _snapshot.asStateFlow()

    private var running = false
    private var lastEmitMs = 0L

    private var lastLight: Float? = null
    private var lastAzimuth: Int? = null
    private var lastAccelG: Float = 1.0f
    private var lastPressure: Float? = null
    private var lastPitchDeg: Float = 0f
    private var lastRollDeg: Float = 0f
    private var activeCount = 0

    private val rotationMatrix = FloatArray(9)
    private val orientation = FloatArray(3)
    private val gravity = FloatArray(3)
    private val geomagnetic = FloatArray(3)
    private var hasGravity = false
    private var hasMagnetic = false

    fun start() {
        if (running) return
        val sm = sensorManager ?: return
        running = true
        activeCount = 0

        listOf(
            Sensor.TYPE_LIGHT,
            Sensor.TYPE_ACCELEROMETER,
            Sensor.TYPE_ROTATION_VECTOR,
            Sensor.TYPE_MAGNETIC_FIELD,
            Sensor.TYPE_PRESSURE,
        ).forEach { type ->
            val sensor = sm.getDefaultSensor(type)
            if (sensor != null) {
                sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
                activeCount++
            }
        }
        emitSnapshot(force = true)
    }

    fun stop() {
        if (!running) return
        running = false
        sensorManager?.unregisterListener(this)
    }

    fun refreshNow(): SensorSnapshot {
        emitSnapshot(force = true)
        return _snapshot.value
    }

    override fun onSensorChanged(event: SensorEvent?) {
        val e = event ?: return
        runCatching {
            when (e.sensor.type) {
                Sensor.TYPE_LIGHT -> {
                    lastLight = e.values.firstOrNull()
                }
                Sensor.TYPE_ACCELEROMETER -> {
                    if (e.values.size < 3) return
                    val x = e.values[0]
                    val y = e.values[1]
                    val z = e.values[2]
                    gravity[0] = 0.8f * gravity[0] + 0.2f * x
                    gravity[1] = 0.8f * gravity[1] + 0.2f * y
                    gravity[2] = 0.8f * gravity[2] + 0.2f * z
                    hasGravity = true
                    lastAccelG = sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH
                    if (lastAzimuth == null) {
                        lastRollDeg = (gravity[0] / SensorManager.GRAVITY_EARTH * 45f).coerceIn(-45f, 45f)
                        lastPitchDeg = ((gravity[2] - 5f) / SensorManager.GRAVITY_EARTH * 45f).coerceIn(-45f, 45f)
                    }
                    updateFallbackCompass()
                }
                Sensor.TYPE_ROTATION_VECTOR -> {
                    if (e.values.size < 3) return
                    val rotVec = if (e.values.size > 4) e.values.copyOf(4) else e.values
                    SensorManager.getRotationMatrixFromVector(rotationMatrix, rotVec)
                    SensorManager.getOrientation(rotationMatrix, orientation)
                    val deg = ((Math.toDegrees(orientation[0].toDouble()) + 360.0) % 360.0).roundToInt() % 360
                    lastAzimuth = deg
                    lastPitchDeg = Math.toDegrees(orientation[1].toDouble()).toFloat().coerceIn(-60f, 60f)
                    lastRollDeg = Math.toDegrees(orientation[2].toDouble()).toFloat().coerceIn(-60f, 60f)
                }
                Sensor.TYPE_MAGNETIC_FIELD -> {
                    if (e.values.size < 3) return
                    geomagnetic[0] = 0.8f * geomagnetic[0] + 0.2f * e.values[0]
                    geomagnetic[1] = 0.8f * geomagnetic[1] + 0.2f * e.values[1]
                    geomagnetic[2] = 0.8f * geomagnetic[2] + 0.2f * e.values[2]
                    hasMagnetic = true
                    updateFallbackCompass()
                }
                Sensor.TYPE_PRESSURE -> {
                    lastPressure = e.values.firstOrNull()
                }
            }
            emitSnapshot(force = false)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun updateFallbackCompass() {
        if (lastAzimuth != null || !hasGravity || !hasMagnetic) return
        if (SensorManager.getRotationMatrix(rotationMatrix, null, gravity, geomagnetic)) {
            SensorManager.getOrientation(rotationMatrix, orientation)
            val deg = ((Math.toDegrees(orientation[0].toDouble()) + 360.0) % 360.0).roundToInt() % 360
            lastAzimuth = deg
        }
    }

    private fun emitSnapshot(force: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastEmitMs < 240L) return
        lastEmitMs = now

        val batteryIntent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        val batteryTempC = if (tempTenths != null && tempTenths != Int.MIN_VALUE) tempTenths / 10f else null
        val voltage = batteryIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)?.takeIf { it > 0 }
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

        val lux = lastLight
        val lightLabel = when {
            lux == null -> "Indisponibil"
            lux < 12f -> "Întuneric"
            lux < 80f -> "Lumină difuză"
            lux < 450f -> "Interior optim"
            lux < 3000f -> "Luminos"
            else -> "Soare / Puternic"
        }

        val deltaG = kotlin.math.abs(lastAccelG - 1.0f)
        val motionState = when {
            deltaG < 0.08f -> "Stabil"
            deltaG < 0.35f -> "În mână"
            else -> "Mișcare activă"
        }

        val az = lastAzimuth
        val cardinal = az?.let { degreesToCardinal(it) } ?: "--"
        val altM = lastPressure?.let { p ->
            SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, p).roundToInt()
        }

        _snapshot.value = SensorSnapshot(
            lightLux = lux,
            lightLabel = lightLabel,
            azimuthDeg = az,
            cardinalDirection = cardinal,
            accelG = lastAccelG,
            motionState = motionState,
            pressureHpa = lastPressure,
            estimatedAltitudeM = altM,
            batteryTempC = batteryTempC,
            batteryVoltageMv = voltage,
            isCharging = isCharging,
            activeSensorsCount = activeCount,
            pitchDeg = lastPitchDeg,
            rollDeg = lastRollDeg,
        )
    }

    companion object {
        fun degreesToCardinal(deg: Int): String {
            val dirs = arrayOf("N", "NE", "E", "SE", "S", "SV", "V", "NV")
            val index = (((deg % 360) + 360) % 360 + 22) / 45 % 8
            return dirs[index]
        }
    }
}

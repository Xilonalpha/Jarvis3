package com.xilon.jarvis

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArraySet

data class BluetoothAudioState(
    val connected: Boolean = false,
    val deviceName: String? = null,
    val hasHandsFreeMic: Boolean = false,
)

enum class AutoDrivingTransition {
    NO_CHANGE,
    AUTO_ENABLE,
    AUTO_DISABLE,
}

/**
 * Pure-Kotlin classification & transition logic for Bluetooth audio devices (TWS earbuds, headsets,
 * car multimedia). Zero Android framework dependencies so every rule is unit-tested in JVM.
 */
object BluetoothAudioLogic {
    const val TYPE_BT_SCO = 7          // AudioDeviceInfo.TYPE_BLUETOOTH_SCO
    const val TYPE_BT_A2DP = 8         // AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
    const val TYPE_HEARING_AID = 23    // AudioDeviceInfo.TYPE_HEARING_AID
    const val TYPE_BLE_HEADSET = 26    // AudioDeviceInfo.TYPE_BLE_HEADSET
    const val TYPE_BLE_SPEAKER = 27    // AudioDeviceInfo.TYPE_BLE_SPEAKER
    const val TYPE_BLE_BROADCAST = 30  // AudioDeviceInfo.TYPE_BLE_BROADCAST

    private val ALL_BT_OUTPUT_TYPES = setOf(
        TYPE_BT_SCO,
        TYPE_BT_A2DP,
        TYPE_HEARING_AID,
        TYPE_BLE_HEADSET,
        TYPE_BLE_SPEAKER,
        TYPE_BLE_BROADCAST,
    )

    private val HANDS_FREE_MIC_TYPES = setOf(
        TYPE_BT_SCO,
        TYPE_HEARING_AID,
        TYPE_BLE_HEADSET,
    )

    fun isBluetoothOutputType(type: Int): Boolean = type in ALL_BT_OUTPUT_TYPES

    fun isHandsFreeMicType(type: Int): Boolean = type in HANDS_FREE_MIC_TYPES

    fun formatDeviceLabel(productName: String?, hasHandsFreeMic: Boolean): String {
        val clean = productName?.trim().orEmpty()
        return when {
            clean.isNotBlank() -> clean.take(40)
            hasHandsFreeMic -> "Cască / Auto Bluetooth"
            else -> "Audio Bluetooth"
        }
    }

    fun evaluateAutoDrivingTransition(
        autoEnabled: Boolean,
        wasBtConnected: Boolean,
        isBtConnected: Boolean,
        wasAutoArmedByBt: Boolean,
    ): AutoDrivingTransition {
        if (!autoEnabled) return AutoDrivingTransition.NO_CHANGE
        if (!wasBtConnected && isBtConnected) return AutoDrivingTransition.AUTO_ENABLE
        if (wasBtConnected && !isBtConnected && wasAutoArmedByBt) return AutoDrivingTransition.AUTO_DISABLE
        return AutoDrivingTransition.NO_CHANGE
    }
}

/**
 * Zero-permission Bluetooth audio & hands-free router using Android `AudioManager.AudioDeviceCallback`.
 *
 * - Detects TWS earbuds, Bluetooth headsets, and car head-units automatically without needing
 *   dangerous `BLUETOOTH_CONNECT` runtime prompts.
 * - Routes microphone communication (`setCommunicationDevice` on API 31+ / SCO on API 26-30) ONLY
 *   during active voice dictation / hands-free reply turns, and immediately releases afterwards so
 *   Spotify / YouTube Music stays in crisp stereo A2DP!
 */
class BluetoothAudioRouter private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<(BluetoothAudioState) -> Unit>()

    @Volatile
    private var callbackRegistered = false

    @Volatile
    private var routeAcquired = false

    @Volatile
    var latestState: BluetoothAudioState = BluetoothAudioState()
        private set

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refreshAndNotify()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            val prev = latestState
            val next = refreshAndNotify()
            if (prev.connected && !next.connected && routeAcquired) {
                releaseVoiceCaptureRoute()
            }
        }
    }

    fun addListener(listener: (BluetoothAudioState) -> Unit) {
        listeners += listener
        ensureRegistered()
        val snap = refreshState()
        listener(snap)
    }

    fun removeListener(listener: (BluetoothAudioState) -> Unit) {
        listeners -= listener
        if (listeners.isEmpty()) {
            unregisterCallback()
        }
    }

    fun currentState(): BluetoothAudioState = refreshState()

    @Synchronized
    private fun ensureRegistered() {
        if (callbackRegistered) return
        val am = audioManager ?: return
        runCatching {
            am.registerAudioDeviceCallback(deviceCallback, mainHandler)
            callbackRegistered = true
        }
    }

    @Synchronized
    private fun unregisterCallback() {
        if (!callbackRegistered) return
        runCatching { audioManager?.unregisterAudioDeviceCallback(deviceCallback) }
        callbackRegistered = false
    }

    private fun refreshAndNotify(): BluetoothAudioState {
        val next = refreshState()
        listeners.forEach { cb -> runCatching { cb(next) } }
        return next
    }

    private fun refreshState(): BluetoothAudioState {
        val am = audioManager ?: return BluetoothAudioState()
        val outputs = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList() }
            .getOrDefault(emptyList())
        val inputs = runCatching { am.getDevices(AudioManager.GET_DEVICES_INPUTS).toList() }
            .getOrDefault(emptyList())

        val btOutputs = outputs.filter { BluetoothAudioLogic.isBluetoothOutputType(it.type) }
        val btInputs = inputs.filter { BluetoothAudioLogic.isHandsFreeMicType(it.type) }
        val connected = btOutputs.isNotEmpty() || btInputs.isNotEmpty()
        val hasMic = btInputs.isNotEmpty() || btOutputs.any { BluetoothAudioLogic.isHandsFreeMicType(it.type) }
        val rawName = (btOutputs.firstOrNull { !it.productName.isNullOrBlank() } ?: btInputs.firstOrNull { !it.productName.isNullOrBlank() })
            ?.productName
            ?.toString()
        val state = BluetoothAudioState(
            connected = connected,
            deviceName = if (connected) BluetoothAudioLogic.formatDeviceLabel(rawName, hasMic) else null,
            hasHandsFreeMic = hasMic,
        )
        latestState = state
        return state
    }

    fun preferredBluetoothInputDevice(): AudioDeviceInfo? {
        val am = audioManager ?: return null
        val inputs = runCatching { am.getDevices(AudioManager.GET_DEVICES_INPUTS).toList() }
            .getOrDefault(emptyList())
        return inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
            ?: inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
    }

    /**
     * Temporarily routes microphone / voice communication to a connected Bluetooth headset or car
     * kit for an active voice turn. Must be paired with [releaseVoiceCaptureRoute].
     */
    @Synchronized
    fun acquireVoiceCaptureRoute(): Boolean {
        val am = audioManager ?: return false
        val state = refreshState()
        if (!state.connected || !state.hasHandsFreeMic) return false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val comm = runCatching {
                am.availableCommunicationDevices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_HEARING_AID
                }
            }.getOrNull()
            if (comm != null) {
                val ok = runCatching { am.setCommunicationDevice(comm) }.getOrDefault(false)
                routeAcquired = ok
                return ok
            }
        }

        @Suppress("DEPRECATION")
        return runCatching {
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            am.startBluetoothSco()
            am.isBluetoothScoOn = true
            routeAcquired = true
            true
        }.getOrDefault(false)
    }

    @Synchronized
    fun releaseVoiceCaptureRoute() {
        if (!routeAcquired) return
        routeAcquired = false
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { am.clearCommunicationDevice() }
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                am.isBluetoothScoOn = false
                am.stopBluetoothSco()
                am.mode = AudioManager.MODE_NORMAL
            }
        }
    }

    companion object {
        const val PREF_AUTO_BT_HANDS_FREE = "auto_bt_hands_free"
        const val PREF_PROACTIVE_DRIVING = "proactive_driving_mode"
        const val PREF_BT_AUTO_ARMED_DRIVING = "bt_auto_armed_driving"

        @Volatile
        private var instance: BluetoothAudioRouter? = null

        fun get(context: Context): BluetoothAudioRouter =
            instance ?: synchronized(this) {
                instance ?: BluetoothAudioRouter(context.applicationContext).also { instance = it }
            }
    }
}

package com.xilon.jarvis

import android.content.Context
import android.content.Intent
import android.provider.Settings
import java.util.Locale

object PlatformControl {
    fun execute(context: Context, command: String): String? = when (command.trim().lowercase(Locale.ROOT)) {
        "platforme" -> {
            val cfg = LocalBridge(context).loadConfig()
            val pcState = if (cfg.hasPcAgent) "configurat (${cfg.pcAgentUrl})" else "neconfigurat"
            val iotState = if (cfg.hasHomeAssistant) "Home Assistant configurat (${cfg.homeAssistantUrl})" else "neconfigurat"
            val screenState = if (LocalScreen.isConnected()) "activ" else "inactiv"
            "Android: control local disponibil (accesibilitate: $screenState).\nPC: $pcState.\nTV: configurare Cast prin Android.\nIoT: $iotState."
        }
        "conectează televizorul", "conecteaza televizorul" -> open(context, Intent(Settings.ACTION_CAST_SETTINGS), "Setările Cast")
        "conectează dispozitiv bluetooth", "conecteaza dispozitiv bluetooth" -> open(context, Intent(Settings.ACTION_BLUETOOTH_SETTINGS), "Setările Bluetooth")
        else -> null
    }

    private fun open(context: Context, intent: Intent, label: String): String = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        "$label: solicitare lansată. Conectarea nu este confirmată."
    } catch (e: Exception) {
        "$label indisponibile: ${e.javaClass.simpleName}"
    }
}

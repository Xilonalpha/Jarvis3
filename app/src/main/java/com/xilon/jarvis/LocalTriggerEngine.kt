package com.xilon.jarvis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Ported & adapted from `vendor/android-jarvis` (`TriggerEngine` + `RoutineManager`).
 * Evaluates 100% local triggers (battery threshold, daily HH:MM time, charging state) with
 * cooldown protection and an auditable run log.
 */
enum class TriggerType(val labelRo: String) {
    BATTERY_LOW("Baterie sub %"),
    TIME_DAILY("Oră zilnică (HH:MM)"),
    CHARGING("La încărcare"),
}

data class LocalTriggerRule(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String,
    val type: TriggerType,
    val conditionValue: String,
    val command: String,
    val cooldownSec: Int = 600,
    val enabled: Boolean = true,
)

data class TriggerFireEvent(
    val timestamp: String,
    val triggerName: String,
    val command: String,
    val fired: Boolean,
    val detail: String,
)

class LocalTriggerEngine(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("jarvis_triggers", Context.MODE_PRIVATE)
    private val lastFiredAt = HashMap<String, Long>()
    private val fireLog = ArrayDeque<TriggerFireEvent>(20)
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    fun allRules(): List<LocalTriggerRule> {
        val raw = prefs.getString(KEY_RULES, null) ?: return defaultRules().also { saveRules(it) }
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val type = TriggerType.entries.firstOrNull { it.name == o.optString("type") }
                        ?: TriggerType.BATTERY_LOW
                    add(
                        LocalTriggerRule(
                            id = o.optString("id", UUID.randomUUID().toString().take(8)),
                            name = o.optString("name", "Trigger"),
                            type = type,
                            conditionValue = o.optString("cond", "20"),
                            command = o.optString("cmd", "briefing"),
                            cooldownSec = o.optInt("cooldown", 600).coerceAtLeast(30),
                            enabled = o.optBoolean("enabled", true),
                        )
                    )
                }
            }
        }.getOrElse { defaultRules() }
    }

    fun addRule(name: String, type: TriggerType, conditionValue: String, command: String): List<LocalTriggerRule> {
        val cleanName = name.trim().ifBlank { type.labelRo }
        val cleanCmd = command.trim().ifBlank { "briefing" }
        val cleanCond = conditionValue.trim().ifBlank {
            when (type) {
                TriggerType.BATTERY_LOW -> "20"
                TriggerType.TIME_DAILY -> "08:00"
                TriggerType.CHARGING -> "true"
            }
        }
        val next = allRules() + LocalTriggerRule(
            name = cleanName,
            type = type,
            conditionValue = cleanCond,
            command = cleanCmd,
        )
        saveRules(next)
        return next
    }

    fun toggleRule(id: String): List<LocalTriggerRule> {
        val next = allRules().map { if (it.id == id) it.copy(enabled = !it.enabled) else it }
        saveRules(next)
        return next
    }

    fun deleteRule(id: String): List<LocalTriggerRule> {
        val next = allRules().filterNot { it.id == id }
        saveRules(next)
        return next
    }

    fun recentLog(): List<TriggerFireEvent> = synchronized(fireLog) { fireLog.toList() }

    /**
     * Evaluates enabled triggers against live local telemetry (battery %, charging state, local clock)
     * and returns commands ready to execute right now (respecting per-rule cooldowns).
     */
    fun evaluateNow(
        batteryPercent: Int?,
        isCharging: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): List<Pair<LocalTriggerRule, String>> {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val currentHHmm = String.format(Locale.US, "%02d:%02d", cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
        val triggered = mutableListOf<Pair<LocalTriggerRule, String>>()

        for (rule in allRules()) {
            if (!rule.enabled) continue
            val matched = when (rule.type) {
                TriggerType.BATTERY_LOW -> {
                    val threshold = rule.conditionValue.filter { it.isDigit() }.toIntOrNull() ?: 20
                    batteryPercent != null && batteryPercent <= threshold && !isCharging
                }
                TriggerType.TIME_DAILY -> {
                    rule.conditionValue.trim() == currentHHmm
                }
                TriggerType.CHARGING -> isCharging
            }
            if (!matched) continue

            val last = lastFiredAt[rule.id] ?: 0L
            val cooldownMs = rule.cooldownSec * 1000L
            if (nowMs - last < cooldownMs) continue

            // Safety gate: automated triggers may only execute LOW-risk commands (spec from vendor RoutineManager)
            val risk = LocalRiskGuard.classify(rule.command)
            if (risk != ActionRisk.LOW) {
                recordLog(rule.name, rule.command, fired = false, detail = "Blocat automat (risc ${risk.labelRo})")
                lastFiredAt[rule.id] = nowMs
                continue
            }

            lastFiredAt[rule.id] = nowMs
            recordLog(rule.name, rule.command, fired = true, detail = "Declanșat (${rule.type.labelRo})")
            triggered += rule to rule.command
        }
        return triggered
    }

    fun recordManualFire(rule: LocalTriggerRule) {
        recordLog(rule.name, rule.command, fired = true, detail = "Executat manual")
    }

    private fun recordLog(name: String, command: String, fired: Boolean, detail: String) {
        synchronized(fireLog) {
            fireLog.addFirst(TriggerFireEvent(timeFmt.format(Date()), name, command, fired, detail))
            while (fireLog.size > 20) fireLog.removeLast()
        }
    }

    private fun saveRules(rules: List<LocalTriggerRule>) {
        val arr = JSONArray()
        rules.forEach { r ->
            arr.put(
                JSONObject()
                    .put("id", r.id)
                    .put("name", r.name)
                    .put("type", r.type.name)
                    .put("cond", r.conditionValue)
                    .put("cmd", r.command)
                    .put("cooldown", r.cooldownSec)
                    .put("enabled", r.enabled)
            )
        }
        prefs.edit().putString(KEY_RULES, arr.toString()).apply()
    }

    private fun defaultRules(): List<LocalTriggerRule> = listOf(
        LocalTriggerRule(
            id = "trig-bat-low",
            name = "Alertă Baterie Scăzută",
            type = TriggerType.BATTERY_LOW,
            conditionValue = "18",
            command = "baterie",
            cooldownSec = 1800,
            enabled = false,
        ),
        LocalTriggerRule(
            id = "trig-morning",
            name = "Briefing Dimineață",
            type = TriggerType.TIME_DAILY,
            conditionValue = "08:00",
            command = "briefing",
            cooldownSec = 3600,
            enabled = false,
        ),
    )

    companion object {
        private const val KEY_RULES = "rules_v1"
    }
}

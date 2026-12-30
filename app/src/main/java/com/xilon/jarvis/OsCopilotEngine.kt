package com.xilon.jarvis

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

data class CopilotStepLog(
    val step: Int,
    val action: String,
    val detail: String,
)

data class CopilotActionPlan(
    val action: String, // OPEN_APP, CLICK_INDEX, CLICK_TEXT, TYPE_TEXT, SCROLL_DOWN, SCROLL_UP, BACK, HOME, WAIT, DONE
    val index: Int = -1,
    val text: String = "",
    val reason: String = "",
)

/**
 * OS-Level Visual Copilot (Autonomous Multi-Step Cross-App Agent).
 *
 * Reads the live Android Accessibility UI tree (`LocalScreen.captureStructuredUiTree()`),
 * plans atomic actions step-by-step (using the loaded local GGUF LLM when available, or a
 * fast deterministic Romanian cross-app planner when no GGUF is loaded), and enforces a
 * mandatory **Risk Guard Safety Gate** before any financial, payment, purchase, transfer, or
 * destructive tap/input.
 */
class OsCopilotEngine(private val context: Context) {

    private val stopFlag = AtomicBoolean(false)

    fun stop() {
        stopFlag.set(true)
    }

    suspend fun runGoal(
        goal: String,
        nativeModel: NativeModel?,
        modelLoaded: Boolean,
        onStep: (CopilotStepLog) -> Unit,
        onConfirmSensitive: suspend (title: String, detail: String) -> Boolean,
    ): String {
        stopFlag.set(false)
        val cleanGoal = goal.trim()
        if (cleanGoal.isEmpty()) return "Specifică un obiectiv pentru OS Copilot."
        if (!LocalScreen.isConnected()) {
            return "OS Copilot necesită serviciul de accesibilitate XILON Holo activat din Sistem → Accesibilitate."
        }

        val history = ArrayList<String>()
        val heuristicState = HeuristicProgress()
        var lastActionFailed = false
        var ocrLoggedOnce = false

        for (step in 1..MAX_STEPS) {
            if (stopFlag.get()) {
                return "OS Copilot oprit de utilizator la pasul $step."
            }

            val tree = LocalScreen.captureHybridUiTree(forceOcr = lastActionFailed)
            if (tree?.usedOcr == true && !ocrLoggedOnce) {
                val ocrCount = tree.elements.count { it.isOcr }
                onStep(CopilotStepLog(step, "OCR_SCAN", "Screen OCR activat (Android 11+): +$ocrCount elemente vizuale pe ecran"))
                ocrLoggedOnce = true
            }

            val plan = if (modelLoaded && nativeModel != null && tree != null) {
                planWithLocalLlm(cleanGoal, tree, history, nativeModel)
                    ?: planDeterministic(cleanGoal, tree, heuristicState)
            } else {
                planDeterministic(cleanGoal, tree, heuristicState)
            }

            // Hard Safety Gate: block payments, orders, transfers, or destructive clicks without explicit user consent
            val targetLabel = if (plan.index > 0) {
                tree?.elements?.firstOrNull { it.index == plan.index }?.label.orEmpty()
            } else {
                plan.text
            }
            if (isSensitiveAction(plan.action, targetLabel, plan.text)) {
                onStep(CopilotStepLog(step, "SAFETY_GATE", "Solicit confirmare pentru: ${targetLabel.ifBlank { plan.text }}"))
                val approved = onConfirmSensitive(
                    "Confirmare OS Copilot (Pas $step)",
                    "Agentul vrea să execute ${plan.action} pe «${targetLabel.ifBlank { plan.text }}».\nMotiv: ${plan.reason.ifBlank { cleanGoal }}",
                )
                if (!approved) {
                    return "OS Copilot a blocat acțiunea sensibilă «${targetLabel.ifBlank { plan.text }}» la cererea ta."
                }
            }

            val outcome = executeAction(plan, tree)
            lastActionFailed = outcome.startsWith("Nu am ") || outcome.startsWith("Elementul ") || outcome.startsWith("Coordonate ")
            val logLine = "${plan.action}${if (plan.index > 0) " [#${plan.index}]" else ""}${if (plan.text.isNotBlank()) " «${plan.text.take(40)}»" else ""} → $outcome"
            history += "Pas $step: $logLine"
            onStep(CopilotStepLog(step, plan.action, outcome))

            if (plan.action == "DONE") {
                return outcome
            }

            // Allow target app UI to settle before reading the next tree
            delay(if (plan.action == "OPEN_APP") 1450L else 900L)
        }

        return "OS Copilot a executat $MAX_STEPS pași pentru «$cleanGoal». Ultimul pas: ${history.lastOrNull().orEmpty()}"
    }

    private fun executeAction(plan: CopilotActionPlan, tree: UiTreeSnapshot?): String {
        return when (plan.action.uppercase(Locale.ROOT)) {
            "OPEN_APP" -> DeviceActions(context).openApp(plan.text)
            "CLICK_INDEX" -> LocalScreen.clickByNodeIndex(plan.index)
            "CLICK_TEXT", "CLICK_OCR" -> LocalScreen.clickByTextOrOcr(plan.text)
            "TAP_COORDS" -> {
                val metrics = context.resources.displayMetrics
                val coords = ScreenOcrLogic.parseCoordinates(plan.text, metrics.widthPixels, metrics.heightPixels)
                if (coords != null && LocalScreen.tapCoordinates(coords.first, coords.second)) {
                    "Am atins coordonatele (${coords.first.toInt()}, ${coords.second.toInt()})."
                } else {
                    "Coordonate invalide pentru TAP_COORDS: «${plan.text}»."
                }
            }
            "TYPE_TEXT" -> {
                if (plan.index > 0) {
                    LocalScreen.typeIntoNodeIndex(plan.index, plan.text)
                } else {
                    LocalScreen.typeText(plan.text)
                }
            }
            "SCROLL_DOWN" -> {
                val ok = LocalScreen.scrollScreen(forward = true) || LocalScreen.performSwipe(scrollDown = true)
                if (ok) "Am derulat în jos." else "Nu am putut derula mai jos."
            }
            "SCROLL_UP" -> {
                val ok = LocalScreen.scrollScreen(forward = false) || LocalScreen.performSwipe(scrollDown = false)
                if (ok) "Am derulat în sus." else "Nu am putut derula mai sus."
            }
            "BACK" -> if (LocalScreen.performBack()) "Am apăsat Înapoi." else "Acțiune Înapoi indisponibilă."
            "HOME" -> if (LocalScreen.performHome()) "Am revenit la ecranul principal." else "Acțiune Acasă indisponibilă."
            "WAIT" -> "Aștept încărcarea interfeței..."
            "DONE" -> plan.reason.ifBlank {
                val summary = tree?.readableText?.take(360).orEmpty()
                if (summary.isNotBlank()) "Obiectiv finalizat. Pe ecran: $summary" else "Obiectiv OS Copilot finalizat."
            }
            else -> "Acțiune necunoscută: ${plan.action}"
        }
    }

    private fun planWithLocalLlm(
        goal: String,
        tree: UiTreeSnapshot,
        history: List<String>,
        nativeModel: NativeModel,
    ): CopilotActionPlan? {
        val histBlock = if (history.isEmpty()) "Niciun pas încă." else history.takeLast(4).joinToString("\n")
        val systemMsg = """
            Ești OS Visual Copilot în XILON pe Android. Controlezi ecranul pas cu pas (Accessibility + Screen OCR).
            Alege O SINGURĂ acțiune JSON validă pe o linie:
            {"action":"OPEN_APP|CLICK_INDEX|CLICK_TEXT|CLICK_OCR|TYPE_TEXT|SCROLL_DOWN|SCROLL_UP|BACK|HOME|WAIT|DONE","index":0,"text":"","reason":""}
            Reguli:
            - Folosește OPEN_APP dacă obiectivul cere o aplicație care nu este încă deschisă.
            - Folosește CLICK_INDEX cu numărul [#N] exact din listă (funcționează atât pentru elemente UI cât și OCR_Text!).
            - Folosește TYPE_TEXT cu indexul câmpului INPUT și textul de introdus.
            - Când obiectivul este atins (sau ai extras informația cerută), folosește DONE și scrie rezumatul în reason.
        """.trimIndent()
        val userPrompt = """
            Obiectiv: $goal
            Pași anteriori:
            $histBlock

            Ecran curent:
            ${tree.toCompactPromptString(34)}
        """.trimIndent()

        val raw = runCatching {
            nativeModel.resetCancellation()
            nativeModel.generate(
                prompt = userPrompt,
                threads = 4,
                context = 1536,
                maxTokens = 110,
                history = listOf("system" to systemMsg),
            )
        }.getOrNull().orEmpty()
        return parseJsonAction(raw)
    }

    private fun parseJsonAction(raw: String): CopilotActionPlan? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching {
            val obj = JSONObject(raw.substring(start, end + 1))
            val action = obj.optString("action").trim().uppercase(Locale.ROOT)
            if (action !in VALID_ACTIONS) return@runCatching null
            CopilotActionPlan(
                action = action,
                index = obj.optInt("index", -1),
                text = obj.optString("text", "").trim(),
                reason = obj.optString("reason", "").trim(),
            )
        }.getOrNull()
    }

    private class HeuristicProgress(
        var openedApp: Boolean = false,
        var clickedSearch: Boolean = false,
        var typedQuery: Boolean = false,
        var submitted: Boolean = false,
    )

    /**
     * Fast 100% deterministic Romanian/English cross-app planner so OS Copilot works immediately
     * even before the user loads a local GGUF model!
     */
    private fun planDeterministic(
        goal: String,
        tree: UiTreeSnapshot?,
        progress: HeuristicProgress,
    ): CopilotActionPlan {
        val norm = LocalVectorEngine.normalize(goal)

        // 1. Summarize / read current screen goal
        if (norm.contains("rezuma") || norm.contains("citeste ecran") || norm.contains("ce e pe ecran")) {
            val content = tree?.readableText?.takeIf { it.isNotBlank() } ?: LocalScreen.extractReadableArticle().orEmpty()
            return CopilotActionPlan(
                action = "DONE",
                reason = if (content.isNotBlank()) {
                    val modeTag = if (tree?.usedOcr == true) " • Screen OCR" else ""
                    "Rezumat ecran (${tree?.packageName ?: "activ"}$modeTag): ${content.take(480)}"
                } else {
                    "Nu am detectat text vizibil pe ecranul curent."
                },
            )
        }

        // 2. Parse optional app name + search/click target:
        // e.g. "deschide youtube si cauta muzica relaxanta", "deschide setari si apasa wi-fi"
        val appTarget = extractAppTarget(goal)
        val searchQuery = extractSearchQuery(goal)
        val clickTarget = extractClickTarget(goal)

        if (appTarget != null && !progress.openedApp) {
            val currentPkg = tree?.packageName.orEmpty().lowercase(Locale.ROOT)
            val alreadyInApp = currentPkg.contains(LocalVectorEngine.normalize(appTarget).take(5))
            progress.openedApp = true
            if (!alreadyInApp) {
                return CopilotActionPlan(
                    action = "OPEN_APP",
                    text = appTarget,
                    reason = "Deschid aplicația $appTarget",
                )
            }
        }

        if (searchQuery != null) {
            val elements = tree?.elements.orEmpty()
            val editable = elements.firstOrNull { it.editable }
            if (!progress.typedQuery) {
                if (editable != null) {
                    progress.typedQuery = true
                    return CopilotActionPlan(
                        action = "TYPE_TEXT",
                        index = editable.index,
                        text = searchQuery,
                        reason = "Introduc căutarea «$searchQuery»",
                    )
                }
                if (!progress.clickedSearch) {
                    val searchBtn = elements.firstOrNull { el ->
                        val l = LocalVectorEngine.normalize(el.label)
                        l.contains("cauta") || l.contains("search") || l.contains("find")
                    }
                    if (searchBtn != null) {
                        progress.clickedSearch = true
                        return CopilotActionPlan(
                            action = "CLICK_INDEX",
                            index = searchBtn.index,
                            reason = "Deschid bara de căutare",
                        )
                    }
                }
            } else if (!progress.submitted) {
                progress.submitted = true
                // Try clicking a visible suggestion or search submit button
                val match = elements.firstOrNull { el ->
                    el.clickable && !el.editable &&
                        LocalVectorEngine.normalize(el.label).contains(LocalVectorEngine.normalize(searchQuery).take(8))
                } ?: elements.firstOrNull { el ->
                    el.clickable && (LocalVectorEngine.normalize(el.label).contains("cauta") ||
                        LocalVectorEngine.normalize(el.label).contains("search") ||
                        LocalVectorEngine.normalize(el.label).contains("go"))
                }
                if (match != null) {
                    return CopilotActionPlan(
                        action = "CLICK_INDEX",
                        index = match.index,
                        reason = "Selectez rezultatul «${match.label.take(40)}»",
                    )
                }
            }
            return CopilotActionPlan(
                action = "DONE",
                reason = "Am deschis ${appTarget ?: "aplicația"} și am căutat «$searchQuery».",
            )
        }

        if (clickTarget != null) {
            val match = tree?.elements?.firstOrNull { el ->
                LocalVectorEngine.normalize(el.label).contains(LocalVectorEngine.normalize(clickTarget))
            }
            if (match != null) {
                return CopilotActionPlan(
                    action = "CLICK_INDEX",
                    index = match.index,
                    reason = "Apăs pe «${match.label}»",
                )
            }
            return CopilotActionPlan(
                action = "CLICK_TEXT",
                text = clickTarget,
                reason = "Caut și apăs (UI / OCR) «$clickTarget»",
            )
        }

        return CopilotActionPlan(
            action = "DONE",
            reason = "Am executat obiectivul «$goal» pe ecranul activ (${tree?.packageName ?: "Android"}).",
        )
    }

    private fun extractAppTarget(goal: String): String? {
        val m = Regex("(?:deschide|pornește|porneste|intră în|intra in|open)\\s+([\\p{L}\\p{N}][\\p{L}\\p{N}\\s.+-]{1,28}?)(?:\\s+(?:și|si|apoi|and|,)|$)", RegexOption.IGNORE_CASE)
            .find(goal) ?: return null
        return m.groupValues[1].trim().takeIf { it.isNotBlank() }
    }

    private fun extractSearchQuery(goal: String): String? {
        val m = Regex("(?:caută|cauta|search|găsește|gaseste)\\s+(?:pe\\s+\\S+\\s+)?(.+)$", RegexOption.IGNORE_CASE)
            .find(goal) ?: return null
        return m.groupValues[1].trim().trim('"', '„', '”', '.').takeIf { it.length >= 2 }
    }

    private fun extractClickTarget(goal: String): String? {
        val m = Regex("(?:apasă|apasa|click|activează|activeaza|selectează|selecteaza|deschide secțiunea)\\s+(?:pe\\s+)?(.+)$", RegexOption.IGNORE_CASE)
            .find(goal) ?: return null
        return m.groupValues[1].trim().trim('"', '„', '”', '.').takeIf { it.length >= 2 }
    }

    companion object {
        const val MAX_STEPS = 8

        private val VALID_ACTIONS = setOf(
            "OPEN_APP", "CLICK_INDEX", "CLICK_TEXT", "CLICK_OCR", "TAP_COORDS", "TYPE_TEXT",
            "SCROLL_DOWN", "SCROLL_UP", "BACK", "HOME", "WAIT", "DONE",
        )

        private val SENSITIVE_KEYWORDS = listOf(
            "plateste", "plata", "cumpara", "comanda acum", "plaseaza comanda",
            "transfera", "trimite bani", "confirma plata", "sterge cont", "reseteaza",
            "dezinstaleaza", "formateaza", "pay now", "buy now", "place order",
            "checkout", "send money", "wire transfer", "delete account", "factory reset",
        )

        fun isSensitiveAction(action: String, targetLabel: String, inputText: String): Boolean {
            if (action !in setOf("CLICK_INDEX", "CLICK_TEXT", "CLICK_OCR", "TAP_COORDS", "TYPE_TEXT")) return false
            val combined = LocalVectorEngine.normalize("$targetLabel $inputText")
            return SENSITIVE_KEYWORDS.any { combined.contains(it) }
        }
    }
}

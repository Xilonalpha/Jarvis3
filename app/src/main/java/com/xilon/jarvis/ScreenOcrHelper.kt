package com.xilon.jarvis

import java.util.Locale
import kotlin.math.max

data class ScreenBox(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f

    fun contains(x: Float, y: Float): Boolean = x >= left && x <= right && y >= top && y <= bottom
}

data class OcrDetectedItem(
    val label: String,
    val bounds: ScreenBox,
)

/**
 * Pure-Kotlin helpers for Screen OCR fallback in OS Visual Copilot (Android 11+ Accessibility
 * Screenshot + ML Kit OCR) — kept framework-free so all selection/dedup logic is unit-tested.
 */
object ScreenOcrLogic {
    private val STATUS_CLOCK_REGEX = Regex("^\\d{1,2}:\\d{2}$")
    private val STATUS_PERCENT_REGEX = Regex("^\\d{1,3}%$")

    fun needsOcrEnrichment(
        elementCount: Int,
        readableTextLength: Int,
        previousStepFailed: Boolean = false,
    ): Boolean = previousStepFailed || elementCount < 4 || readableTextLength < 24

    fun parseCoordinates(
        raw: String,
        maxWidth: Int,
        maxHeight: Int,
    ): Pair<Float, Float>? {
        val matches = Regex("\\d+(?:\\.\\d+)?").findAll(raw).mapNotNull { it.value.toFloatOrNull() }.toList()
        if (matches.size < 2) return null
        val x = matches[0]
        val y = matches[1]
        if (x < 0f || y < 0f) return null
        if (maxWidth > 0 && x > maxWidth.toFloat()) return null
        if (maxHeight > 0 && y > maxHeight.toFloat()) return null
        return x to y
    }

    fun filterAndDeduplicateOcrItems(
        candidates: List<OcrDetectedItem>,
        existingLabelsAndBounds: List<Pair<String, ScreenBox>>,
        maxItems: Int = 28,
    ): List<OcrDetectedItem> {
        val result = ArrayList<OcrDetectedItem>(minOf(candidates.size, maxItems))
        val normalizedExisting = existingLabelsAndBounds.map { (lbl, box) ->
            LocalVectorEngine.normalize(lbl) to box
        }

        for (item in candidates) {
            if (result.size >= maxItems) break
            val clean = item.label.trim().replace(Regex("\\s+"), " ")
            if (clean.length < 2) continue
            if (item.bounds.width <= 8 || item.bounds.height <= 8) continue
            if (STATUS_CLOCK_REGEX.matches(clean) || STATUS_PERCENT_REGEX.matches(clean)) continue

            val norm = LocalVectorEngine.normalize(clean)
            if (norm.isBlank()) continue

            val overlapsAccessibility = normalizedExisting.any { (exNorm, exBox) ->
                val sameZone = exBox.contains(item.bounds.centerX, item.bounds.centerY)
                val similarText = exNorm.isNotBlank() && (exNorm == norm || exNorm.contains(norm) || norm.contains(exNorm))
                sameZone && similarText
            }
            if (overlapsAccessibility) continue

            val duplicateOcr = result.any { prev ->
                val prevNorm = LocalVectorEngine.normalize(prev.label)
                prevNorm == norm &&
                    kotlin.math.abs(prev.bounds.centerX - item.bounds.centerX) < 36f &&
                    kotlin.math.abs(prev.bounds.centerY - item.bounds.centerY) < 36f
            }
            if (duplicateOcr) continue

            result += OcrDetectedItem(label = clean.take(110), bounds = item.bounds)
        }
        return result
    }

    fun findBestOcrMatch(
        query: String,
        ocrItems: List<OcrDetectedItem>,
    ): OcrDetectedItem? {
        val qNorm = LocalVectorEngine.normalize(query)
        if (qNorm.isBlank() || ocrItems.isEmpty()) return null
        val qTokens = qNorm.split(' ').filter { it.length >= 2 }

        var bestItem: OcrDetectedItem? = null
        var bestScore = 0
        for (item in ocrItems) {
            val lNorm = LocalVectorEngine.normalize(item.label)
            if (lNorm.isBlank()) continue
            val score = when {
                lNorm == qNorm -> 100
                lNorm.startsWith(qNorm) -> 85
                lNorm.contains(qNorm) -> 75
                qNorm.contains(lNorm) && lNorm.length >= 3 -> 65
                qTokens.isNotEmpty() -> {
                    val hits = qTokens.count { lNorm.contains(it) }
                    if (hits > 0) (hits * 50) / max(1, qTokens.size) else 0
                }
                else -> 0
            }
            if (score > bestScore) {
                bestScore = score
                bestItem = item
            }
        }
        return if (bestScore >= 40) bestItem else null
    }
}

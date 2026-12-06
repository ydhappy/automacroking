package com.automacroking.core.condition

import com.automacroking.core.coordinate.NormalizedPoint
import com.automacroking.core.coordinate.PixelPoint
import com.automacroking.core.coordinate.ScreenBounds

data class ScreenTextNode(
    val text: String,
    val contentDesc: String = "",
    val centerX: Float,
    val centerY: Float,
    val visibleToUser: Boolean = true,
)

object ScreenTextMatcher {

    fun findMatch(
        query: String,
        nodes: List<ScreenTextNode>,
        bounds: ScreenBounds,
        stepId: Int = 1,
    ): PixelPoint? {
        val needle = query.trim()
        if (needle.isEmpty() || bounds.widthPx <= 0 || bounds.heightPx <= 0) return null
        val matched = nodes.firstOrNull { node ->
            node.visibleToUser && (
                node.text.contains(needle, ignoreCase = true) ||
                    node.contentDesc.contains(needle, ignoreCase = true)
                )
        } ?: return null

        val norm = NormalizedPoint(
            id = stepId,
            order = 0,
            xRatio = (matched.centerX / bounds.widthPx).coerceIn(0f, 1f),
            yRatio = (matched.centerY / bounds.heightPx).coerceIn(0f, 1f),
        )
        return PixelPoint(
            id = stepId,
            xPx = norm.xRatio * bounds.widthPx,
            yPx = norm.yRatio * bounds.heightPx,
        )
    }
}

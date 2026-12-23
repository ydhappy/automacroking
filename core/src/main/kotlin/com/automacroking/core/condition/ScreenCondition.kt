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
    /** 노드 사각형 넓이(px²). 같은 문자가 컨테이너와 버튼에 함께 있을 때 가장 작은 노드를 고르는 데 쓴다. */
    val areaPx: Long = Long.MAX_VALUE,
)

object ScreenTextMatcher {

    fun parseQueries(query: String): List<String> =
        query.split(',', '|', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    fun findMatch(
        query: String,
        nodes: List<ScreenTextNode>,
        bounds: ScreenBounds,
        stepId: Int = 1,
    ): PixelPoint? {
        val needles = parseQueries(query)
        if (needles.isEmpty() || bounds.widthPx <= 0 || bounds.heightPx <= 0) return null
        var matched: ScreenTextNode? = null
        for (needle in needles) {
            // 같은 글자를 품은 노드가 여러 개면(예: 목록 전체 컨테이너와 그 안의 버튼)
            // 가장 작은 노드를 눌러야 버튼 중심을 정확히 맞춘다. 넓이가 같으면 먼저 나온 노드.
            var best: ScreenTextNode? = null
            for (node in nodes) {
                if (!node.visibleToUser) continue
                if (!node.text.contains(needle, ignoreCase = true) &&
                    !node.contentDesc.contains(needle, ignoreCase = true)
                ) continue
                if (best == null || node.areaPx < best.areaPx) best = node
            }
            matched = best
            if (matched != null) break
        }
        if (matched == null) return null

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

package com.automacroking.core.coordinate

import kotlin.math.roundToInt

/**
 * 화면 크기에 독립적인 정규화 좌표 (0.0f ~ 1.0f).
 */
data class NormalizedPoint(
    val id: Int,
    val order: Int,
    val xRatio: Float,
    val yRatio: Float,
) {
    init {
        require(id > 0) { "지점 번호는 1 이상이어야 합니다." }
        require(order >= 0) { "순서는 0 이상이어야 합니다." }
    }

    fun clamped(): NormalizedPoint = copy(
        xRatio = xRatio.coerceIn(0f, 1f),
        yRatio = yRatio.coerceIn(0f, 1f),
    )
}

data class ScreenBounds(
    val widthPx: Int,
    val heightPx: Int,
    val rotation: Int = 0,
) {
    fun isValid(): Boolean = widthPx > 0 && heightPx > 0
}

data class PixelPoint(
    val id: Int,
    val xPx: Float,
    val yPx: Float,
)

sealed class BoundsRecalcResult {
    data class Ready(val pixels: List<PixelPoint>) : BoundsRecalcResult()
    data class SafeStop(val reason: String) : BoundsRecalcResult()
}

object CoordinateTransform {

    fun toPixel(point: NormalizedPoint, bounds: ScreenBounds): PixelPoint {
        require(bounds.isValid()) { "유효하지 않은 화면 크기입니다: ${bounds.widthPx}x${bounds.heightPx}" }
        val clamped = point.clamped()
        return PixelPoint(
            id = clamped.id,
            xPx = (clamped.xRatio * bounds.widthPx).coerceIn(0f, (bounds.widthPx - 1).toFloat()),
            yPx = (clamped.yRatio * bounds.heightPx).coerceIn(0f, (bounds.heightPx - 1).toFloat()),
        )
    }

    fun fromPixel(id: Int, order: Int, xPx: Float, yPx: Float, bounds: ScreenBounds): NormalizedPoint {
        require(bounds.isValid()) { "유효하지 않은 화면 크기입니다: ${bounds.widthPx}x${bounds.heightPx}" }
        val xr = (xPx / bounds.widthPx.toFloat()).coerceIn(0f, 1f)
        val yr = (yPx / bounds.heightPx.toFloat()).coerceIn(0f, 1f)
        return NormalizedPoint(id = id, order = order, xRatio = xr, yRatio = yr)
    }

    fun recalculate(points: List<NormalizedPoint>, newBounds: ScreenBounds): BoundsRecalcResult {
        if (!newBounds.isValid()) {
            return BoundsRecalcResult.SafeStop("화면 경계가 유효하지 않아(${newBounds.widthPx}x${newBounds.heightPx}) 실행을 안전 중지했습니다.")
        }
        val pixels = points.sortedBy { it.order }.map { toPixel(it, newBounds) }
        return BoundsRecalcResult.Ready(pixels)
    }
}

object PointStore {

    fun serialize(points: List<NormalizedPoint>): String {
        return points.sortedBy { it.order }
            .mapIndexed { idx, p ->
                val clamped = p.clamped()
                val xr = (clamped.xRatio * 10000f).roundToInt() / 10000.0
                val yr = (clamped.yRatio * 10000f).roundToInt() / 10000.0
                """{"id":${clamped.id},"order":$idx,"xRatio":$xr,"yRatio":$yr}"""
            }
            .joinToString(prefix = "[", postfix = "]", separator = ",")
    }

    fun deserialize(raw: String): List<NormalizedPoint> {
        if (raw.isBlank()) return emptyList()
        val entryRegex = Regex("""\{\s*"id"\s*:\s*(\d+)\s*,\s*"order"\s*:\s*(\d+)\s*,\s*"xRatio"\s*:\s*([0-9.]+)\s*,\s*"yRatio"\s*:\s*([0-9.]+)\s*\}""")
        return entryRegex.findAll(raw).map { match ->
            NormalizedPoint(
                id = match.groupValues[1].toInt(),
                order = match.groupValues[2].toInt(),
                xRatio = match.groupValues[3].toFloat().coerceIn(0f, 1f),
                yRatio = match.groupValues[4].toFloat().coerceIn(0f, 1f),
            )
        }.sortedBy { it.order }.toList()
    }
}

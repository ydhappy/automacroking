package com.automacroking.core.coordinate

import java.util.Locale

/**
 * 화면 크기에 독립적인 정규화 좌표 (0.0f ~ 1.0f).
 * 범위 밖 값은 [clamped]로 보정하지만, NaN/무한대는 좌표로 쓸 수 없으므로 생성 시 거부한다.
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
        require(xRatio.isFinite() && yRatio.isFinite()) {
            "좌표 비율은 유한한 값이어야 합니다: ($xRatio, $yRatio)"
        }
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
        require(xPx.isFinite() && yPx.isFinite()) { "픽셀 좌표는 유한한 값이어야 합니다: ($xPx, $yPx)" }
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
                // Float/Double.toString은 0.001 미만에서 지수 표기(9.0E-4)를 쓰므로
                // 고정 소수 형식으로 적어 파서가 좌표를 놓치지 않게 한다.
                val xr = String.format(Locale.US, "%.4f", clamped.xRatio)
                val yr = String.format(Locale.US, "%.4f", clamped.yRatio)
                """{"id":${clamped.id},"order":$idx,"xRatio":$xr,"yRatio":$yr}"""
            }
            .joinToString(prefix = "[", postfix = "]", separator = ",")
    }

    fun deserialize(raw: String): List<NormalizedPoint> {
        if (raw.isBlank()) return emptyList()
        val number = "[-+]?[0-9]*\\.?[0-9]+(?:[eE][-+]?[0-9]+)?"
        val entryRegex = Regex(
            """\{\s*"id"\s*:\s*(\d+)\s*,\s*"order"\s*:\s*(\d+)\s*,\s*"xRatio"\s*:\s*($number)\s*,\s*"yRatio"\s*:\s*($number)\s*\}""",
        )
        return entryRegex.findAll(raw).mapNotNull { match ->
            val id = match.groupValues[1].toIntOrNull() ?: return@mapNotNull null
            val order = match.groupValues[2].toIntOrNull() ?: return@mapNotNull null
            val x = match.groupValues[3].toFloatOrNull() ?: return@mapNotNull null
            val y = match.groupValues[4].toFloatOrNull() ?: return@mapNotNull null
            if (id <= 0 || order < 0 || !x.isFinite() || !y.isFinite()) return@mapNotNull null
            // 손상된 값은 예외로 앱을 죽이지 않고 버릴 수 있게 여기서만 검증한다.
            NormalizedPoint(
                id = id,
                order = order,
                xRatio = x.coerceIn(0f, 1f),
                yRatio = y.coerceIn(0f, 1f),
            )
        }.sortedBy { it.order }.toList()
    }
}

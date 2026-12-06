package com.automacroking.core.coordinate

import org.json.JSONArray
import org.json.JSONObject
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
        val arr = JSONArray()
        points.sortedBy { it.order }.forEachIndexed { idx, p ->
            val clamped = p.clamped()
            val obj = JSONObject()
            obj.put("id", clamped.id)
            obj.put("order", idx)
            obj.put("xRatio", (clamped.xRatio * 10000f).roundToInt() / 10000.0)
            obj.put("yRatio", (clamped.yRatio * 10000f).roundToInt() / 10000.0)
            arr.put(obj)
        }
        return arr.toString()
    }

    fun deserialize(raw: String): List<NormalizedPoint> {
        if (raw.isBlank()) return emptyList()
        val arr = JSONArray(raw)
        val result = ArrayList<NormalizedPoint>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            result.add(
                NormalizedPoint(
                    id = obj.getInt("id"),
                    order = obj.getInt("order"),
                    xRatio = obj.getDouble("xRatio").toFloat().coerceIn(0f, 1f),
                    yRatio = obj.getDouble("yRatio").toFloat().coerceIn(0f, 1f),
                ),
            )
        }
        return result.sortedBy { it.order }
    }
}

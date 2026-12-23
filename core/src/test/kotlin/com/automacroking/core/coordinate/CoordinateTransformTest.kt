package com.automacroking.core.coordinate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CoordinateTransformTest {

    @Test
    fun t03_tenPointsSaveDragDeleteAndRestorePreserveOrderAndCoords() {
        val bounds = ScreenBounds(widthPx = 1080, heightPx = 2400, rotation = 0)
        val initial = (1..10).map { i ->
            CoordinateTransform.fromPixel(
                id = i,
                order = i - 1,
                xPx = i * 90f,
                yPx = i * 200f,
                bounds = bounds,
            )
        }
        // 드래그: 3번 지점 이동, 삭제: 5번 지점 제거 후 순서 재정렬
        val modified = initial
            .map { if (it.id == 3) CoordinateTransform.fromPixel(3, it.order, 540f, 1200f, bounds) else it }
            .filterNot { it.id == 5 }
            .mapIndexed { idx, p -> p.copy(order = idx) }

        val raw = PointStore.serialize(modified)
        val restored = PointStore.deserialize(raw)

        assertEquals(9, restored.size)
        assertEquals(listOf(1, 2, 3, 4, 6, 7, 8, 9, 10), restored.map { it.id })
        assertEquals((0..8).toList(), restored.map { it.order })
        val p3 = restored.first { it.id == 3 }
        assertEquals(0.5f, p3.xRatio, 0.001f)
        assertEquals(0.5f, p3.yRatio, 0.001f)
    }

    @Test
    fun t11_rotationRecalculatesOrSafeStopsOnInvalidBounds() {
        val points = listOf(
            NormalizedPoint(id = 1, order = 0, xRatio = 0.5f, yRatio = 0.25f),
        )
        val landscape = ScreenBounds(widthPx = 2400, heightPx = 1080, rotation = 1)
        val ok = CoordinateTransform.recalculate(points, landscape)
        assertTrue(ok is BoundsRecalcResult.Ready)
        val pixel = (ok as BoundsRecalcResult.Ready).pixels.first()
        assertEquals(1200f, pixel.xPx, 0.5f)
        assertEquals(270f, pixel.yPx, 0.5f)

        val invalid = CoordinateTransform.recalculate(points, ScreenBounds(0, 0))
        assertTrue(invalid is BoundsRecalcResult.SafeStop)
    }

    @Test
    fun pointStore_keepsCoordinatesBelowOnePixelWithoutScientificNotation() {
        val bounds = ScreenBounds(widthPx = 1080, heightPx = 2400, rotation = 0)
        // 1px / 1080 ≈ 0.000926. 예전에는 "9.259259E-4"로 적혀 파서가 스텝을 통째로 놓쳤다.
        val point = CoordinateTransform.fromPixel(id = 1, order = 0, xPx = 1f, yPx = 1f, bounds = bounds)
        val raw = PointStore.serialize(listOf(point))

        assertFalse("지수 표기가 쓰이면 안 된다: $raw", raw.contains("E-") || raw.contains("E+"))

        val restored = PointStore.deserialize(raw)
        assertEquals(1, restored.size)
        assertEquals(point.xRatio, restored[0].xRatio, 0.0001f)
        assertEquals(point.yRatio, restored[0].yRatio, 0.0001f)
    }

    @Test
    fun pointStore_skipsMalformedEntriesInsteadOfThrowing() {
        val raw = """[
            {"id":1,"order":0,"xRatio":1.2.3,"yRatio":0.5},
            {"id":0,"order":1,"xRatio":0.5,"yRatio":0.5},
            {"id":99999999999999999999,"order":2,"xRatio":0.5,"yRatio":0.5},
            {"id":2,"order":3,"xRatio":0.5,"yRatio":0.25}
        ]"""
        val restored = PointStore.deserialize(raw)
        assertEquals(1, restored.size)
        assertEquals(2, restored[0].id)
        assertEquals(0.5f, restored[0].xRatio, 0.001f)
    }

    @Test
    fun normalizedPoint_rejectsNonFiniteCoordinates() {
        assertThrows(IllegalArgumentException::class.java) {
            NormalizedPoint(id = 1, order = 0, xRatio = Float.NaN, yRatio = 0.5f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            NormalizedPoint(id = 1, order = 0, xRatio = 0.5f, yRatio = Float.POSITIVE_INFINITY)
        }
        assertThrows(IllegalArgumentException::class.java) {
            CoordinateTransform.fromPixel(1, 0, Float.NaN, 100f, ScreenBounds(1080, 2400))
        }
    }
}

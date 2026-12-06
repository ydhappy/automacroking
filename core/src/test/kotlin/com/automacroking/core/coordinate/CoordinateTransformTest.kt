package com.automacroking.core.coordinate

import org.junit.Assert.assertEquals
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
}

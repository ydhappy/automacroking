package com.automacroking.core.macro

import com.automacroking.core.coordinate.NormalizedPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class MacroScriptTest {

    @Test
    fun serializeAndDeserializeTapSwipeWaitMacro() {
        val script = MacroScript(
            id = "macro-1",
            name = "테스트 매크로",
            repeatCount = 5,
            steps = listOf(
                MacroStep(
                    id = 1,
                    order = 0,
                    kind = StepKind.TAP,
                    start = NormalizedPoint(1, 0, 0.25f, 0.5f),
                    durationMs = 60L,
                    delayAfterMs = 300L,
                ),
                MacroStep(
                    id = 2,
                    order = 1,
                    kind = StepKind.SWIPE,
                    start = NormalizedPoint(2, 1, 0.2f, 0.8f),
                    end = NormalizedPoint(2, 1, 0.2f, 0.3f),
                    durationMs = 280L,
                    delayAfterMs = 500L,
                ),
                MacroStep(
                    id = 3,
                    order = 2,
                    kind = StepKind.WAIT,
                    durationMs = 1000L,
                    delayAfterMs = 0L,
                ),
            ),
        )

        val encoded = MacroScriptCodec.serialize(script)
        val decoded = MacroScriptCodec.deserialize(encoded)

        assertNotNull(decoded)
        assertEquals("macro-1", decoded!!.id)
        assertEquals("테스트 매크로", decoded.name)
        assertEquals(5, decoded.repeatCount)
        assertEquals(3, decoded.steps.size)
        assertEquals(StepKind.SWIPE, decoded.steps[1].kind)
        assertEquals(0.3f, decoded.steps[1].end!!.yRatio, 0.001f)
        assertEquals(StepKind.WAIT, decoded.steps[2].kind)
    }
}

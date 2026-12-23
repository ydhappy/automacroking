package com.automacroking.core.macro

import com.automacroking.core.coordinate.NormalizedPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test
    fun tinyCoordinatesRoundTripWithoutBeingDropped() {
        // 왼쪽/위 가장자리 1px 지점. 예전에는 지수 표기(9.259259E-4)로 저장돼 파서가 스텝을 버렸다.
        val script = MacroScript(
            id = "edge",
            name = "가장자리",
            steps = listOf(
                MacroStep(
                    id = 1,
                    order = 0,
                    kind = StepKind.TAP,
                    start = NormalizedPoint(1, 0, 1f / 1080f, 1f / 2400f),
                ),
            ),
        )
        val encoded = MacroScriptCodec.serialize(script)
        assertFalse("지수 표기가 쓰이면 안 된다: $encoded", encoded.contains("E-") || encoded.contains("E+"))

        val decoded = MacroScriptCodec.deserialize(encoded)
        assertNotNull(decoded)
        assertEquals(1, decoded!!.steps.size)
        assertEquals(1f / 1080f, decoded.steps[0].start!!.xRatio, 0.0001f)
    }

    @Test
    fun specialCharactersRoundTripWithoutCorruption() {
        val payload = "그는 \"안녕\"이라고 했다\n다음 줄\t탭\\역슬래시 그리고 \\n 원문"
        val script = MacroScript(
            id = "id\"with\\chars",
            name = "이름 \"따옴표\"",
            repeatCount = 2,
            steps = listOf(
                MacroStep(
                    id = 1,
                    order = 0,
                    kind = StepKind.SET_TEXT,
                    targetText = payload,
                    textMode = "FIND_REPLACE",
                    findText = "찾을 \"문자\"\\",
                ),
                MacroStep(
                    id = 2,
                    order = 1,
                    kind = StepKind.FIND_TAP,
                    targetText = "확인, \"다음\"",
                ),
            ),
        )
        val decoded = MacroScriptCodec.deserialize(MacroScriptCodec.serialize(script))
        assertNotNull(decoded)
        assertEquals("id\"with\\chars", decoded!!.id)
        assertEquals("이름 \"따옴표\"", decoded.name)
        assertEquals(2, decoded.steps.size)
        assertEquals(payload, decoded.steps[0].targetText)
        assertEquals("찾을 \"문자\"\\", decoded.steps[0].findText)
        assertEquals("FIND_REPLACE", decoded.steps[0].textMode)
        assertEquals("확인, \"다음\"", decoded.steps[1].targetText)
    }

    @Test
    fun malformedNumbersAndKindsAreSkippedWithoutThrowing() {
        val raw = """{"id":"m1","name":"손상","repeat":1,"steps":[
            {"id":1,"order":0,"kind":"TAP","pid":1,"sx":1.2.3,"sy":0.5,"ex":0,"ey":0,"dur":60,"delay":100,"txt":"","tmode":"REPLACE_ALL","ftxt":""},
            {"id":0,"order":1,"kind":"TAP","pid":1,"sx":0.5,"sy":0.5,"ex":0,"ey":0,"dur":60,"delay":100,"txt":"","tmode":"REPLACE_ALL","ftxt":""},
            {"id":2,"order":2,"kind":"NO_SUCH_KIND","pid":2,"sx":0.5,"sy":0.5,"ex":0,"ey":0,"dur":60,"delay":100,"txt":"","tmode":"REPLACE_ALL","ftxt":""},
            {"id":3,"order":3,"kind":"TAP","pid":3,"sx":0.25,"sy":0.75,"ex":0,"ey":0,"dur":99999999999999999999,"delay":100,"txt":"","tmode":"REPLACE_ALL","ftxt":""},
            {"id":4,"order":4,"kind":"TAP","pid":4,"sx":0.25,"sy":0.75,"ex":0,"ey":0,"dur":60,"delay":100,"txt":"","tmode":"REPLACE_ALL","ftxt":""}
        ]}"""
        val decoded = MacroScriptCodec.deserialize(raw)
        assertNotNull(decoded)
        assertEquals(1, decoded!!.steps.size)
        assertEquals(4, decoded.steps[0].id)
        assertEquals(0.25f, decoded.steps[0].start!!.xRatio, 0.001f)
    }

    @Test
    fun garbageInputReturnsNullInsteadOfCrashing() {
        assertNull(MacroScriptCodec.deserialize(""))
        assertNull(MacroScriptCodec.deserialize("not json at all"))
        assertNull(MacroScriptCodec.deserialize("""{"id":"","name":"빈 id","steps":[]}"""))
        assertNull(MacroScriptCodec.deserialize("""{"name":"id 없음","steps":[]}"""))
    }

    @Test
    fun scientificNotationFromOldBuildsIsStillReadable() {
        // 이전 버전이 남긴 문자열(예: 9.259259E-4)도 읽을 수 있어야 한다.
        val legacy = """{"id":"old","name":"이전","repeat":1,"steps":[
            {"id":1,"order":0,"kind":"TAP","pid":1,"sx":9.259259E-4,"sy":0.5,"ex":0,"ey":0,"dur":60,"delay":100,"txt":"","tmode":"REPLACE_ALL","ftxt":""}
        ]}"""
        val decoded = MacroScriptCodec.deserialize(legacy)
        assertNotNull(decoded)
        assertEquals(1, decoded!!.steps.size)
        assertTrue(decoded.steps[0].start!!.xRatio < 0.01f)
    }
}

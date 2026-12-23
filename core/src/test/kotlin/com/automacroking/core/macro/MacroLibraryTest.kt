package com.automacroking.core.macro

import com.automacroking.core.coordinate.NormalizedPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class MacroLibraryTest {

    @Test
    fun roundTripsLibraryAndSetTextStep() {
        val s1 = MacroScript(
            id = "m1",
            name = "테스트 매크로",
            repeatCount = 2,
            steps = listOf(
                MacroStep(id = 1, order = 0, kind = StepKind.FIND_TAP, targetText = "확인, 다음"),
                MacroStep(
                    id = 2,
                    order = 1,
                    kind = StepKind.SET_TEXT,
                    targetText = "수정 문장",
                    textMode = "FIND_REPLACE",
                    findText = "기존 문장",
                ),
            ),
        )
        val lib = MacroLibrary(schemaVersion = 1, activeId = "m1", scripts = listOf(s1))
        val encoded = MacroLibraryCodec.serialize(lib)
        val decoded = MacroLibraryCodec.deserialize(encoded)
        assertNotNull(decoded)
        assertEquals("m1", decoded!!.activeId)
        assertEquals(2, decoded.scripts.first().steps.size)
        assertEquals("확인, 다음", decoded.scripts.first().steps[0].targetText)
        assertEquals(StepKind.SET_TEXT, decoded.scripts.first().steps[1].kind)
        assertEquals("FIND_REPLACE", decoded.scripts.first().steps[1].textMode)
        assertEquals("기존 문장", decoded.scripts.first().steps[1].findText)
    }

    @Test
    fun rejectsOversizedOrInvalidImport() {
        val huge = "x".repeat(MacroLibraryCodec.MAX_IMPORT_BYTES + 10)
        assertNull(MacroLibraryCodec.deserialize(huge))
        assertNull(MacroLibraryCodec.deserialize("""{"schema":999,"activeId":"a","scripts":[]}"""))
    }

    @Test
    fun localLoadAllowsMacrosLargerThanImportLimits() {
        // 500스텝 제한은 외부 가져오기용이다. 기기에 저장된 큰 매크로가 복구 때 통째로 사라지면 안 된다.
        val steps = (1..(MacroLibraryCodec.MAX_STEPS_PER_SCRIPT + 1)).map { i ->
            MacroStep(
                id = i,
                order = i - 1,
                kind = StepKind.TAP,
                start = NormalizedPoint(i, i - 1, 0.5f, 0.5f),
                delayAfterMs = 0L,
            )
        }
        val lib = MacroLibrary(
            schemaVersion = 1,
            activeId = "big",
            scripts = listOf(MacroScript(id = "big", name = "큰 매크로", steps = steps)),
        )
        val encoded = MacroLibraryCodec.serialize(lib)

        assertNull("가져오기 제한으로는 거부되어야 한다", MacroLibraryCodec.deserialize(encoded, enforceImportLimits = true))
        val local = MacroLibraryCodec.deserialize(encoded, enforceImportLimits = false)
        assertNotNull(local)
        assertEquals(MacroLibraryCodec.MAX_STEPS_PER_SCRIPT + 1, local!!.scripts.first().steps.size)
    }

    @Test
    fun localLoadAllowsPayloadsLargerThanImportByteLimit() {
        val bigText = "가".repeat(MacroLibraryCodec.MAX_IMPORT_BYTES + 100)
        val lib = MacroLibrary(
            schemaVersion = 1,
            activeId = "t",
            scripts = listOf(
                MacroScript(
                    id = "t",
                    name = "긴 글",
                    steps = listOf(MacroStep(id = 1, order = 0, kind = StepKind.SET_TEXT, targetText = bigText)),
                ),
            ),
        )
        val encoded = MacroLibraryCodec.serialize(lib)

        assertNull(MacroLibraryCodec.deserialize(encoded, enforceImportLimits = true))
        val local = MacroLibraryCodec.deserialize(encoded, enforceImportLimits = false)
        assertNotNull(local)
        assertEquals(bigText, local!!.scripts.first().steps.first().targetText)
    }

    @Test
    fun escapedIdsNamesAndBracesRoundTripAcrossMultipleScripts() {
        val lib = MacroLibrary(
            schemaVersion = 1,
            activeId = "id\"1\\a",
            scripts = listOf(
                MacroScript(
                    id = "id\"1\\a",
                    name = "이름 } ] \"따옴표\"",
                    steps = listOf(
                        MacroStep(id = 1, order = 0, kind = StepKind.FIND_TAP, targetText = "a}b]c\"d"),
                    ),
                ),
                MacroScript(
                    id = "m2",
                    name = "둘째",
                    steps = emptyList(),
                ),
            ),
        )
        val decoded = MacroLibraryCodec.deserialize(MacroLibraryCodec.serialize(lib))
        assertNotNull(decoded)
        assertEquals(2, decoded!!.scripts.size)
        assertEquals("id\"1\\a", decoded.activeId)
        assertEquals("이름 } ] \"따옴표\"", decoded.scripts[0].name)
        assertEquals("a}b]c\"d", decoded.scripts[0].steps[0].targetText)
    }

    @Test
    fun malformedLibraryReturnsNullWithoutThrowing() {
        assertNull(MacroLibraryCodec.deserialize("garbage"))
        assertNull(MacroLibraryCodec.deserialize("""{"schema":1,"activeId":"a"}"""))
        assertNull(MacroLibraryCodec.deserialize("""{"schema":1,"activeId":"a","scripts":[not-a-script]}"""))
        assertNull(MacroLibraryCodec.deserialize("""{"schema":1,"activeId":"a","scripts":[{"name":"no id"}]}"""))
    }
}

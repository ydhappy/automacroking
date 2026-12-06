package com.automacroking.core.macro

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
}

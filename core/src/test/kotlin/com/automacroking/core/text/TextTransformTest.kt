package com.automacroking.core.text

import org.junit.Assert.assertEquals
import org.junit.Test

class TextTransformTest {

    @Test
    fun replacesAllAndSubstitutesVariables() {
        val out = TextTransform.apply(
            existing = "이전 내용",
            mode = TextEditMode.REPLACE_ALL,
            payload = "테스트 제목 #{count}",
            vars = mapOf("count" to "3"),
        )
        assertEquals("테스트 제목 #3", out)
    }

    @Test
    fun appendsPrependsFindReplacesAndDeletesKoreanAndEmoji() {
        assertEquals(
            "안녕하세요 😊!",
            TextTransform.apply("안녕하세요", TextEditMode.APPEND, " 😊!"),
        )
        assertEquals(
            "[공지] 테스트",
            TextTransform.apply("테스트", TextEditMode.PREPEND, "[공지] "),
        )
        assertEquals(
            "수정 문장입니다",
            TextTransform.apply("기존 문장입니다", TextEditMode.FIND_REPLACE, "수정 문장", findText = "기존 문장"),
        )
        assertEquals(
            "내용입니다",
            TextTransform.apply("[임시] 내용입니다", TextEditMode.DELETE_SUBSTRING, "", findText = "[임시] "),
        )
    }
}

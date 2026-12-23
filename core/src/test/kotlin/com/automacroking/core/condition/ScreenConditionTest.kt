package com.automacroking.core.condition

import com.automacroking.core.coordinate.ScreenBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ScreenConditionTest {

    private val bounds = ScreenBounds(1080, 2400, 1)

    @Test
    fun matchesVisibleTextCaseInsensitively() {
        val nodes = listOf(
            ScreenTextNode(text = "취소", centerX = 200f, centerY = 1800f, visibleToUser = true),
            ScreenTextNode(text = "Next Step", centerX = 800f, centerY = 1800f, visibleToUser = true),
        )
        val hit = ScreenTextMatcher.findMatch("next", nodes, bounds, stepId = 5)
        assertNotNull(hit)
        assertEquals(5, hit!!.id)
        assertEquals(800f, hit.xPx, 1f)
        assertEquals(1800f, hit.yPx, 1f)
    }

    @Test
    fun ignoresInvisibleNodesAndMatchesContentDesc() {
        val nodes = listOf(
            ScreenTextNode(text = "확인", centerX = 100f, centerY = 100f, visibleToUser = false),
            ScreenTextNode(text = "", contentDesc = "확인 버튼", centerX = 540f, centerY = 1200f, visibleToUser = true),
        )
        val hit = ScreenTextMatcher.findMatch("확인", nodes, bounds, stepId = 2)
        assertNotNull(hit)
        assertEquals(540f, hit!!.xPx, 1f)
        assertEquals(1200f, hit.yPx, 1f)
    }

    @Test
    fun returnsNullOnBlankQueryOrNoMatch() {
        val nodes = listOf(ScreenTextNode(text = "닫기", centerX = 100f, centerY = 100f))
        assertNull(ScreenTextMatcher.findMatch("   ", nodes, bounds))
        assertNull(ScreenTextMatcher.findMatch("시작", nodes, bounds))
    }

    @Test
    fun matchesMultipleKeywordsInPriorityOrder() {
        val nodes = listOf(
            ScreenTextNode(text = "다음", centerX = 700f, centerY = 1900f, visibleToUser = true),
            ScreenTextNode(text = "건너뛰기", centerX = 300f, centerY = 1900f, visibleToUser = true),
        )
        val hit = ScreenTextMatcher.findMatch("확인, 다음 | 건너뛰기", nodes, bounds, stepId = 7)
        assertNotNull(hit)
        assertEquals(700f, hit!!.xPx, 1f)
        assertEquals(1900f, hit.yPx, 1f)
    }

    @Test
    fun prefersSmallestMatchingNodeSoContainerTextDoesNotStealTheTap() {
        val nodes = listOf(
            ScreenTextNode(
                text = "확인하려면 버튼을 누르세요",
                centerX = 540f,
                centerY = 1200f,
                visibleToUser = true,
                areaPx = 1080L * 1200L,
            ),
            ScreenTextNode(
                text = "확인",
                centerX = 800f,
                centerY = 1800f,
                visibleToUser = true,
                areaPx = 300L * 100L,
            ),
        )
        val hit = ScreenTextMatcher.findMatch("확인", nodes, bounds, stepId = 9)
        assertNotNull(hit)
        assertEquals(800f, hit!!.xPx, 1f)
        assertEquals(1800f, hit.yPx, 1f)
    }

    @Test
    fun parseQueriesSplitsCommaPipeAndNewline() {
        assertEquals(
            listOf("확인", "다음", "건너뛰기", "닫기"),
            ScreenTextMatcher.parseQueries(" 확인 , 다음 | 건너뛰기\n닫기 \n"),
        )
    }

    @Test
    fun invalidBoundsReturnNull() {
        val nodes = listOf(ScreenTextNode(text = "확인", centerX = 100f, centerY = 100f))
        assertNull(ScreenTextMatcher.findMatch("확인", nodes, ScreenBounds(0, 0)))
    }
}

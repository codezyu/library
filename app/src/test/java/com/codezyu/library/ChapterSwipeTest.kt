package com.codezyu.library

import org.junit.Assert.assertEquals
import org.junit.Test
import org.readium.r2.navigator.input.DragEvent.Type

class ChapterSwipeTest {
    private val swipe = ChapterSwipe(touchSlop = 16)

    private fun end(x: Float, y: Float, width: Int = 720, rtl: Boolean = false) =
        swipe.step(Type.End, x, y, width, rtl)

    @Test
    fun shortScrollWithSidewaysDriftDoesNotChangeChapter() {
        for (direction in listOf(-1f, 1f)) {
            swipe.step(Type.Start, direction * 12, -24f, 720, false)
            assertEquals(0, end(direction * 64, -128f))
        }
    }

    @Test
    fun verticalMotionLocksTheEntireGestureButNotTheNextOne() {
        swipe.step(Type.Start, 1f, 7f, 720, false)
        swipe.step(Type.Move, 8f, 92f, 720, false)
        assertEquals(0, end(-230f, 10f))
        swipe.step(Type.Start, -30f, 2f, 720, false)
        assertEquals(1, end(-230f, 10f))
    }

    @Test
    fun shortOrDiagonalGesturesAreIgnoredEvenOnWideScreens() {
        assertEquals(0, end(-80f, 1f, width = 420))
        assertEquals(0, end(190f, 8f, width = 1600))
        assertEquals(0, end(280f, 170f))
    }

    @Test
    fun deliberateSwipeTurnsOnceOnReleaseAndRespectsReadingDirection() {
        assertEquals(0, swipe.step(Type.Start, -16f, 0f, 720, false))
        assertEquals(0, swipe.step(Type.Move, -250f, 5f, 720, false))
        assertEquals(1, end(-300f, 6f))
        assertEquals(-1, end(300f, -12f))
        assertEquals(-1, end(-300f, -12f, rtl = true))
        assertEquals(1, end(300f, 6f, rtl = true))
    }
}

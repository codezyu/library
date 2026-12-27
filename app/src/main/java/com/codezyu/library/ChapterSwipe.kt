package com.codezyu.library

import kotlin.math.abs
import org.readium.r2.navigator.input.DragEvent

/** Readium gives us cumulative displacement in viewport pixels, including on release. */
internal class ChapterSwipe(private val touchSlop: Int) {
    private var vertical = false

    fun step(type: DragEvent.Type, dx: Float, dy: Float, width: Int, rtl: Boolean): Int {
        if (type == DragEvent.Type.Start) vertical = false
        // Once the reader scrolls, drifting sideways before lifting must not turn a chapter.
        if (abs(dy) >= touchSlop && abs(dx) < 2 * abs(dy)) vertical = true
        if (type != DragEvent.Type.End || vertical) return 0
        if (abs(dx) < maxOf(6f * touchSlop, .15f * width)) return 0
        return if ((dx < 0) != rtl) 1 else -1
    }
}

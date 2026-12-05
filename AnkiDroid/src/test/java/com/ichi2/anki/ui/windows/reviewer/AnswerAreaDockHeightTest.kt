// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.ui.windows.reviewer

import org.junit.Test
import kotlin.test.assertEquals

class AnswerAreaDockHeightTest {
    @Test
    fun `tall windows keep the requested dock height`() {
        assertEquals(90, dockHeight(intrinsicHeight = 60, availableHeight = 600, percentage = 150, compactHeight = false))
    }

    @Test
    fun `the default size uses the height of the buttons`() {
        assertEquals(60, dockHeight(intrinsicHeight = 60, availableHeight = 600, percentage = 100, compactHeight = false))
    }

    @Test
    fun `a short window caps the dock so the card keeps its space`() {
        // 200 available: 55% is 110, while 200% of the buttons would be 120 and squeeze the card
        assertEquals(110, dockHeight(intrinsicHeight = 60, availableHeight = 200, percentage = 200, compactHeight = true))
    }

    @Test
    fun `the dock never shrinks below the height of the buttons`() {
        assertEquals(60, dockHeight(intrinsicHeight = 60, availableHeight = 80, percentage = 100, compactHeight = true))
    }
}

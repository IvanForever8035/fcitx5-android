/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android

import org.fcitx.fcitx5.android.input.keyboard.SwipeInputSample
import org.fcitx.fcitx5.android.input.keyboard.SwipeInputTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeInputTrackerTest {

    private fun point(key: Char?, x: Float, y: Float, timeMs: Long) =
        SwipeInputSample(x, y, timeMs, key)

    @Test
    fun straightPathDoesNotCollectKeysCrossedInTheMiddle() {
        val tracker = SwipeInputTracker()
        tracker.start(point('n', 0f, 0f, 0))
        tracker.add(point('j', 10f, 10f, 10))
        tracker.complete(point('i', 20f, 20f, 20))

        assertFalse(tracker.isActive)
        assertEquals("ni", tracker.takeUndelivered())
    }

    @Test
    fun turnsActivateAndExposeBufferedLettersImmediately() {
        val tracker = SwipeInputTracker()
        tracker.start(point('n', 0f, 0f, 0))
        tracker.add(point('j', 10f, 0f, 10))
        tracker.add(point('i', 20f, 0f, 20))
        tracker.add(point('h', 20f, 10f, 30))
        tracker.add(point('h', 20f, 10f, 130))

        assertTrue(tracker.readyToClaim)
        assertEquals("nih", tracker.takeUndelivered())
    }

    @Test
    fun twoDeliberateTurnsCanClaimWithoutWaitingForLift() {
        val tracker = SwipeInputTracker()
        tracker.start(point('n', 0f, 0f, 0))
        tracker.add(point('i', 10f, 0f, 10))
        tracker.add(point('h', 10f, 10f, 20))
        tracker.add(point('a', 0f, 10f, 30))

        assertTrue(tracker.readyToClaim)
        assertEquals("nih", tracker.takeUndelivered())
    }

    @Test
    fun pauseAllowsARepeatedLetterAfterLeavingIt() {
        val tracker = SwipeInputTracker()
        tracker.start(point('h', 0f, 0f, 0))
        tracker.add(point('e', 10f, 0f, 10))
        tracker.add(point('l', 10f, 10f, 20))
        tracker.add(point('l', 10f, 10f, 150))
        tracker.add(point(null, 20f, 10f, 160))
        tracker.add(point('l', 10f, 10f, 170))
        tracker.add(point('l', 10f, 10f, 270))
        tracker.complete(point('o', 20f, 10f, 280))

        assertEquals("hello", tracker.takeUndelivered())
    }

    @Test
    fun resetDiscardsCancelledPath() {
        val tracker = SwipeInputTracker()
        tracker.start(point('n', 0f, 0f, 0))
        tracker.add(point('i', 10f, 0f, 10))
        tracker.add(point('h', 10f, 10f, 20))
        tracker.reset()

        assertFalse(tracker.isActive)
        assertEquals("", tracker.takeUndelivered())
    }
}

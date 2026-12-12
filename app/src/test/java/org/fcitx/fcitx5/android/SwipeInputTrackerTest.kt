/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android

import org.fcitx.fcitx5.android.input.keyboard.SwipeInputTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeInputTrackerTest {

    @Test
    fun activatesAfterThreeDifferentKeys() {
        val tracker = SwipeInputTracker()
        tracker.start('n')
        tracker.add('i')
        assertFalse(tracker.isActive)
        tracker.add('h')
        assertTrue(tracker.isActive)
        assertEquals("nih", tracker.finish())
    }

    @Test
    fun keepsRepeatedLettersAfterLeavingTheKey() {
        val tracker = SwipeInputTracker()
        tracker.start('h')
        tracker.add('e')
        tracker.add('l')
        tracker.add(null)
        tracker.add('l')
        assertEquals("hell", tracker.finish())
    }

    @Test
    fun shortMovementDoesNotBecomeSwipe() {
        val tracker = SwipeInputTracker()
        tracker.start('a')
        tracker.add('s')
        assertNull(tracker.finish())
        assertFalse(tracker.isActive)
    }

    @Test
    fun resetDiscardsCancelledPath() {
        val tracker = SwipeInputTracker()
        tracker.start('n')
        tracker.add('i')
        tracker.add('h')
        tracker.reset()
        assertNull(tracker.finish())
    }
}

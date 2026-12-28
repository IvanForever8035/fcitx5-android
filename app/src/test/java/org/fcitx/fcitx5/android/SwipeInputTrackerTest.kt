/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android

import org.fcitx.fcitx5.android.input.keyboard.SwipeInputSample
import org.fcitx.fcitx5.android.input.keyboard.SwipeInputTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeInputTrackerTest {

    private fun point(key: Char?, x: Float, y: Float, timeMs: Long = 0) =
        SwipeInputSample(x, y, timeMs, key)

    private fun trackerWith(path: List<SwipeInputSample>): SwipeInputTracker {
        val tracker = SwipeInputTracker()
        tracker.start(path.first())
        path.drop(1).dropLast(1).forEach { tracker.add(it) }
        tracker.complete(path.last())
        return tracker
    }

    @Test
    fun straightPathDoesNotCollectKeysCrossedInTheMiddle() {
        val path = listOf(
            point('n', 0f, 0f),
            point('j', 8f, 0f),
            point('j', 16f, 0f),
            point('j', 24f, 0f),
            point('j', 32f, 0f),
            point('j', 40f, 0f),
            point('i', 48f, 0f),
        )
        val tracker = trackerWith(path)

        assertFalse(tracker.isActive)
        assertEquals("ni", tracker.takeUndelivered())
    }

    @Test
    fun jitteredStraightVerticalPathDoesNotCountAsTurn() {
        val offsets = listOf(0f, 1f, -1f, 1f, -1f, 0f, 1f, -1f, 0f)
        val tracker = SwipeInputTracker(turnWindowPx = 24f, turnMinSegmentPx = 8f)
        tracker.start(point('q', offsets[0], 0f))
        for (i in 1 until offsets.size) {
            tracker.add(point('w', offsets[i], i * 8f))
        }
        tracker.complete(point('y', offsets.last(), 64f))

        assertEquals(0, tracker.turns)
        assertFalse(tracker.isActive)
    }

    @Test
    fun endpointInGapDoesNotBorrowPreviousKey() {
        val tracker = SwipeInputTracker()
        tracker.start(point('n', 0f, 0f))
        tracker.add(point('j', 8f, 0f))
        tracker.complete(point(null, 16f, 0f))

        assertEquals("n", tracker.recognizedSequence)
        assertFalse(tracker.isActive)
    }

    @Test
    fun slowMovementDoesNotCountAsPause() {
        val tracker = SwipeInputTracker(pauseMovementPx = 2f)
        tracker.start(point('n', 0f, 0f, 0))
        tracker.add(point('i', 10f, 0f, 20))
        tracker.add(point('i', 13f, 0f, 50))
        tracker.add(point('i', 16f, 0f, 80))
        tracker.add(point('i', 19f, 0f, 110))

        assertFalse(tracker.isActive)
        assertEquals("n", tracker.recognizedSequence)
    }

    @Test
    fun oneClearTurnIsEnoughForThreeLetters() {
        val path = listOf(
            point('n', 0f, 0f),
            point('j', 8f, 0f),
            point('j', 16f, 0f),
            point('i', 24f, 0f),
            point('i', 24f, 8f),
            point('h', 24f, 16f),
            point('h', 24f, 24f),
        )
        val tracker = trackerWith(path)

        assertTrue(tracker.isActive)
        assertTrue(tracker.turns >= 1)
        assertEquals("nih", tracker.takeUndelivered())
    }

    @Test
    fun smoothNinetyDegreeArcCountsAsATurn() {
        // Approach and leave the rounded corner along its tangents.
        val path = listOf(
            point('n', 0f, 0f),
            point('j', 8f, 0f),
            point('i', 16f, 0f),
            point('i', 20f, 1f),
            point('i', 23f, 4f),
            point('i', 24f, 8f),
            point('h', 24f, 16f),
            point('h', 24f, 24f),
        )
        val tracker = trackerWith(path)

        assertTrue(tracker.isActive)
        assertEquals(3, tracker.recognizedSequence.length)
        assertEquals('n', tracker.recognizedSequence.first())
        assertEquals('h', tracker.recognizedSequence.last())
    }

    @Test
    fun rectanglePathCollectsCornerLetters() {
        val path = listOf(
            point('n', 0f, 0f),
            point('j', 8f, 0f),
            point('i', 16f, 0f),
            point('i', 24f, 0f),
            point('i', 24f, 8f),
            point('h', 24f, 16f),
            point('h', 24f, 24f),
            point('a', 16f, 24f),
            point('a', 8f, 24f),
            point('a', 0f, 24f),
            point('a', 0f, 16f),
        )
        val tracker = trackerWith(path)

        assertTrue(tracker.isActive)
        assertTrue(tracker.turns >= 3)
    }

    @Test
    fun fastFlickAcrossLettersDoesNotBecomeSwipe() {
        val path = listOf(
            point('q', 0f, 0f),
            point('w', 0f, 8f),
            point('e', 0f, 16f),
            point('r', 0f, 24f),
            point('t', 0f, 32f),
            point('y', 0f, 40f),
        )
        val tracker = trackerWith(path)

        assertFalse(tracker.isActive)
        assertEquals("qy", tracker.takeUndelivered())
    }

    @Test
    fun twoLettersClaimWhenTheFingerPausesOnTheSecondKey() {
        val tracker = SwipeInputTracker()
        tracker.start(point('n', 0f, 0f, 0))
        tracker.add(point('n', 8f, 4f, 30))
        tracker.add(point('i', 20f, 10f, 80))
        assertFalse(tracker.isActive)
        tracker.add(point('i', 20f, 10f, 140))

        assertTrue(tracker.isActive)
        assertEquals("ni", tracker.takeUndelivered())
    }

    @Test
    fun verticalPauseConfirmsWhileFingerIsStillDown() {
        val tracker = SwipeInputTracker()
        tracker.start(point('h', 0f, 48f, 0))
        tracker.add(point('y', 0f, 0f, 40), confirmPause = false)

        assertEquals(100L, tracker.pauseDeadlineMs)
        assertFalse(tracker.confirmDwell(99))
        assertTrue(tracker.confirmDwell(100))
        assertEquals("pause", tracker.activationReason)
        assertEquals(2, tracker.sampleCount)
        assertEquals("hy", tracker.takeUndelivered())

        tracker.complete(point('y', 0f, 0f, 130))
        assertEquals("", tracker.takeUndelivered())
    }

    @Test
    fun movingWithinTheSecondKeyRestartsTheDwellDeadline() {
        val tracker = SwipeInputTracker()
        tracker.start(point('h', 0f, 48f, 0))
        tracker.add(point('y', 0f, 0f, 40), confirmPause = false)
        tracker.add(point('y', 0f, -1f, 70), confirmPause = false)
        assertEquals(100L, tracker.pauseDeadlineMs)

        tracker.add(point('y', 0f, -4f, 95), confirmPause = false)
        assertEquals(155L, tracker.pauseDeadlineMs)
        assertFalse(tracker.confirmDwell(100))
        assertTrue(tracker.confirmDwell(155))
    }

    @Test
    fun leavingTheLetterOrResettingClearsPendingDwell() {
        val tracker = SwipeInputTracker()
        tracker.start(point('h', 0f, 48f, 0))
        tracker.add(point('y', 0f, 0f, 40), confirmPause = false)
        tracker.add(point(null, 0f, -8f, 90), confirmPause = false)
        assertNull(tracker.pauseDeadlineMs)
        assertFalse(tracker.confirmDwell(100))

        tracker.add(point('y', 0f, 0f, 120), confirmPause = false)
        assertEquals(180L, tracker.pauseDeadlineMs)
        tracker.reset()
        assertNull(tracker.pauseDeadlineMs)
        assertFalse(tracker.confirmDwell(180))
        assertEquals("", tracker.takeUndelivered())
    }

    @Test
    fun verticalPauseClaimsOnReleaseWithoutAnotherMove() {
        val tracker = SwipeInputTracker()
        tracker.start(point('h', 0f, 48f, 0))
        tracker.add(point('y', 0f, 0f, 40), confirmPause = false)
        assertFalse(tracker.isActive)

        assertTrue(tracker.complete(point('y', 1f, 0f, 100), requirePause = true))
        assertEquals("pause", tracker.activationReason)
        assertEquals("hy", tracker.takeUndelivered())
    }

    @Test
    fun verticalFlickWithoutEnoughDwellDoesNotClaim() {
        val tracker = SwipeInputTracker()
        tracker.start(point('h', 0f, 48f, 0))
        tracker.add(point('y', 0f, 0f, 40), confirmPause = false)

        assertFalse(tracker.complete(point('y', 0f, 0f, 99), requirePause = true))
    }

    @Test
    fun verticalReleaseAfterMovingAgainDoesNotUseEarlierPause() {
        val tracker = SwipeInputTracker()
        tracker.start(point('h', 0f, 48f, 0))
        tracker.add(point('y', 0f, 0f, 40), confirmPause = false)
        tracker.add(point('y', 0f, 0f, 110), confirmPause = false)
        assertFalse(tracker.isActive)

        assertFalse(tracker.complete(point('y', 0f, -4f, 120), requirePause = true))
    }

    @Test
    fun interpolatedPathSamplesDoNotStartDwell() {
        val tracker = SwipeInputTracker()
        tracker.start(point('h', 0f, 48f, 0))
        tracker.addPathSample(point('y', 0f, 1f, 40))

        assertFalse(tracker.complete(point('y', 0f, 0f, 100), requirePause = true))
    }

    @Test
    fun diagonalPauseClaimsOnReleaseWithoutAnotherMove() {
        val tracker = SwipeInputTracker()
        tracker.start(point('h', 0f, 48f, 0))
        tracker.add(point('u', 40f, 0f, 40))
        assertFalse(tracker.isActive)

        assertTrue(tracker.complete(point('u', 40f, 0f, 100)))
        assertEquals("hu", tracker.takeUndelivered())
    }

    @Test
    fun holdingOnlyTheStartingKeyDoesNotClaimSwipe() {
        val tracker = SwipeInputTracker()
        tracker.start(point('n', 0f, 0f, 0))
        tracker.add(point('n', 0f, 0f, 150))
        tracker.complete(point('n', 0f, 0f, 320))

        assertFalse(tracker.isActive)
        assertFalse(tracker.hasCrossedDifferentKey)
        assertEquals("n", tracker.takeUndelivered())
    }
    @Test
    fun resetDiscardsCancelledPath() {
        val tracker = SwipeInputTracker()
        tracker.start(point('n', 0f, 0f))
        tracker.add(point('i', 10f, 0f))
        tracker.add(point('h', 10f, 10f))
        tracker.reset()

        assertFalse(tracker.isActive)
        assertEquals("", tracker.takeUndelivered())
    }
}

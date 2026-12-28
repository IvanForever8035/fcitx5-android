/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import kotlin.math.acos
import kotlin.math.sqrt

internal data class SwipeInputSample(
    val x: Float,
    val y: Float,
    val timeMs: Long,
    val key: Char?,
)

/**
 * Turns a finger path into deliberate letter keys.
 *
 * A key is accepted only at the start, at the end, or where the path turns.
 * Turning is measured from the two direction vectors around a vertex in a
 * path window, so small touch jitter does not accumulate into a false turn.
 */
internal class SwipeInputTracker(
    private val activationKeyCount: Int = 3,
    private val turnWindowPx: Float = 24f,
    private val turnThresholdRad: Float = 0.8f,
    private val turnMinSegmentPx: Float = 8f,
    private val pauseDurationMs: Long = 60L,
    private val pauseMovementPx: Float = 2f,
) {
    private val samples = ArrayList<SwipeInputSample>()
    private val cumulative = ArrayList<Float>()
    private val sequence = StringBuilder()
    private val distinctKeys = HashSet<Char>()

    private var lastAcceptedKey: Char? = null
    private var startKey: Char? = null
    private var dwellKey: Char? = null
    private var dwellStartX = 0f
    private var dwellStartY = 0f
    private var dwellStartTime = 0L
    private var keyChangedSinceAccept = false
    private var lastTurnDistance = 0f
    private var turnCount = 0
    private var deliveredLength = 0
    var activationReason: String? = null
        private set

    var isActive = false
        private set

    val sampleCount: Int
        get() = samples.size

    val recognizedSequence: String
        get() = sequence.toString()

    val turns: Int
        get() = turnCount

    val hasCrossedDifferentKey: Boolean
        get() = samples.any { it.key != null && it.key != startKey }

    val pauseDeadlineMs: Long?
        get() = dwellKey?.let { dwellStartTime + pauseDurationMs }

    fun start(sample: SwipeInputSample) {
        reset()
        startKey = sample.key
        append(sample)
        accept(sample.key)
    }

    // Interpolated samples describe the path, but are not evidence of a pause.
    fun addPathSample(sample: SwipeInputSample) {
        append(sample)
        detectTurn()
    }

    fun add(sample: SwipeInputSample, confirmPause: Boolean = true) {
        addPathSample(sample)
        updateDwell(sample)
        if (confirmPause) pausedKeyAt(sample.timeMs)?.let(::acceptPause)
    }

    fun complete(sample: SwipeInputSample, requirePause: Boolean = false): Boolean {
        addPathSample(sample)
        updateDwell(sample)
        val paused = confirmDwell(sample.timeMs, requiredForClaim = requirePause)
        accept(sample.key, "end")
        return if (requirePause) paused else isActive
    }

    // Time can advance without a new touch sample while the finger is still.
    fun confirmDwell(timeMs: Long, requiredForClaim: Boolean = true): Boolean {
        val key = pausedKeyAt(timeMs) ?: return false
        acceptPause(key)
        if (requiredForClaim && isActive) activationReason = "pause"
        return isActive
    }

    fun takeUndelivered(): String {
        if (deliveredLength >= sequence.length) return ""
        return sequence.substring(deliveredLength).also {
            deliveredLength = sequence.length
        }
    }

    fun reset() {
        samples.clear()
        cumulative.clear()
        sequence.clear()
        distinctKeys.clear()
        lastAcceptedKey = null
        startKey = null
        dwellKey = null
        dwellStartX = 0f
        dwellStartY = 0f
        dwellStartTime = 0L
        keyChangedSinceAccept = false
        lastTurnDistance = 0f
        turnCount = 0
        deliveredLength = 0
        activationReason = null
        isActive = false
    }

    private fun append(sample: SwipeInputSample) {
        val previous = samples.lastOrNull()
        val distance = if (previous == null) 0f else sqrt(
            (sample.x - previous.x) * (sample.x - previous.x) +
                    (sample.y - previous.y) * (sample.y - previous.y)
        )
        samples.add(sample)
        cumulative.add((cumulative.lastOrNull() ?: 0f) + distance)
        if (sample.key != null && sample.key != lastAcceptedKey) {
            keyChangedSinceAccept = true
        }
    }

    private fun detectTurn() {
        val end = samples.lastIndex
        if (end < 2) return
        val endDistance = cumulative[end]
        if (endDistance - lastTurnDistance < turnWindowPx) return

        var start = end - 1
        while (start > 0 && endDistance - cumulative[start] < turnWindowPx) start--
        if (end - start < 2) return

        var vertex = -1
        var maxAngle = 0f
        for (candidate in start + 1 until end) {
            val firstLength = cumulative[candidate] - cumulative[start]
            val secondLength = cumulative[end] - cumulative[candidate]
            if (firstLength < turnMinSegmentPx || secondLength < turnMinSegmentPx) continue
            val firstX = samples[candidate].x - samples[start].x
            val firstY = samples[candidate].y - samples[start].y
            val secondX = samples[end].x - samples[candidate].x
            val secondY = samples[end].y - samples[candidate].y
            val firstMagnitude = sqrt(firstX * firstX + firstY * firstY)
            val secondMagnitude = sqrt(secondX * secondX + secondY * secondY)
            if (firstMagnitude < turnMinSegmentPx || secondMagnitude < turnMinSegmentPx) continue
            val cosine = ((firstX * secondX + firstY * secondY) /
                    (firstMagnitude * secondMagnitude)).coerceIn(-1f, 1f)
            val angle = acos(cosine)
            if (angle > maxAngle) {
                maxAngle = angle
                vertex = candidate
            }
        }

        if (maxAngle >= turnThresholdRad && vertex >= 0) {
            lastTurnDistance = endDistance
            turnCount++
            accept(keyNear(vertex), "turn")
        }
    }

    private fun updateDwell(sample: SwipeInputSample) {
        val key = sample.key
        if (key == null || key == startKey) {
            dwellKey = null
            return
        }
        val dx = sample.x - dwellStartX
        val dy = sample.y - dwellStartY
        if (dwellKey != key || dx * dx + dy * dy > pauseMovementPx * pauseMovementPx) {
            dwellKey = key
            dwellStartX = sample.x
            dwellStartY = sample.y
            dwellStartTime = sample.timeMs
        }
    }

    private fun pausedKeyAt(timeMs: Long): Char? =
        dwellKey?.takeIf { timeMs - dwellStartTime >= pauseDurationMs }

    private fun acceptPause(key: Char) {
        accept(key, "pause")
        if (!isActive && sequence.length >= 2) {
            isActive = true
            activationReason = "pause"
        }
    }

    private fun keyNear(index: Int): Char? =
        samples.getOrNull(index)?.key

    private fun accept(key: Char?, reason: String? = null) {
        if (key == null) return
        if (key == lastAcceptedKey && !keyChangedSinceAccept) return
        val wasActive = isActive
        sequence.append(key)
        distinctKeys += key
        lastAcceptedKey = key
        keyChangedSinceAccept = false
        if (distinctKeys.size >= activationKeyCount) {
            isActive = true
        }
        if (isActive && !wasActive && activationReason == null) {
            activationReason = reason ?: "turn"
        }
    }
}

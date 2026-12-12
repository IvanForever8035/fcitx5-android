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
 * Turning is measured as the accumulated direction change over a window of
 * the path, so a rounded 90-degree corner counts while a straight line
 * crossing a key does not.
 */
internal class SwipeInputTracker(
    private val activationKeyCount: Int = 3,
    private val turnWindowPx: Float = 24f,
    private val turnThresholdRad: Float = 0.8f,
    private val keySearchRadiusPx: Float = 24f,
    private val pauseDurationMs: Long = 120L,
    private val pauseMovementPx: Float = 6f,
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

    fun start(sample: SwipeInputSample) {
        reset()
        startKey = sample.key
        append(sample)
        accept(sample.key)
    }

    fun add(sample: SwipeInputSample) {
        append(sample)
        detectTurn()
        detectPause(sample)
    }

    fun complete(sample: SwipeInputSample) {
        add(sample)
        accept(keyNear(samples.size - 1))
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
        val end = samples.size - 1
        if (end < 2) return
        val endDistance = cumulative[end]
        if (endDistance - lastTurnDistance < turnWindowPx) return

        var start = end
        while (start > 0 && endDistance - cumulative[start] < turnWindowPx) {
            start--
        }
        if (end - start < 2) return

        var totalTurn = 0f
        var vertex = -1
        var maxAngle = 0f
        var previousX = 0f
        var previousY = 0f
        var hasPrevious = false

        for (i in start until end) {
            val dx = samples[i + 1].x - samples[i].x
            val dy = samples[i + 1].y - samples[i].y
            val length = sqrt(dx * dx + dy * dy)
            if (length < 1f) continue
            val directionX = dx / length
            val directionY = dy / length
            if (hasPrevious) {
                val cosine = (previousX * directionX + previousY * directionY)
                    .coerceIn(-1f, 1f)
                val angle = acos(cosine)
                totalTurn += angle
                if (angle > maxAngle) {
                    maxAngle = angle
                    vertex = i
                }
            }
            previousX = directionX
            previousY = directionY
            hasPrevious = true
        }

        if (totalTurn >= turnThresholdRad && vertex >= 0) {
            lastTurnDistance = endDistance
            turnCount++
            accept(keyNear(vertex))
        }
    }

    private fun detectPause(sample: SwipeInputSample) {
        val key = sample.key
        if (key == null || key == startKey) {
            dwellKey = null
            return
        }
        if (dwellKey != key) {
            dwellKey = key
            dwellStartX = sample.x
            dwellStartY = sample.y
            dwellStartTime = sample.timeMs
            return
        }
        val dx = sample.x - dwellStartX
        val dy = sample.y - dwellStartY
        if (dx * dx + dy * dy > pauseMovementPx * pauseMovementPx) {
            dwellStartX = sample.x
            dwellStartY = sample.y
            dwellStartTime = sample.timeMs
            return
        }
        if (sample.timeMs - dwellStartTime >= pauseDurationMs) {
            accept(key)
            isActive = distinctKeys.size >= activationKeyCount ||
                    (startKey != key && sequence.length >= 2)
        }
    }

    private fun keyNear(index: Int): Char? {
        if (samples.isEmpty()) return null
        val vertex = samples[index.coerceIn(0, samples.size - 1)]
        var best: Char? = null
        var bestDistance = Float.MAX_VALUE
        for (sample in samples) {
            val key = sample.key ?: continue
            val dx = sample.x - vertex.x
            val dy = sample.y - vertex.y
            val distance = dx * dx + dy * dy
            if (distance <= keySearchRadiusPx * keySearchRadiusPx && distance < bestDistance) {
                bestDistance = distance
                best = key
            }
        }
        return best
    }

    private fun accept(key: Char?) {
        if (key == null) return
        if (key == lastAcceptedKey && !keyChangedSinceAccept) return
        sequence.append(key)
        distinctKeys += key
        lastAcceptedKey = key
        keyChangedSinceAccept = false
        if (distinctKeys.size >= activationKeyCount) {
            isActive = true
        }
    }
}

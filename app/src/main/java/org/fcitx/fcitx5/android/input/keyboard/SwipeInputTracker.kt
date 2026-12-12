/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import kotlin.math.sqrt

internal data class SwipeInputSample(
    val x: Float,
    val y: Float,
    val timeMs: Long,
    val key: Char?,
)

/** Extracts deliberate keys from a path instead of every key the path crosses. */
internal class SwipeInputTracker(
    private val activationKeyCount: Int = 3,
    private val pauseDurationMs: Long = 90L,
    private val pauseDistancePx: Float = 6f,
    private val turnCosine: Float = 0.82f,
) {
    private val sequence = StringBuilder()
    private val distinctKeys = HashSet<Char>()

    private var lastPoint: SwipeInputSample? = null
    private var lastDirectionX = 0f
    private var lastDirectionY = 0f
    private var hasDirection = false
    private var lastMovingAt = 0L
    private var lastAcceptedKey: Char? = null
    private var leftAcceptedKey = true
    private var returnedToAcceptedKey = false
    private var turnCount = 0
    private var deliveredLength = 0

    var isActive = false
        private set

    var hasPauseEvidence = false
        private set

    val readyToClaim: Boolean
        get() = isActive && (hasPauseEvidence || turnCount >= 2)

    val hasTwoTurns: Boolean
        get() = turnCount >= 2

    fun start(sample: SwipeInputSample) {
        reset()
        lastPoint = sample
        lastMovingAt = sample.timeMs
        accept(sample.key)
    }

    fun add(sample: SwipeInputSample) {
        val previous = lastPoint ?: run {
            start(sample)
            return
        }
        noteKey(sample.key)

        val dx = sample.x - previous.x
        val dy = sample.y - previous.y
        val distance = sqrt(dx * dx + dy * dy)
        if (distance > pauseDistancePx) {
            val directionX = dx / distance
            val directionY = dy / distance
            if (hasDirection) {
                val cosine = lastDirectionX * directionX + lastDirectionY * directionY
                if (cosine < turnCosine) {
                    turnCount++
                    // The corner is at the previous point; use the current key
                    // when sparse sampling placed the corner just outside a key.
                    accept(previous.key ?: sample.key)
                }
            }
            lastDirectionX = directionX
            lastDirectionY = directionY
            hasDirection = true
            lastMovingAt = sample.timeMs
        } else if (
            sample.timeMs - lastMovingAt >= pauseDurationMs &&
            sample.key != null
        ) {
            hasPauseEvidence = true
            accept(sample.key)
            lastMovingAt = sample.timeMs
        }
        lastPoint = sample
    }

    fun complete(sample: SwipeInputSample) {
        add(sample)
        accept(sample.key)
    }

    fun takeUndelivered(): String {
        if (deliveredLength >= sequence.length) return ""
        return sequence.substring(deliveredLength).also {
            deliveredLength = sequence.length
        }
    }

    fun reset() {
        sequence.clear()
        distinctKeys.clear()
        lastPoint = null
        lastDirectionX = 0f
        lastDirectionY = 0f
        hasDirection = false
        lastMovingAt = 0L
        lastAcceptedKey = null
        leftAcceptedKey = true
        returnedToAcceptedKey = false
        turnCount = 0
        deliveredLength = 0
        isActive = false
        hasPauseEvidence = false
    }

    private fun noteKey(key: Char?) {
        if (key != lastAcceptedKey) {
            leftAcceptedKey = true
        } else if (leftAcceptedKey) {
            returnedToAcceptedKey = true
        }
    }

    private fun accept(key: Char?) {
        if (key == null) return
        if (
            key == lastAcceptedKey &&
            !returnedToAcceptedKey
        ) return
        sequence.append(key)
        distinctKeys += key
        lastAcceptedKey = key
        leftAcceptedKey = false
        returnedToAcceptedKey = false
        if (distinctKeys.size >= activationKeyCount) {
            isActive = true
        }
    }
}

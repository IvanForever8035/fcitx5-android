/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

/** Collects letter hits and activates only after enough different keys are crossed. */
internal class SwipeInputTracker(
    private val activationKeyCount: Int = 3,
) {
    private val sequence = StringBuilder()
    private val distinctKeys = HashSet<Char>()
    private var lastKey: Char? = null

    var isActive = false
        private set

    fun start(key: Char?) {
        reset()
        if (key != null) {
            sequence.append(key)
            distinctKeys += key
            lastKey = key
        }
    }

    fun add(key: Char?) {
        if (key == null) {
            // A gap lets a path re-enter the same key for repeated letters.
            lastKey = null
            return
        }
        if (key == lastKey) return
        sequence.append(key)
        distinctKeys += key
        lastKey = key
        if (distinctKeys.size >= activationKeyCount) {
            isActive = true
        }
    }

    fun finish(): String? {
        val result = sequence.toString().takeIf { isActive }
        reset()
        return result
    }

    fun reset() {
        sequence.clear()
        distinctKeys.clear()
        lastKey = null
        isActive = false
    }
}

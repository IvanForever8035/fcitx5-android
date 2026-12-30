/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.content.Context
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import androidx.annotation.CallSuper
import androidx.annotation.DrawableRes
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.children
import androidx.core.view.updateLayoutParams
import org.fcitx.fcitx5.android.core.FcitxKeyMapping
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.core.KeyStates
import org.fcitx.fcitx5.android.core.KeySym
import org.fcitx.fcitx5.android.data.InputFeedbacks
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.keyboard.CustomGestureView.GestureType
import org.fcitx.fcitx5.android.input.keyboard.CustomGestureView.OnGestureListener
import org.fcitx.fcitx5.android.input.keyboard.CustomGestureView.SwipeAxis
import org.fcitx.fcitx5.android.input.popup.PopupAction
import org.fcitx.fcitx5.android.input.popup.PopupActionListener
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.above
import timber.log.Timber
import splitties.views.dsl.constraintlayout.below
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.centerHorizontally
import splitties.views.dsl.constraintlayout.centerVertically
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.leftOfParent
import splitties.views.dsl.constraintlayout.leftToRightOf
import splitties.views.dsl.constraintlayout.rightOfParent
import splitties.views.dsl.constraintlayout.rightToLeftOf
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.add
import kotlin.math.absoluteValue
import kotlin.math.roundToInt

abstract class BaseKeyboard(
    context: Context,
    protected val theme: Theme,
    private val keyLayout: List<List<KeyDef>>
) : ConstraintLayout(context) {

    var keyActionListener: KeyActionListener? = null

    private val prefs = AppPrefs.getInstance()

    private val popupOnKeyPress by prefs.keyboard.popupOnKeyPress
    private val expandKeypressArea by prefs.keyboard.expandKeypressArea
    private val swipeSymbolDirection by prefs.keyboard.swipeSymbolDirection

    private val spaceSwipeMoveCursor = prefs.keyboard.spaceSwipeMoveCursor
    private val spaceKeys = mutableListOf<KeyView>()
    private val spaceSwipeChangeListener = ManagedPreference.OnChangeListener<Boolean> { _, v ->
        spaceKeys.forEach {
            it.swipeEnabled = v
        }
    }

    private val vivoKeypressWorkaround by prefs.advanced.vivoKeypressWorkaround

    private val hapticOnRepeat by prefs.keyboard.hapticOnRepeat

    var popupActionListener: PopupActionListener? = null

    private val selectionSwipeThreshold = dp(10f)
    private val inputSwipeThreshold = dp(36f)

    // a rather large threshold effectively disables swipe of the direction
    private val disabledSwipeThreshold = dp(800f)

    private val keyRows: List<ConstraintLayout>

    init {
        isMotionEventSplittingEnabled = true
        keyRows = keyLayout.map { row ->
            val keyViews = row.map(::createKeyView)
            constraintLayout Row@{
                isMotionEventSplittingEnabled = true
                var totalWidth = 0f
                keyViews.forEachIndexed { index, view ->
                    add(view, lParams {
                        centerVertically()
                        if (index == 0) {
                            leftOfParent()
                            horizontalChainStyle = LayoutParams.CHAIN_PACKED
                        } else {
                            leftToRightOf(keyViews[index - 1])
                        }
                        if (index == keyViews.size - 1) {
                            rightOfParent()
                            // for RTL
                            horizontalChainStyle = LayoutParams.CHAIN_PACKED
                        } else {
                            rightToLeftOf(keyViews[index + 1])
                        }
                        val def = row[index]
                        matchConstraintPercentWidth = def.appearance.percentWidth
                    })
                    row[index].appearance.percentWidth.let {
                        // 0f means fill remaining space, thus does not need expanding
                        totalWidth += if (it != 0f) it else 1f
                    }
                }
                if (expandKeypressArea && totalWidth < 1f) {
                    val free = (1f - totalWidth) / 2f
                    keyViews.first().apply {
                        updateLayoutParams<LayoutParams> {
                            matchConstraintPercentWidth += free
                        }
                        layoutMarginLeft = free / (row.first().appearance.percentWidth + free)
                    }
                    keyViews.last().apply {
                        updateLayoutParams<LayoutParams> {
                            matchConstraintPercentWidth += free
                        }
                        layoutMarginRight = free / (row.last().appearance.percentWidth + free)
                    }
                }
            }
        }
        keyRows.forEachIndexed { index, row ->
            add(row, lParams {
                if (index == 0) topOfParent()
                else below(keyRows[index - 1])
                if (index == keyRows.size - 1) bottomOfParent()
                else above(keyRows[index + 1])
                centerHorizontally()
            })
        }
        spaceSwipeMoveCursor.registerOnChangeListener(spaceSwipeChangeListener)
    }

    private fun createKeyView(def: KeyDef): KeyView {
        return when (def.appearance) {
            is KeyDef.Appearance.AltText -> AltTextKeyView(context, theme, def.appearance)
            is KeyDef.Appearance.ImageText -> ImageTextKeyView(context, theme, def.appearance)
            is KeyDef.Appearance.Text -> TextKeyView(context, theme, def.appearance)
            is KeyDef.Appearance.Image -> ImageKeyView(context, theme, def.appearance)
        }.apply {
            onCancelListener = { view ->
                onPopupAction(PopupAction.DismissAction(view.id))
            }
            soundEffect = when (def) {
                is SpaceKey -> InputFeedbacks.SoundEffect.SpaceBar
                is MiniSpaceKey -> InputFeedbacks.SoundEffect.SpaceBar
                is BackspaceKey -> InputFeedbacks.SoundEffect.Delete
                is ReturnKey -> InputFeedbacks.SoundEffect.Return
                else -> InputFeedbacks.SoundEffect.Standard
            }
            if (def is SpaceKey) {
                spaceKeys.add(this)
                swipeEnabled = spaceSwipeMoveCursor.getValue()
                swipeRepeatEnabled = true
                swipeThresholdX = selectionSwipeThreshold
                swipeThresholdY = selectionSwipeThreshold
                var downX = 0f
                var downY = 0f
                var swipeAxis: SwipeAxis? = null
                onGestureListener = OnGestureListener { view, event ->
                    when (event.type) {
                        GestureType.Down -> {
                            downX = event.x
                            downY = event.y
                            swipeAxis = null
                            false
                        }
                        GestureType.Move -> {
                            if (event.countX == 0 && event.countY == 0) return@OnGestureListener false
                            // Lock to the dominant axis on the first step, even if the swipe later bends.
                            if (swipeAxis == null) {
                                val dx = (event.x - downX).absoluteValue
                                val dy = (event.y - downY).absoluteValue
                                swipeAxis = if (dx >= dy) SwipeAxis.X else SwipeAxis.Y
                            }
                            val horizontal = swipeAxis == SwipeAxis.X
                            val count = if (horizontal) event.countX else event.countY
                            if (count == 0) return@OnGestureListener false
                            val sym = when {
                                horizontal && count > 0 -> FcitxKeyMapping.FcitxKey_Right
                                horizontal -> FcitxKeyMapping.FcitxKey_Left
                                count > 0 -> FcitxKeyMapping.FcitxKey_Down
                                else -> FcitxKeyMapping.FcitxKey_Up
                            }
                            val action = KeyAction.SymAction(KeySym(sym), KeyStates.Virtual)
                            repeat(count.absoluteValue) {
                                onAction(action)
                                if (hapticOnRepeat) InputFeedbacks.hapticFeedback(view)
                            }
                            true
                        }
                        GestureType.Up -> false
                    }
                }
            } else if (def is BackspaceKey) {
                swipeEnabled = true
                swipeRepeatEnabled = true
                swipeThresholdX = selectionSwipeThreshold
                swipeThresholdY = disabledSwipeThreshold
                onGestureListener = OnGestureListener { view, event ->
                    when (event.type) {
                        GestureType.Move -> {
                            val count = event.countX
                            if (count != 0) {
                                onAction(KeyAction.MoveSelectionAction(count))
                                if (hapticOnRepeat) InputFeedbacks.hapticFeedback(view)
                                true
                            } else false
                        }
                        GestureType.Up -> {
                            onAction(KeyAction.DeleteSelectionAction(event.totalX))
                            false
                        }
                        else -> false
                    }
                }
            }
            def.behaviors.forEach {
                when (it) {
                    is KeyDef.Behavior.Press -> {
                        setOnClickListener { _ ->
                            onAction(it.action)
                        }
                    }
                    is KeyDef.Behavior.LongPress -> {
                        setOnLongClickListener { _ ->
                            onAction(it.action)
                            true
                        }
                    }
                    is KeyDef.Behavior.Repeat -> {
                        repeatEnabled = true
                        onRepeatListener = { view ->
                            onAction(it.action)
                            if (hapticOnRepeat) InputFeedbacks.hapticFeedback(view)
                        }
                    }
                    is KeyDef.Behavior.Swipe -> {
                        swipeEnabled = true
                        swipeThresholdX = disabledSwipeThreshold
                        swipeThresholdY = inputSwipeThreshold
                        val oldOnGestureListener = onGestureListener ?: OnGestureListener.Empty
                        onGestureListener = OnGestureListener { view, event ->
                            when (event.type) {
                                GestureType.Up -> {
                                    if (!event.consumed && swipeSymbolDirection.checkY(event.totalY)) {
                                        onAction(it.action)
                                        true
                                    } else {
                                        false
                                    }
                                }
                                else -> false
                            } || oldOnGestureListener.onGesture(view, event)
                        }
                    }
                    is KeyDef.Behavior.DoubleTap -> {
                        doubleTapEnabled = true
                        onDoubleTapListener = { _ ->
                            onAction(it.action)
                        }
                    }
                }
            }
            def.popup?.forEach {
                when (it) {
                    // TODO: gesture processing middleware
                    is KeyDef.Popup.Menu -> {
                        setOnLongClickListener { view ->
                            view as KeyView
                            onPopupAction(PopupAction.ShowMenuAction(view.id, it, view.bounds))
                            // do not consume this LongClick gesture
                            false
                        }
                        val oldOnGestureListener = onGestureListener ?: OnGestureListener.Empty
                        swipeEnabled = true
                        onGestureListener = OnGestureListener { view, event ->
                            view as KeyView
                            when (event.type) {
                                GestureType.Move -> {
                                    onPopupChangeFocus(view.id, event.x, event.y)
                                }
                                GestureType.Up -> {
                                    onPopupTrigger(view.id)
                                }
                                else -> false
                            } || oldOnGestureListener.onGesture(view, event)
                        }
                    }
                    is KeyDef.Popup.Keyboard -> {
                        setOnLongClickListener { view ->
                            view as KeyView
                            onPopupAction(PopupAction.ShowKeyboardAction(view.id, it, view.bounds))
                            // do not consume this LongClick gesture
                            false
                        }
                        val oldOnGestureListener = onGestureListener ?: OnGestureListener.Empty
                        swipeEnabled = true
                        onGestureListener = OnGestureListener { view, event ->
                            view as KeyView
                            when (event.type) {
                                GestureType.Move -> {
                                    onPopupChangeFocus(view.id, event.x, event.y)
                                }
                                GestureType.Up -> {
                                    onPopupTrigger(view.id)
                                }
                                else -> false
                            } || oldOnGestureListener.onGesture(view, event)
                        }
                    }
                    is KeyDef.Popup.AltPreview -> {
                        val oldOnGestureListener = onGestureListener ?: OnGestureListener.Empty
                        onGestureListener = OnGestureListener { view, event ->
                            view as KeyView
                            if (popupOnKeyPress) {
                                when (event.type) {
                                    GestureType.Down -> onPopupAction(
                                        PopupAction.PreviewAction(view.id, it.content, view.bounds)
                                    )
                                    GestureType.Move -> {
                                        val triggered = swipeSymbolDirection.checkY(event.totalY)
                                        val text = if (triggered) it.alternative else it.content
                                        onPopupAction(
                                            PopupAction.PreviewUpdateAction(view.id, text)
                                        )
                                    }
                                    GestureType.Up -> {
                                        onPopupAction(PopupAction.DismissAction(view.id))
                                    }
                                }
                            }
                            // never consume gesture in preview popup
                            oldOnGestureListener.onGesture(view, event)
                        }
                    }
                    is KeyDef.Popup.Preview -> {
                        val oldOnGestureListener = onGestureListener ?: OnGestureListener.Empty
                        onGestureListener = OnGestureListener { view, event ->
                            view as KeyView
                            if (popupOnKeyPress) {
                                when (event.type) {
                                    GestureType.Down -> onPopupAction(
                                        PopupAction.PreviewAction(view.id, it.content, view.bounds)
                                    )
                                    GestureType.Up -> {
                                        onPopupAction(PopupAction.DismissAction(view.id))
                                    }
                                    else -> {}
                                }
                            }
                            // never consume gesture in preview popup
                            oldOnGestureListener.onGesture(view, event)
                        }
                    }
                }
            }
        }
    }

    private class TouchTarget(val view: KeyView, val hitRect: Rect)

    private val swipeInputTracker = SwipeInputTracker(
        turnWindowPx = dp(24f),
        turnMinSegmentPx = dp(8f),
        pauseMovementPx = dp(2f)
    )
    private val swipePathSampleStep = dp(8f).coerceAtLeast(1f)
    private val swipeTimeoutMs = 1500L
    private var swipePointerId = MotionEvent.INVALID_POINTER_ID
    private var swipeStartKey: KeyView? = null
    private var swipeLastX = Float.NaN
    private var swipeLastY = Float.NaN
    private var swipeLastTime = 0L
    private var swipeStartX = 0f
    private var swipeStartY = 0f
    private var swipeStartedAt = 0L
    private var swipeDeclined = false
    private var swipeClaimed = false
    private var interceptedSwipeEvent = false
    private var dispatchingSwipeCancel = false
    private var scheduledSwipePauseMs: Long? = null
    private val swipePauseCheck = Runnable { claimTimedSwipePause() }

    /**
     * HashMap of [PointerId (Int)][MotionEvent.getPointerId] to [TouchTarget]
     * for custom touch event dispatching
     */
    private val touchTargets = hashMapOf<Int, TouchTarget>()

    private fun releaseAllTouchTargets() {
        touchTargets.forEach {
            val keyView = it.value.view
            keyView.cancelGestures()
            onPopupAction(PopupAction.DismissAction(keyView.id))
        }
        touchTargets.clear()
    }

    private fun findTouchTarget(x: Float, y: Float): TouchTarget? {
        val x0 = x.roundToInt()
        val y0 = y.roundToInt()
        val rowHitRect = Rect()
        val row = keyRows.find {
            it.getHitRect(rowHitRect)
            rowHitRect.contains(x0, y0)
        } ?: return null
        val x1 = x0 - rowHitRect.left
        val y1 = y0 - rowHitRect.top
        val keyHitRect = Rect()
        val key = row.children.filterIsInstance<KeyView>().find {
            it.getHitRect(keyHitRect)
            keyHitRect.contains(x1, y1)
        } ?: return null
        keyHitRect.offset(rowHitRect.left, rowHitRect.top)
        return TouchTarget(key, keyHitRect)
    }

    private fun findTouchTarget(event: MotionEvent, pointerIndex: Int): TouchTarget? {
        return findTouchTarget(event.getX(pointerIndex), event.getY(pointerIndex))
    }

    private fun letterAt(x: Float, y: Float): Char? {
        val text = findTouchTarget(x, y)?.view?.def as? KeyDef.Appearance.AltText
            ?: return null
        return text.displayText.singleOrNull()?.takeIf { it.isLetter() }?.lowercaseChar()
    }

    private fun appendSwipePath(
        x: Float,
        y: Float,
        timeMs: Long,
        finish: Boolean = false,
        symbolCandidate: Boolean = false
    ): Boolean {
        if (swipeLastX.isNaN() || swipeLastY.isNaN()) return false
        val dx = x - swipeLastX
        val dy = y - swipeLastY
        val distance = kotlin.math.sqrt(dx * dx + dy * dy)
        val steps = (distance / swipePathSampleStep).toInt().coerceAtLeast(1)
        for (step in 1 until steps) {
            val fraction = step.toFloat() / steps
            val sampleX = swipeLastX + dx * fraction
            val sampleY = swipeLastY + dy * fraction
            swipeInputTracker.addPathSample(
                SwipeInputSample(
                    sampleX,
                    sampleY,
                    swipeLastTime + ((timeMs - swipeLastTime) * fraction).toLong(),
                    letterAt(sampleX, sampleY)
                )
            )
        }
        val sample = SwipeInputSample(x, y, timeMs, letterAt(x, y))
        val shouldClaim = if (finish) {
            swipeInputTracker.complete(sample, requirePause = symbolCandidate)
        } else {
            // Defer vertical candidates to the dwell timer or release check.
            swipeInputTracker.add(sample, confirmPause = !symbolCandidate)
            swipeInputTracker.isActive && !symbolCandidate
        }
        swipeLastX = x
        swipeLastY = y
        swipeLastTime = timeMs
        return shouldClaim
    }

    private fun isVerticalSymbolCandidate(x: Float, y: Float): Boolean {
        val key = swipeStartKey ?: return false
        if (swipeSymbolDirection == SwipeSymbolDirection.Disabled || !key.swipeEnabled) return false
        val dx = x - swipeStartX
        val dy = y - swipeStartY
        val directionMatches = when (swipeSymbolDirection) {
            SwipeSymbolDirection.Up -> dy < 0f
            SwipeSymbolDirection.Down -> dy > 0f
            SwipeSymbolDirection.Disabled -> false
        }
        return directionMatches && dy.absoluteValue > 0f &&
                dx.absoluteValue <= dy.absoluteValue * 0.5f
    }

    private fun swipeExpired(nowMs: Long = SystemClock.uptimeMillis()): Boolean {
        val elapsedMs = nowMs - swipeStartedAt
        return elapsedMs >= swipeTimeoutMs ||
                swipeStartKey?.hasDispatchedLongPress == true ||
                (elapsedMs >= CustomGestureView.longPressDelay.toLong() &&
                        !swipeInputTracker.hasCrossedDifferentKey)
    }

    private fun scheduleSwipePause() {
        val deadline = swipeInputTracker.pauseDeadlineMs
        if (deadline == scheduledSwipePauseMs) return
        cancelSwipePause()
        if (deadline != null && deadline - swipeStartedAt < swipeTimeoutMs) {
            val delayMs = (deadline - SystemClock.uptimeMillis()).coerceAtLeast(0L)
            if (postDelayed(swipePauseCheck, delayMs)) scheduledSwipePauseMs = deadline
        }
    }

    private fun cancelSwipePause() {
        if (scheduledSwipePauseMs == null) return
        removeCallbacks(swipePauseCheck)
        scheduledSwipePauseMs = null
    }

    private fun claimTimedSwipePause() {
        val deadline = scheduledSwipePauseMs ?: return
        scheduledSwipePauseMs = null
        if (!isAttachedToWindow || vivoKeypressWorkaround || swipeDeclined || swipeClaimed ||
            swipePointerId == MotionEvent.INVALID_POINTER_ID
        ) return

        val nowMs = SystemClock.uptimeMillis()
        if (swipeExpired(nowMs)) {
            declineSwipe()
            return
        }
        if (nowMs < deadline) {
            scheduleSwipePause()
            return
        }
        if (!swipeInputTracker.confirmDwell(nowMs)) return

        // Clear the ViewGroup's child touch target so UP cannot also emit a symbol.
        val cancel = MotionEvent.obtain(
            swipeStartedAt, nowMs, MotionEvent.ACTION_CANCEL, swipeLastX, swipeLastY, 0
        )
        dispatchingSwipeCancel = true
        try {
            super.dispatchTouchEvent(cancel)
        } finally {
            dispatchingSwipeCancel = false
            cancel.recycle()
        }
        claimSwipe()
    }

    private fun resetSwipeState() {
        cancelSwipePause()
        swipeInputTracker.reset()
        swipePointerId = MotionEvent.INVALID_POINTER_ID
        swipeStartKey = null
        swipeLastX = Float.NaN
        swipeLastY = Float.NaN
        swipeLastTime = 0L
        swipeStartedAt = 0L
        swipeDeclined = false
        swipeClaimed = false
        interceptedSwipeEvent = false
    }

    private fun declineSwipe() {
        cancelSwipePause()
        swipeInputTracker.reset()
        swipeDeclined = true
        swipeClaimed = false
        interceptedSwipeEvent = false
    }

    private fun sendPendingSwipeLetters() {
        val letters = swipeInputTracker.takeUndelivered()
        if (letters.isEmpty()) return
        Timber.d(
            "Swipe input letters=%s reason=%s turns=%d elapsedMs=%d",
            letters,
            swipeInputTracker.activationReason ?: "end",
            swipeInputTracker.turns,
            SystemClock.uptimeMillis() - swipeStartedAt
        )
        letters.forEach { onAction(KeyAction.FcitxKeyAction(it.toString())) }
    }

    private fun claimSwipe() {
        if (!swipeClaimed) {
            cancelSwipePause()
            swipeClaimed = true
            sendPendingSwipeLetters()
        }
    }

    private fun dispatchMotionEventToTarget(
        event: MotionEvent,
        action: Int,
        pointerIndex: Int,
        target: TouchTarget
    ) {
        val childX = event.getX(pointerIndex) - target.hitRect.left
        val childY = event.getY(pointerIndex) - target.hitRect.top
        val e = MotionEvent.obtain(
            event.downTime, event.eventTime, action,
            childX, childY, event.getPressure(pointerIndex), event.getSize(pointerIndex),
            event.metaState, event.xPrecision, event.yPrecision,
            event.deviceId, event.edgeFlags
        )
        target.view.dispatchTouchEvent(e)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (dispatchingSwipeCancel) return false
        // Keep the custom dispatch path for devices that need the Vivo workaround.
        if (vivoKeypressWorkaround) {
            return ev.actionMasked == MotionEvent.ACTION_DOWN
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resetSwipeState()
                val key = letterAt(ev.x, ev.y)
                if (key == null) {
                    swipeDeclined = true
                    return false
                }
                swipePointerId = ev.getPointerId(0)
                swipeStartKey = findTouchTarget(ev, 0)?.view
                swipeLastX = ev.x
                swipeLastY = ev.y
                swipeStartX = ev.x
                swipeStartY = ev.y
                swipeLastTime = ev.eventTime
                swipeStartedAt = ev.downTime
                swipeInputTracker.start(SwipeInputSample(ev.x, ev.y, ev.eventTime, key))
            }
            MotionEvent.ACTION_MOVE -> {
                if (swipeDeclined) return false
                if (swipeExpired()) {
                    declineSwipe()
                    return false
                }
                val index = ev.findPointerIndex(swipePointerId)
                if (ev.pointerCount != 1 || index < 0) {
                    declineSwipe()
                    return false
                }
                val x = ev.getX(index)
                val y = ev.getY(index)
                val symbolCandidate = isVerticalSymbolCandidate(x, y)
                if (appendSwipePath(x, y, ev.eventTime, symbolCandidate = symbolCandidate)) {
                    claimSwipe()
                    interceptedSwipeEvent = true
                    return true
                }
                scheduleSwipePause()
            }
            MotionEvent.ACTION_POINTER_DOWN,
            MotionEvent.ACTION_POINTER_UP -> {
                if (!swipeClaimed) declineSwipe()
                return swipeClaimed
            }
            MotionEvent.ACTION_UP -> {
                if (swipeDeclined || swipeExpired()) {
                    resetSwipeState()
                    return false
                }
                val index = ev.findPointerIndex(swipePointerId)
                if (index < 0) {
                    resetSwipeState()
                    return false
                }
                val x = ev.getX(index)
                val y = ev.getY(index)
                val symbolCandidate = isVerticalSymbolCandidate(x, y)
                if (appendSwipePath(x, y, ev.eventTime, finish = true, symbolCandidate = symbolCandidate)) {
                    claimSwipe()
                    interceptedSwipeEvent = true
                    return true
                }
                val dy = y - swipeStartY
                if (symbolCandidate && swipeSymbolDirection.checkY((dy / inputSwipeThreshold).toInt())) {
                    Timber.d("Swipe declined: symbol direction dx=%.1f dy=%.1f", x - swipeStartX, dy)
                } else {
                    Timber.d(
                        "Swipe not claimed samples=%d turns=%d letters=%s",
                        swipeInputTracker.sampleCount,
                        swipeInputTracker.turns,
                        swipeInputTracker.recognizedSequence
                    )
                }
                resetSwipeState()
                return false
            }
            MotionEvent.ACTION_CANCEL -> resetSwipeState()
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!vivoKeypressWorkaround && swipeClaimed) {
            if (interceptedSwipeEvent) {
                interceptedSwipeEvent = false
                if (event.actionMasked == MotionEvent.ACTION_UP) resetSwipeState()
                return true
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    val index = event.findPointerIndex(swipePointerId)
                    if (event.pointerCount != 1 || index < 0) {
                        resetSwipeState()
                    } else {
                        appendSwipePath(event.getX(index), event.getY(index), event.eventTime)
                        sendPendingSwipeLetters()
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    val index = event.findPointerIndex(swipePointerId)
                    if (index >= 0) {
                        appendSwipePath(
                            event.getX(index),
                            event.getY(index),
                            event.eventTime,
                            finish = true
                        )
                        sendPendingSwipeLetters()
                    }
                    resetSwipeState()
                    return true
                }
                MotionEvent.ACTION_CANCEL,
                MotionEvent.ACTION_POINTER_DOWN,
                MotionEvent.ACTION_POINTER_UP -> {
                    resetSwipeState()
                    return true
                }
            }
        }
        if (vivoKeypressWorkaround) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    releaseAllTouchTargets()
                    val pid = event.getPointerId(0)
                    val target = findTouchTarget(event, 0) ?: return false
                    touchTargets[pid] = target
                    dispatchMotionEventToTarget(event, MotionEvent.ACTION_DOWN, 0, target)
                    return true
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    val i = event.actionIndex
                    val pid = event.getPointerId(i)
                    val target = findTouchTarget(event, i) ?: return true
                    touchTargets[pid] = target
                    dispatchMotionEventToTarget(event, MotionEvent.ACTION_DOWN, i, target)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    for (i in 0 until event.pointerCount) {
                        val pid = event.getPointerId(i)
                        val target = touchTargets[pid] ?: continue
                        dispatchMotionEventToTarget(event, MotionEvent.ACTION_MOVE, i, target)
                    }
                    return true
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    val i = event.actionIndex
                    val pid = event.getPointerId(i)
                    val target = touchTargets[pid] ?: return true
                    dispatchMotionEventToTarget(event, MotionEvent.ACTION_UP, i, target)
                    touchTargets.remove(pid)
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    val pid = event.getPointerId(0)
                    val target = touchTargets[pid]
                    if (target == null) {
                        releaseAllTouchTargets()
                        return true
                    }
                    dispatchMotionEventToTarget(event, MotionEvent.ACTION_UP, 0, target)
                    touchTargets.remove(pid)
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    releaseAllTouchTargets()
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }

    @CallSuper
    protected open fun onAction(
        action: KeyAction,
        source: KeyActionListener.Source = KeyActionListener.Source.Keyboard
    ) {
        keyActionListener?.onKeyAction(action, source)
    }

    @CallSuper
    protected open fun onPopupAction(action: PopupAction) {
        popupActionListener?.onPopupAction(action)
    }

    private fun onPopupChangeFocus(viewId: Int, x: Float, y: Float): Boolean {
        val changeFocusAction = PopupAction.ChangeFocusAction(viewId, x, y)
        popupActionListener?.onPopupAction(changeFocusAction)
        return changeFocusAction.outResult
    }

    private fun onPopupTrigger(viewId: Int): Boolean {
        val triggerAction = PopupAction.TriggerAction(viewId)
        // ask popup keyboard whether there's a pending KeyAction
        onPopupAction(triggerAction)
        val action = triggerAction.outAction ?: return false
        onAction(action, KeyActionListener.Source.Popup)
        onPopupAction(PopupAction.DismissAction(viewId))
        return true
    }

    open fun onAttach() {
        // do nothing by default
    }

    open fun onReturnDrawableUpdate(@DrawableRes returnDrawable: Int) {
        // do nothing by default
    }

    open fun onPunctuationUpdate(mapping: Map<String, String>) {
        // do nothing by default
    }

    open fun onInputMethodUpdate(ime: InputMethodEntry) {
        // do nothing by default
    }

    override fun onDetachedFromWindow() {
        resetSwipeState()
        super.onDetachedFromWindow()
    }

    open fun onDetach() {
        releaseAllTouchTargets()
        resetSwipeState()
    }

}
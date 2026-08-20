/*
 * Copyright (C) 2024 Kevin Buzeau
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package com.buzbuz.smartautoclicker.core.processing.data.processor

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent as AndroidIntent
import android.graphics.Path
import android.graphics.Point
import android.util.Log

import com.buzbuz.smartautoclicker.core.base.workarounds.UnblockGestureScheduler
import com.buzbuz.smartautoclicker.core.base.workarounds.buildUnblockGesture
import com.buzbuz.smartautoclicker.core.common.actions.AndroidActionExecutor
import com.buzbuz.smartautoclicker.core.common.actions.degradation.DegradationKind
import com.buzbuz.smartautoclicker.core.common.actions.degradation.DegradationReporter
import com.buzbuz.smartautoclicker.core.base.extensions.nextIntInOffset
import com.buzbuz.smartautoclicker.core.common.actions.gesture.GesturePointSink
import com.buzbuz.smartautoclicker.core.common.actions.gesture.bounce
import com.buzbuz.smartautoclicker.core.common.actions.gesture.curve
import com.buzbuz.smartautoclicker.core.common.actions.gesture.line
import com.buzbuz.smartautoclicker.core.common.actions.gesture.moveTo
import com.buzbuz.smartautoclicker.core.common.actions.gesture.zigzag
import com.buzbuz.smartautoclicker.core.common.actions.gesture.ParallelGestureBatch
import com.buzbuz.smartautoclicker.core.common.actions.gesture.ParallelGestureBatchBuilder
import com.buzbuz.smartautoclicker.core.common.actions.model.ActionNotificationRequest
import com.buzbuz.smartautoclicker.core.common.actions.text.findCounterReferences
import com.buzbuz.smartautoclicker.core.common.actions.text.replaceCounterReferences
import com.buzbuz.smartautoclicker.core.common.actions.utils.getPauseDurationMs
import com.buzbuz.smartautoclicker.core.domain.model.CounterOperationValue
import com.buzbuz.smartautoclicker.core.domain.model.OR
import com.buzbuz.smartautoclicker.core.domain.model.action.Action
import com.buzbuz.smartautoclicker.core.domain.model.action.Intent
import com.buzbuz.smartautoclicker.core.domain.model.action.Click
import com.buzbuz.smartautoclicker.core.domain.model.action.GestureMode
import com.buzbuz.smartautoclicker.core.domain.model.action.Pause
import com.buzbuz.smartautoclicker.core.domain.model.action.Swipe
import com.buzbuz.smartautoclicker.core.domain.model.action.ToggleEvent
import com.buzbuz.smartautoclicker.core.domain.model.action.ChangeCounter
import com.buzbuz.smartautoclicker.core.domain.model.action.Notification
import com.buzbuz.smartautoclicker.core.domain.model.action.RandomZone
import com.buzbuz.smartautoclicker.core.domain.model.action.SetText
import com.buzbuz.smartautoclicker.core.domain.model.action.SystemAction
import com.buzbuz.smartautoclicker.core.domain.model.action.intent.putDomainExtra
import com.buzbuz.smartautoclicker.core.domain.model.event.Event
import com.buzbuz.smartautoclicker.core.domain.model.event.ImageEvent
import com.buzbuz.smartautoclicker.core.processing.data.processor.state.ProcessingState
import com.buzbuz.smartautoclicker.core.processing.domain.SmartProcessingListener

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random
import kotlin.random.asKotlinRandom

/**
 * Execute the actions of an event.
 *
 * @param androidExecutor the executor for the actions requiring an interaction with Android.
 * @param processingState the state of the current processing (counters, enabled events...).
 * @param randomize true to randomize the actions values a bit (positions, timers...), false to be precise.
 * @param progressListener notified of the pixels each gesture is enqueued for injection at. Null unless the live
 *                         debugging UI is up, which is what keeps the reporting free: no sink is allocated and no
 *                         coordinates are collected. A report-only run passes null here even though it has a listener.
 */
internal class ActionExecutor(
    private val androidExecutor: AndroidActionExecutor,
    private val processingState: ProcessingState,
    randomize: Boolean,
    unblockWorkaroundEnabled: Boolean = false,
    private val degradationReporter: DegradationReporter? = null,
    private val progressListener: SmartProcessingListener? = null,
) {

    init { androidExecutor.resetState() }

    /*
     * Backed by java.util.Random rather than the Kotlin default, which keeps its
     * state in a plain field. A background lane and the ordered loop now draw from
     * these at the same time, and two threads sharing an unsynchronised generator
     * do not crash: they return correlated values. That would show up as injected
     * positions clustering in a way a hand never does, which is the one thing the
     * randomisation exists to avoid.
     */
    private val random: Random? =
        if (randomize) java.util.Random(System.currentTimeMillis()).asKotlinRandom() else null

    private val zoneRandom: Random = java.util.Random(System.currentTimeMillis()).asKotlinRandom()

    /**
     * Draws which of an event's interchangeable actions runs.
     *
     * Always present, never gated on [randomize]: that flag asks for values to be jittered around what the user
     * asked for, while a group is the user asking for the choice itself. Silently running both alternatives because
     * a randomisation setting is off is not a smaller version of the feature, it is the opposite of it.
     */
    private val randomActionPicker: RandomActionPicker = RandomActionPicker()

    /**
     * Serializes injection between the ordered event loop and the background lanes.
     *
     * The strokes of a batch are numbered from zero, so two batches in flight at
     * once would claim the same contact slots and quietly lose strokes. Held
     * contacts live on slots of their own and are not covered by this.
     */
    private val batchLock: Mutex = Mutex()

    private val unblockGestureScheduler: UnblockGestureScheduler? =
        if (unblockWorkaroundEnabled) UnblockGestureScheduler()
        else null


    suspend fun onScenarioLoopFinished() {
        if (unblockGestureScheduler?.shouldTrigger() == true) {
            withContext(Dispatchers.Main) {
                Log.i(TAG, "Injecting unblock gesture")
                androidExecutor.dispatchGesture(
                    GestureDescription.Builder().buildUnblockGesture()
                )
            }
        }
    }

    suspend fun executeActions(event: Event, results: ConditionsResults? = null) {
        val gestureBatchBuilder = ParallelGestureBatchBuilder(random)

        randomActionPicker.pick(event.actions).forEach { action ->
            when (action) {
                is Click -> enqueueClick(event, action, results, gestureBatchBuilder)
                is Swipe -> enqueueSwipe(event, action, results, gestureBatchBuilder)
                is Pause -> {
                    flushGestureBatch(gestureBatchBuilder)
                    executePause(action)
                }
                is Intent -> {
                    flushGestureBatch(gestureBatchBuilder)
                    executeIntent(action)
                }
                is ToggleEvent -> {
                    flushGestureBatch(gestureBatchBuilder)
                    executeToggleEvent(action)
                }
                is ChangeCounter -> {
                    flushGestureBatch(gestureBatchBuilder)
                    executeChangeCounter(action)
                }
                is Notification -> {
                    flushGestureBatch(gestureBatchBuilder)
                    executeNotification(event, action)
                }
                is SystemAction -> {
                    flushGestureBatch(gestureBatchBuilder)
                    executeSystemAction(action)
                }
                is SetText -> {
                    flushGestureBatch(gestureBatchBuilder)
                    executeSetText(action)
                }
            }
        }

        flushGestureBatch(gestureBatchBuilder)
    }

    private suspend fun enqueueClick(
        event: Event,
        click: Click,
        results: ConditionsResults?,
        gestureBatchBuilder: ParallelGestureBatchBuilder,
    ) {
        val pointSink = newPointSink()

        val clickPath = when (click.positionType) {
            Click.PositionType.USER_SELECTED -> {
                val zone = click.clickZone
                val pos = if (zone != null) {
                    zone.randomPoint(zoneRandom)
                } else {
                    click.position
                }
                logResolvedTarget("Click", click.name, click.trackIndex, zone, pos)
                pos?.let { position -> Path().apply { moveTo(position, null, pointSink) } }
            }

            Click.PositionType.ON_DETECTED_CONDITION ->
                getOnConditionClickPath(event, click, results, pointSink)
        } ?: return

        reportInjectedPoints(event, click, pointSink)

        val pressDurationMs = click.pressDuration ?: fallbackDurationFor(click.name, click.gestureMode)
        while (!gestureBatchBuilder.addGesture(click.trackIndex, clickPath, pressDurationMs)) {
            flushGestureBatch(gestureBatchBuilder)
        }
    }

    /**
     * Where a click would land right now, or null when it has no target on this
     * frame. Shared with the background lanes, which press a contact at that point
     * instead of building a gesture around it.
     */
    fun resolveClickPoint(event: Event, click: Click, results: ConditionsResults?): Point? =
        when (click.positionType) {
            Click.PositionType.USER_SELECTED -> click.clickZone?.randomPoint(zoneRandom) ?: click.position
            Click.PositionType.ON_DETECTED_CONDITION -> getOnConditionResult(event, click, results)?.position
        }

    /** Hold the contact of a background lane on [slot], at the point [click] resolves to. */
    suspend fun holdClick(slot: Int, event: Event, click: Click, results: ConditionsResults?): Boolean {
        val point = resolveClickPoint(event, click, results) ?: return false
        return androidExecutor.holdStart(slot, point.x, point.y)
    }

    /**
     * Hold the contact of a background lane on [slot], pressing where [swipe] starts and travelling to where it ends.
     *
     * The contact stays down at the destination instead of being lifted, which is the only shape that works on a
     * floating on-screen joystick: such a control re-centers itself under the finger on press, so a contact held at a
     * single point reads as no direction at all, however far that point is from the middle. The direction is the
     * vector between where the press landed and where the contact is now, and it only exists while both are true.
     */
    suspend fun holdSwipe(slot: Int, swipe: Swipe): Boolean {
        val from = swipe.from
        val to = swipe.to
        if (from == null || to == null) {
            Log.w(TAG, "Swipe is invalid, can't hold")
            return false
        }

        if (!androidExecutor.holdStart(slot, from.x, from.y)) return false

        // Travelled, not teleported: holdMoveTo interpolates, and a joystick handed a jump is liable to read it as a
        // new press and re-center there rather than as a drag away from the middle.
        return androidExecutor.holdMoveTo(slot, to.x, to.y)
    }

    /**
     * Slots available for a held contact, bringing the injection path up if needed.
     *
     * Asking is what starts it: a lane that only ever holds never dispatches a
     * gesture, so nothing else would.
     */
    suspend fun holdSlots(): IntRange = androidExecutor.holdSlots()

    suspend fun keepHoldAlive(slot: Int): Boolean =
        androidExecutor.holdKeepAlive(slot)

    fun nextKeepAliveDelayMs(): Long = androidExecutor.nextKeepAliveDelayMs()

    suspend fun releaseHold(slot: Int): Boolean =
        androidExecutor.holdRelease(slot)

    /**
     * A sink to collect the pixels into, or null when nobody is watching.
     *
     * The null is the point: without the live UI up this allocates nothing and every helper down the path skips the
     * recording entirely.
     */
    private fun newPointSink(): GesturePointSink? =
        if (progressListener != null) mutableListOf() else null

    /**
     * Hand the collected pixels to the listener, keeping only the two that describe the gesture.
     *
     * A zigzag records seven points and a bounce three, but what is being answered is "where did it press" and, for a
     * swipe, "where did it let go" -- the vertices in between are the shape of the stroke, not its target.
     */
    private fun reportInjectedPoints(event: Event, action: Action, sink: GesturePointSink?) {
        val listener = progressListener ?: return
        if (sink.isNullOrEmpty()) return

        listener.onActionExecuted(
            event = event,
            action = action,
            points = if (sink.size <= 2) sink.toList() else listOf(sink.first(), sink.last()),
        )
    }

    private fun getOnConditionClickPath(
        event: Event,
        click: Click,
        results: ConditionsResults?,
        pointSink: GesturePointSink?,
    ): Path? {
        if (event !is ImageEvent) return null

        val result = getOnConditionResult(event, click, results)

        if (result == null) {
            Log.w(TAG, "Click is invalid, can't execute")
            return null
        }

        val baseOffsetX = click.clickOffset?.x ?: 0
        val baseOffsetY = click.clickOffset?.y ?: 0
        val actualOffsetX = click.clickOffsetRandomRange?.x
            ?.takeIf { range -> random != null && range > 0 }
            ?.let { range -> random!!.nextIntInOffset(baseOffsetX, range) }
            ?: baseOffsetX
        val actualOffsetY = click.clickOffsetRandomRange?.y
            ?.takeIf { range -> random != null && range > 0 }
            ?.let { range -> random!!.nextIntInOffset(baseOffsetY, range) }
            ?: baseOffsetY

        return Path().apply {
            moveTo(
                position = Point(
                    (result.position?.x ?: 0) + actualOffsetX,
                    (result.position?.y ?: 0) + actualOffsetY,
                ),
                random = random,
                sink = pointSink,
            )
        }
    }

    /**
     * Duration to use when an action reached the ordered loop without one.
     *
     * Only spam and hold have no duration, and neither can be honoured here: this
     * loop runs an action once and waits for it. Reaching this point means an
     * action was set to spam or hold on an Event that does not run in the
     * background, which the configuration screen should have prevented, so it is
     * logged loudly rather than papered over with a default nobody notices.
     */
    private fun fallbackDurationFor(name: String?, mode: GestureMode): Long {
        if (mode != GestureMode.SINGLE) {
            Log.w(
                TAG,
                "Action '$name' is set to $mode but its Event does not run in the background: " +
                        "running it as a single press. Enable 'Run in background' on the Event."
            )
            degradationReporter?.report(DegradationKind.MODE_NOT_HONOURED, "$name is $mode")
        }

        return DEFAULT_PRESS_DURATION_MS
    }

    private fun getOnConditionResult(event: Event, click: Click, results: ConditionsResults?) =
        if (event !is ImageEvent) null
        else when {
            event.conditionOperator == OR -> results?.getFirstImageDetectedResult()
            click.clickOnConditionId != null -> results?.getImageConditionResult(click.clickOnConditionId!!.databaseId)
            else -> null
        }

    /**
     * Execute the provided swipe.
     * @param swipe the swipe to be executed.
     */
    private suspend fun enqueueSwipe(
        event: Event,
        swipe: Swipe,
        results: ConditionsResults?,
        gestureBatchBuilder: ParallelGestureBatchBuilder,
    ) {
        val fromZone = swipe.fromZone
        val resolvedFrom = if (fromZone != null) {
            fromZone.randomPoint(zoneRandom)
        } else {
            swipe.from ?: return
        }

        val toZone = swipe.toZone
        val resolvedTo = when (swipe.toPositionType) {
            Swipe.PositionType.USER_SELECTED -> {
                if (toZone != null) {
                    toZone.randomPoint(zoneRandom)
                } else {
                    swipe.to ?: return
                }
            }
            Swipe.PositionType.ON_DETECTED_CONDITION -> getSwipeToFromCondition(event, swipe, results) ?: return
        }

        logResolvedTarget("Swipe from", swipe.name, swipe.trackIndex, fromZone, resolvedFrom)
        logResolvedTarget("Swipe to", swipe.name, swipe.trackIndex, toZone, resolvedTo)

        val hasZone = swipe.fromZone != null || swipe.toZone != null
        val pathRandom = if (hasZone) null else random

        val pointSink = newPointSink()
        val swipePath = Path().apply {
            when (swipe.swipeType) {
                Swipe.SwipeType.LINEAR -> line(resolvedFrom, resolvedTo, pathRandom, pointSink)
                Swipe.SwipeType.CURVE  -> curve(resolvedFrom, resolvedTo, pathRandom, pointSink)
                Swipe.SwipeType.ZIGZAG -> zigzag(resolvedFrom, resolvedTo, pathRandom, pointSink)
                Swipe.SwipeType.BOUNCE -> bounce(resolvedFrom, resolvedTo, pathRandom, pointSink)
            }
        }

        reportInjectedPoints(event, swipe, pointSink)

        val swipeDurationMs = swipe.swipeDuration ?: fallbackDurationFor(swipe.name, swipe.gestureMode)
        while (!gestureBatchBuilder.addGesture(swipe.trackIndex, swipePath, swipeDurationMs)) {
            flushGestureBatch(gestureBatchBuilder)
        }
    }

    private fun getSwipeToFromCondition(event: Event, swipe: Swipe, results: ConditionsResults?): Point? {
        if (event !is ImageEvent) return null

        val result = when {
            event.conditionOperator == OR -> results?.getFirstImageDetectedResult()
            swipe.toConditionId != null -> results?.getImageConditionResult(swipe.toConditionId!!.databaseId)
            else -> null
        }

        return result?.position
    }

    private suspend fun flushGestureBatch(gestureBatchBuilder: ParallelGestureBatchBuilder) {
        val pendingGestureBatch = gestureBatchBuilder.build() ?: return
        batchLock.withLock { injectGestureBatch(pendingGestureBatch) }
    }

    private suspend fun injectGestureBatch(pendingGestureBatch: ParallelGestureBatch) {
        // Last line of defense: if the accessibility result never comes back, moving on is better
        // than staying suspended, which would hang whoever stops the detection.
        val dispatched = withTimeoutOrNull(pendingGestureBatch.gestureDurationMs + GESTURE_RESULT_GRACE_DELAY) {
            withContext(Dispatchers.Main) {
                androidExecutor.dispatchGesture(pendingGestureBatch.gesture)
            }
        }
        if (dispatched == null) Log.w(TAG, "Gesture result never came back, moving on")

        if (pendingGestureBatch.tailDelayMs > 0L) {
            delay(pendingGestureBatch.tailDelayMs)
        }
    }

    /**
     * Execute the provided pause.
     * @param pause the pause to be executed.
     */
    private suspend fun executePause(pause: Pause) {
        delay(pause.pauseDuration!!.getPauseDurationMs(random))
    }

    /**
     * Execute the provided intent.
     * @param intent the intent to be executed.
     */
    private suspend fun executeIntent(intent: Intent) {
        val androidIntent = AndroidIntent().apply {
            action = intent.intentAction!!
            flags = intent.flags!!

            intent.componentName?.let {
                component = intent.componentName
            }

            intent.extras?.forEach { putDomainExtra(it) }
        }

        if (intent.isBroadcast) {
            withContext(Dispatchers.Main) {
                androidExecutor.sendBroadcast(androidIntent)
            }
            delay(INTENT_BROADCAST_DELAY)
        } else {
            withContext(Dispatchers.Main) {
                androidExecutor.startActivity(androidIntent)
            }
            delay(INTENT_START_ACTIVITY_DELAY)
        }
    }

    /**
     * Execute the provided toggle event.
     * @param toggleEvent the toggleEvent to be executed.
     */
    private fun executeToggleEvent(toggleEvent: ToggleEvent) {
        if (toggleEvent.toggleAll) {
            when (toggleEvent.toggleAllType) {
                ToggleEvent.ToggleType.ENABLE -> processingState.enableAll()
                ToggleEvent.ToggleType.DISABLE -> processingState.disableAll()
                ToggleEvent.ToggleType.TOGGLE -> processingState.toggleAll()
                null -> Unit
            }

            return
        }

        toggleEvent.eventToggles.forEach { eventToggle ->
            when (eventToggle.toggleType) {
                ToggleEvent.ToggleType.ENABLE -> processingState.enableEvent(eventToggle.targetEventId!!.databaseId)
                ToggleEvent.ToggleType.DISABLE -> processingState.disableEvent(eventToggle.targetEventId!!.databaseId)
                ToggleEvent.ToggleType.TOGGLE -> processingState.toggleEvent(eventToggle.targetEventId!!.databaseId)
            }
        }
    }

    /**
     * Execute the provided change counter.
     * @param changeCounter the changeCounter action to be executed.
     */
    private fun executeChangeCounter(changeCounter: ChangeCounter) {
        val oldValue = processingState.getCounterValue(changeCounter.counterName) ?: return

        val operandValue = when (val operationValue = changeCounter.operationValue) {
            is CounterOperationValue.Counter -> processingState.getCounterValue(operationValue.value) ?: 0
            is CounterOperationValue.Number -> operationValue.value
        }

        processingState.setCounterValue(
            counterName = changeCounter.counterName,
            value = when (changeCounter.operation) {
                ChangeCounter.OperationType.ADD -> oldValue + operandValue
                ChangeCounter.OperationType.MINUS -> oldValue - operandValue
                ChangeCounter.OperationType.SET -> operandValue
            }
        )
    }

    private fun executeNotification(event: Event, notification: Notification) {
        val message = when (notification.messageType) {
            Notification.MessageType.TEXT -> notification.messageText
            Notification.MessageType.COUNTER_VALUE -> {
                val counterValue = processingState.getCounterValue(notification.messageCounterName) ?: return
                notification.messageCounterName + " = " + counterValue
            }
        }

        androidExecutor.postNotification(
            ActionNotificationRequest(
                actionId = notification.id.databaseId,
                title = notification.name ?: "Klick'r",
                message = message,
                eventId = event.id.databaseId,
                groupName = event.name,
                importance = notification.channelImportance,
            )
        )
    }

    private suspend fun executeSystemAction(action: SystemAction) {
        val globalAction = when (action.type) {
            SystemAction.Type.BACK -> AccessibilityService.GLOBAL_ACTION_BACK
            SystemAction.Type.HOME -> AccessibilityService.GLOBAL_ACTION_HOME
            SystemAction.Type.RECENT_APPS -> AccessibilityService.GLOBAL_ACTION_RECENTS
        }

        withContext(Dispatchers.Main) {
            androidExecutor.performGlobalAction(globalAction)
        }
    }

    private suspend fun executeSetText(action: SetText) {
        val counters = buildMap {
            action.text.findCounterReferences().forEach { counterName ->
                processingState.getCounterValue(counterName)?.let { counterValue ->
                    put(counterName, counterValue)
                }
            }
        }

        withContext(Dispatchers.Main) {
            androidExecutor.writeTextOnFocusedItem(
                text = action.text.replaceCounterReferences(counters),
                validate = action.validateInput,
            )
        }
    }
}

/**
 * Log which pixel a gesture ended up targeting, and on which track.
 *
 * With a zone, the point changes on every execution: this is the only way to confirm from outside
 * that the sampling is really happening, and where.
 */
private fun logResolvedTarget(kind: String, name: String?, trackIndex: Int, zone: RandomZone?, point: Point?) {
    // See the note in ParallelGestureBatchBuilder: one line per gesture is enough to
    // trigger chatty throttling, which then drops lines from the whole process.
    //   adb shell setprop log.tag.ActionExecutor VERBOSE
    if (!Log.isLoggable(TAG, Log.VERBOSE)) return

    if (point == null) {
        Log.v(TAG, "$kind '$name' track=$trackIndex -> no target, gesture skipped")
        return
    }

    if (zone == null) Log.v(TAG, "$kind '$name' track=$trackIndex fixed -> (${point.x}, ${point.y})")
    else Log.v(TAG, "$kind '$name' track=$trackIndex ${zone.describeForLog()} -> (${point.x}, ${point.y})")
}

private fun RandomZone.describeForLog(): String = when (this) {
    is RandomZone.Rectangle ->
        "rect[${bounds.left},${bounds.top}..${bounds.right},${bounds.bottom}]"
    is RandomZone.Ellipse ->
        "ellipse[${bounds.left},${bounds.top}..${bounds.right},${bounds.bottom}]"
    is RandomZone.Freeform ->
        "freeform[${vertices.size}pts in ${bounds.left},${bounds.top}..${bounds.right},${bounds.bottom}]"
}

/** Press duration for an action that carries none, see fallbackDurationFor. */
private const val DEFAULT_PRESS_DURATION_MS = 60L

/** Tag for logs. */
private const val TAG = "ActionExecutor"
/** Waiting delay after a start activity to avoid overflowing the system. */
private const val INTENT_START_ACTIVITY_DELAY = 1000L
/** Extra time waited for an accessibility gesture result, on top of the gesture duration. */
private const val GESTURE_RESULT_GRACE_DELAY = 2000L
/** Waiting delay after a broadcast to avoid overflowing the system. */
private const val INTENT_BROADCAST_DELAY = 100L

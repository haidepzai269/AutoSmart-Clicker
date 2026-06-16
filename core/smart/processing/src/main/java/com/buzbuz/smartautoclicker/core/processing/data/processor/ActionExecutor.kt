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
import com.buzbuz.smartautoclicker.core.base.extensions.nextIntInOffset
import com.buzbuz.smartautoclicker.core.common.actions.gesture.bounce
import com.buzbuz.smartautoclicker.core.common.actions.gesture.curve
import com.buzbuz.smartautoclicker.core.common.actions.gesture.line
import com.buzbuz.smartautoclicker.core.common.actions.gesture.moveTo
import com.buzbuz.smartautoclicker.core.common.actions.gesture.zigzag
import com.buzbuz.smartautoclicker.core.common.actions.gesture.ParallelGestureBatchBuilder
import com.buzbuz.smartautoclicker.core.common.actions.model.ActionNotificationRequest
import com.buzbuz.smartautoclicker.core.common.actions.text.findCounterReferences
import com.buzbuz.smartautoclicker.core.common.actions.text.replaceCounterReferences
import com.buzbuz.smartautoclicker.core.common.actions.utils.getPauseDurationMs
import com.buzbuz.smartautoclicker.core.domain.model.CounterOperationValue
import com.buzbuz.smartautoclicker.core.domain.model.OR
import com.buzbuz.smartautoclicker.core.domain.model.action.Intent
import com.buzbuz.smartautoclicker.core.domain.model.action.Click
import com.buzbuz.smartautoclicker.core.domain.model.action.Pause
import com.buzbuz.smartautoclicker.core.domain.model.action.Swipe
import com.buzbuz.smartautoclicker.core.domain.model.action.ToggleEvent
import com.buzbuz.smartautoclicker.core.domain.model.action.ChangeCounter
import com.buzbuz.smartautoclicker.core.domain.model.action.Notification
import com.buzbuz.smartautoclicker.core.domain.model.action.SetText
import com.buzbuz.smartautoclicker.core.domain.model.action.SystemAction
import com.buzbuz.smartautoclicker.core.domain.model.action.intent.putDomainExtra
import com.buzbuz.smartautoclicker.core.domain.model.event.Event
import com.buzbuz.smartautoclicker.core.domain.model.event.ImageEvent
import com.buzbuz.smartautoclicker.core.processing.data.processor.state.ProcessingState

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.random.Random

/**
 * Execute the actions of an event.
 *
 * @param androidExecutor the executor for the actions requiring an interaction with Android.
 * @param processingState the state of the current processing (counters, enabled events...).
 * @param randomize true to randomize the actions values a bit (positions, timers...), false to be precise.
 */
internal class ActionExecutor(
    private val androidExecutor: AndroidActionExecutor,
    private val processingState: ProcessingState,
    randomize: Boolean,
    unblockWorkaroundEnabled: Boolean = false,
) {

    init { androidExecutor.resetState() }

    private val random: Random? =
        if (randomize) Random(System.currentTimeMillis()) else null

    private val zoneRandom: Random = Random(System.currentTimeMillis())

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

        event.actions.forEach { action ->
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
        val clickPath = when (click.positionType) {
            Click.PositionType.USER_SELECTED -> {
                val zone = click.clickZone
                val pos = if (zone != null) {
                    zone.randomPoint(zoneRandom)
                } else {
                    click.position
                }
                pos?.let { position -> Path().apply { moveTo(position, null) } }
            }

            Click.PositionType.ON_DETECTED_CONDITION ->
                getOnConditionClickPath(event, click, results)
        } ?: return

        while (!gestureBatchBuilder.addGesture(click.trackIndex, clickPath, click.pressDuration!!)) {
            flushGestureBatch(gestureBatchBuilder)
        }
    }

    private fun getOnConditionClickPath(event: Event, click: Click, results: ConditionsResults?): Path? {
        if (event !is ImageEvent) return null

        val result = when {
            event.conditionOperator == OR -> results?.getFirstImageDetectedResult()
            click.clickOnConditionId != null -> results?.getImageConditionResult(click.clickOnConditionId!!.databaseId)
            else -> null
        }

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
            )
        }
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

        val hasZone = swipe.fromZone != null || swipe.toZone != null
        val pathRandom = if (hasZone) null else random

        val swipePath = Path().apply {
            when (swipe.swipeType) {
                Swipe.SwipeType.LINEAR -> line(resolvedFrom, resolvedTo, pathRandom)
                Swipe.SwipeType.CURVE  -> curve(resolvedFrom, resolvedTo, pathRandom)
                Swipe.SwipeType.ZIGZAG -> zigzag(resolvedFrom, resolvedTo, pathRandom)
                Swipe.SwipeType.BOUNCE -> bounce(resolvedFrom, resolvedTo, pathRandom)
            }
        }

        while (!gestureBatchBuilder.addGesture(swipe.trackIndex, swipePath, swipe.swipeDuration!!)) {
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

        withContext(Dispatchers.Main) {
            androidExecutor.dispatchGesture(pendingGestureBatch.gesture)
        }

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

/** Tag for logs. */
private const val TAG = "ActionExecutor"
/** Waiting delay after a start activity to avoid overflowing the system. */
private const val INTENT_START_ACTIVITY_DELAY = 1000L
/** Waiting delay after a broadcast to avoid overflowing the system. */
private const val INTENT_BROADCAST_DELAY = 100L

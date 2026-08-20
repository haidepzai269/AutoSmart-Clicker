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

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.annotation.VisibleForTesting

import com.buzbuz.smartautoclicker.core.common.actions.AndroidActionExecutor
import com.buzbuz.smartautoclicker.core.common.actions.degradation.DegradationReporter
import com.buzbuz.smartautoclicker.core.detection.ImageDetector
import com.buzbuz.smartautoclicker.core.domain.model.event.ImageEvent
import com.buzbuz.smartautoclicker.core.domain.model.event.TriggerEvent
import com.buzbuz.smartautoclicker.core.processing.data.processor.lane.BackgroundLane
import com.buzbuz.smartautoclicker.core.processing.data.ProcessingMetrics
import com.buzbuz.smartautoclicker.core.processing.data.processor.state.ProcessingState
import com.buzbuz.smartautoclicker.core.processing.data.scaling.ScalingManager
import com.buzbuz.smartautoclicker.core.processing.domain.EventType
import com.buzbuz.smartautoclicker.core.processing.domain.SmartProcessingListener

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.yield

/**
 * Process a screen image and tries to detect the list of [ImageEvent] on it.
 *
 * @param imageDetector the detector for images.
 * @param randomize true to randomize the actions values a bit to avoid being taken for a bot.
 * @param imageEvents the list of scenario events to be detected.
 * @param bitmapSupplier provides the conditions bitmaps.
 * @param androidExecutor execute the actions requiring an interaction with Android.
 * @param onStopRequested called when an end condition of the scenario have been reached or all events are disabled.
 * @param progressListener the object to notify for detection progress. Can be null if not required.
 * @param generateLiveEvents true when the live debugging UI is up and wants per-gesture coordinates. A report-only run
 *                           has a listener but no use for them, and collecting them anyway would cost a list per
 *                           gesture for a callback that returns immediately.
 */
internal class ScenarioProcessor(
    private val processingTag: String,
    private val imageDetector: ImageDetector,
    scalingManager: ScalingManager,
    randomize: Boolean,
    imageEvents: List<ImageEvent>,
    triggerEvents: List<TriggerEvent>,
    private val bitmapSupplier: suspend (String, Int, Int) -> Bitmap?,
    androidExecutor: AndroidActionExecutor,
    unblockWorkaroundEnabled: Boolean = false,
    degradationReporter: DegradationReporter? = null,
    private val onStopRequested: () -> Unit,
    private val progressListener: SmartProcessingListener?,
    generateLiveEvents: Boolean = false,
) {

    /** Handle the processing state of the scenario. */
    @VisibleForTesting internal val processingState: ProcessingState = ProcessingState(
        imageEvents = imageEvents,
        triggerEvents = triggerEvents,
        progressListener = progressListener,
    )
    /** Check conditions and tell if they are fulfilled. */
    private val conditionsVerifier = ConditionsVerifier(
        state = processingState,
        imageDetector = imageDetector,
        scalingManager = scalingManager,
        bitmapSupplier = bitmapSupplier,
        progressListener = progressListener,
    )
    /** Execute the detected event actions. */
    private val actionExecutor = ActionExecutor(
        androidExecutor = androidExecutor,
        processingState = processingState,
        randomize = randomize,
        unblockWorkaroundEnabled = unblockWorkaroundEnabled,
        degradationReporter = degradationReporter,
        // Only the live UI consumes injected coordinates, so only it pays for them.
        progressListener = progressListener?.takeIf { generateLiveEvents },
    )

    /**
     * Lanes outlive a single pass, so they need a scope of their own rather than the
     * one the frame is processed on. Supervised: one lane failing must not take the
     * others, nor the detection, down with it.
     */
    private val laneScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Holds back the events asked to answer at human speed. Costs the loop nothing: it is a deadline, not a wait. */
    private val reactionGate: ReactionGate = ReactionGate()

    /** Picks which of a set of interchangeable events gets to answer the situation they share. */
    private val randomGroupGate: RandomGroupGate = RandomGroupGate(
        imageEvents = imageEvents,
        isEventEnabled = processingState::isEventEnabled,
    )

    /**
     * Events running outside the ordered loop, each with its own place in the queue
     * for a contact slot.
     *
     * The place is fixed here, the slot itself is taken when the lane starts: the
     * backend that can hold a contact starts lazily, so asking it for slots while
     * building this list answers "none" and demotes every hold to a repeat.
     */
    private val backgroundLanes: List<BackgroundLane> = imageEvents
        .filter { event -> event.backgroundLane }
        .mapIndexed { index, event ->
            BackgroundLane(
                event = event,
                slotIndex = index,
                executor = actionExecutor,
                scope = laneScope,
            )
        }

    fun onScenarioStart(context: Context) {
        processingState.onProcessingStarted(context)
    }

    suspend fun onScenarioEnd() {
        reactionGate.reset()
        randomGroupGate.reset()

        // Cancelled as a group first: winding the lanes down one at a time makes the
        // user wait for each in turn, while the ones not reached yet keep injecting.
        laneScope.coroutineContext.cancelChildren()
        backgroundLanes.forEach { lane -> lane.onScenarioStopped() }
        laneScope.cancel()

        processingState.onProcessingStopped()
    }

    /**
     * Evaluate the background events and let their lanes decide what to do.
     *
     * Runs before the ordered pass and on every frame, so a `keepDetecting` break
     * earlier in the list can never leave a lane holding the screen on conditions
     * nobody looked at.
     */
    private suspend fun processBackgroundLanes() {
        backgroundLanes.forEach { lane ->
            val event = lane.event
            if (event.conditions.isEmpty()) return@forEach

            val enabled = processingState.isEventEnabled(event.id.databaseId)
            if (!enabled) {
                lane.onFrame(conditionFulfilled = false, eventEnabled = false, results = null)
                return@forEach
            }

            // Reported like any other event: a background lane is invisible to the
            // debug overlay otherwise, and an event that runs but never shows up
            // reads as an event that is not running at all.
            progressListener?.onEventProcessingStarted(event)
            val results = conditionsVerifier.verifyConditions(event.conditionOperator, event.conditions)
            val fulfilled = results.fulfilled == true
            progressListener?.onEventProcessingCompleted(event, fulfilled, results.getAllImageConditionsResults())

            lane.onFrame(fulfilled, eventEnabled = true, results = results)
            if (lane.isRunning) progressListener?.onEventActionsExecuted(event, results.getAllImageConditionsResults())
        }
    }

    /**
     * Find an event with the conditions fulfilled on the current image.
     *
     * @param screenFrame the bitmap containing the current screen display.
     *
     * @return the first Event with all conditions fulfilled, or null if none has been found.
     */
    suspend fun process(screenFrame: Bitmap) {
        // No more events enabled, there is nothing more to do. Stop the detection.
        if (processingState.areAllEventsDisabled()) {
            // Said out loud because from the outside this is indistinguishable from the
            // scenario stopping on its own for no reason: nothing was pressed, and the
            // toggle that disabled the last event was an action several frames earlier.
            Log.i(TAG, "Every event is disabled, stopping the detection")
            onStopRequested()
            return
        }

        // Handle all trigger events enabled during previous processing
        if (!processingState.areAllTriggerEventsDisabled()) {
            progressListener?.onEventsListProcessingStarted(EventType.Trigger)
            processTriggerEvents(processingState.getEnabledTriggerEvents())
            progressListener?.onEventsProcessingCompleted(EventType.Trigger)
        }

        // Reset any values that needs to be reset for each iteration
        // After the triggers to let them handle changes, before the image processing to start capturing values before
        processingState.clearIterationState()

        // Handle the image detection
        if (!processingState.areAllImageEventsDisabled()) {
            progressListener?.onEventsListProcessingStarted(EventType.Image)
            processImageEvents(screenFrame, processingState.getEnabledImageEvents())
            progressListener?.onEventsProcessingCompleted(EventType.Image)
        }

        // Loop is completed
        actionExecutor.onScenarioLoopFinished()

        return
    }

    private suspend fun processTriggerEvents(events: Collection<TriggerEvent>) {
        for (triggerEvent in events) {
            // Enabled state of the event might have changed during the loop
            if (!processingState.isEventEnabled(triggerEvent.id.databaseId)) continue

            // No conditions ? This should not happen, skip this event
            if (triggerEvent.conditions.isEmpty()) continue

            progressListener?.onEventProcessingStarted(triggerEvent)
            val results = conditionsVerifier.verifyConditions(
                operator = triggerEvent.conditionOperator,
                conditions = triggerEvent.conditions,
            )

            progressListener?.onEventProcessingCompleted(triggerEvent, results.fulfilled == true, results.getAllTriggerConditionsResults())
            if (results.fulfilled  == true) {
                val triggerActionsStartNs = System.nanoTime()
                ProcessingMetrics.onReaction(triggerActionsStartNs)
                actionExecutor.executeActions(triggerEvent, results)
                ProcessingMetrics.onActionsExecuted(System.nanoTime() - triggerActionsStartNs)
                progressListener?.onEventActionsExecuted(triggerEvent, results.getAllTriggerConditionsResults())
            }
        }
    }

    private suspend fun processImageEvents(screenFrame: Bitmap, events: Collection<ImageEvent>) {
        // Set the current screen image
        imageDetector.setScreenBitmap(screenFrame, processingTag)

        try {
            processBackgroundLanes()

            randomGroupGate.onPassStarted()
            /*
             * Whether the loop went all the way to the end of the list.
             *
             * It decides whether the group choices may be forgotten below. A pass cut short by `keepDetecting` did
             * not look at the events after the break, so their groups would look absent from the screen when they are
             * simply unread -- and forgetting a choice while the situation is still up is what lets the *other*
             * alternative fire on top of the one that already answered.
             */
            var passCompleted = true

            // Check all events
            for (imageEvent in events) {
                // A background event has already run above and is not part of the sequence.
                if (imageEvent.backgroundLane) continue
                // No conditions ? This should not happen, skip this event
                if (imageEvent.conditions.isEmpty()) continue

                progressListener?.onEventProcessingStarted(imageEvent)
                val results = conditionsVerifier.verifyConditions(
                    operator = imageEvent.conditionOperator,
                    conditions = imageEvent.conditions,
                )

                progressListener?.onEventProcessingCompleted(imageEvent, results.fulfilled == true, results.getAllImageConditionsResults())

                /*
                 * Asked before the reaction, so a losing alternative never starts a reaction it will not be allowed
                 * to finish. The group choice is sticky for as long as the situation lasts, so a loser stays a loser
                 * and the two of them cannot take turns clearing each other's deadline.
                 */
                val isChosenAlternative = randomGroupGate.canAct(
                    groupId = imageEvent.randomGroup,
                    eventId = imageEvent.id.databaseId,
                    fulfilled = results.fulfilled == true,
                )

                /*
                 * Asked here rather than merged into the condition above, so a fulfilled event that is still waiting
                 * out its reaction does not fall through to the keepDetecting break below and end the pass: the
                 * events after it must keep being looked at while it waits.
                 */
                val canAct = reactionGate.canAct(
                    eventId = imageEvent.id.databaseId,
                    fulfilled = isChosenAlternative,
                    humanReaction = imageEvent.humanReaction,
                )

                if (canAct) {
                    val imageActionsStartNs = System.nanoTime()
                    ProcessingMetrics.onReaction(imageActionsStartNs)
                    actionExecutor.executeActions(imageEvent, results)
                    ProcessingMetrics.onActionsExecuted(System.nanoTime() - imageActionsStartNs)
                    progressListener?.onEventActionsExecuted(imageEvent, results.getAllImageConditionsResults())

                    if (!imageEvent.keepDetecting) {
                        passCompleted = false
                        break
                    }
                }

                // Stop processing if requested
                yield()
            }

            if (passCompleted) randomGroupGate.onPassCompleted()
        } finally {
            // We are done processing this frame, release it
            imageDetector.releaseScreenBitmap(screenFrame)
        }
    }
}

private const val TAG = "ScenarioProcessor"

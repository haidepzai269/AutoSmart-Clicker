/*
 * Copyright (C) 2025 Kevin Buzeau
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
package com.buzbuz.smartautoclicker.core.smart.debugging.engine

import android.graphics.Point
import android.graphics.Rect

import com.buzbuz.smartautoclicker.core.base.di.Dispatcher
import com.buzbuz.smartautoclicker.core.base.di.HiltCoroutineDispatchers.IO
import com.buzbuz.smartautoclicker.core.domain.model.action.Action
import com.buzbuz.smartautoclicker.core.domain.model.event.Event
import com.buzbuz.smartautoclicker.core.domain.model.event.ImageEvent
import com.buzbuz.smartautoclicker.core.domain.model.event.TriggerEvent
import com.buzbuz.smartautoclicker.core.domain.model.scenario.Scenario
import com.buzbuz.smartautoclicker.core.processing.domain.EventType
import com.buzbuz.smartautoclicker.core.processing.domain.SmartProcessingListener
import com.buzbuz.smartautoclicker.core.processing.domain.model.ProcessedConditionResult
import com.buzbuz.smartautoclicker.core.smart.debugging.data.DebugConfigurationLocalDataSource
import com.buzbuz.smartautoclicker.core.smart.debugging.data.DebugReportLocalDataSource
import com.buzbuz.smartautoclicker.core.smart.debugging.domain.model.live.DebugLiveActionExecution
import com.buzbuz.smartautoclicker.core.smart.debugging.domain.model.live.DebugLiveEventConditionResult
import com.buzbuz.smartautoclicker.core.smart.debugging.domain.model.live.DebugLiveEventOccurrence
import com.buzbuz.smartautoclicker.core.smart.debugging.domain.model.report.DebugReportConditionResult
import com.buzbuz.smartautoclicker.core.smart.debugging.domain.model.report.DebugReportEventOccurrence
import com.buzbuz.smartautoclicker.core.smart.debugging.domain.model.report.DebugReportOverview
import com.buzbuz.smartautoclicker.core.smart.debugging.engine.recorder.CounterValuesRecorder
import com.buzbuz.smartautoclicker.core.smart.debugging.engine.recorder.DebugReportOverviewRecorder
import com.buzbuz.smartautoclicker.core.smart.debugging.engine.recorder.EventOccurrencesRecorder
import com.buzbuz.smartautoclicker.core.smart.debugging.engine.recorder.EventStateRecorder
import com.buzbuz.smartautoclicker.core.smart.debugging.engine.recorder.ImageConditionOccurrenceRecorder

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

import javax.inject.Inject
import javax.inject.Singleton
import kotlin.collections.toList
import kotlin.time.Duration.Companion.milliseconds


/** Engine for the debugging of a scenario processing. */
@Singleton
internal class DebugEngine @Inject constructor(
    @Dispatcher(IO) ioDispatcher: CoroutineDispatcher,
    private val debugConfigurationLocalDataSource: DebugConfigurationLocalDataSource,
    private val debugReportLocalDataSource: DebugReportLocalDataSource,
    private val overviewRecorder: DebugReportOverviewRecorder,
    private val eventOccurrencesRecorder: EventOccurrencesRecorder,
    private val imgConditionOccurrenceRecorder: ImageConditionOccurrenceRecorder,
    private val counterValuesRecorder: CounterValuesRecorder,
    private val eventStateRecorder: EventStateRecorder,
) : SmartProcessingListener {

    @OptIn(ExperimentalCoroutinesApi::class)
    private val coroutineScopeIo: CoroutineScope =
        CoroutineScope(SupervisorJob() + ioDispatcher.limitedParallelism(1))

    private var isReportEnabled: Boolean = false
    private var shouldGenerateLiveEvents: Boolean = false

    private val shouldWriteReport: Boolean
        get() = isReportEnabled

    private val _isDebuggingSession: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isDebuggingSession: StateFlow<Boolean> = _isDebuggingSession

    private val _lastEventProcessed: MutableStateFlow<DebugLiveEventOccurrence?> = MutableStateFlow(null)
    val lastEventProcessed: StateFlow<DebugLiveEventOccurrence?> = _lastEventProcessed

    /**
     * The Events that matched most recently, newest first, one entry per Event.
     *
     * [lastEventProcessed] can only ever describe one, so a scenario where several
     * Events match on the same pass shows whichever happened to be processed last
     * and hides the rest -- which reads as those Events not running at all.
     */
    private val _recentEventsFulfilled: MutableStateFlow<List<DebugLiveEventOccurrence>> =
        MutableStateFlow(emptyList())
    val recentEventsFulfilled: StateFlow<List<DebugLiveEventOccurrence>> = _recentEventsFulfilled

    /**
     * Every gesture enqueued for injection, in order, each delivered exactly once.
     *
     * Where a condition was *found* is already shown; this is the pixel the action was aimed at, which is a different
     * one as soon as a random zone, a click offset or the position jitter is involved.
     *
     * A SharedFlow rather than a StateFlow, and the difference matters twice. A multi-track Event enqueues several
     * gestures inside one frame, and a conflating flow would collapse them into whichever landed last. And a state
     * holder replays its current value to every new subscriber, so the UI re-subscribing -- which it does on every
     * lifecycle STARTED -- would repaint a marker for a press that happened minutes ago.
     */
    private val _actionExecutions: MutableSharedFlow<DebugLiveActionExecution> = MutableSharedFlow(
        replay = 0,
        extraBufferCapacity = ACTION_EXECUTION_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val actionExecutions: SharedFlow<DebugLiveActionExecution> = _actionExecutions

    /**
     * The most recent gesture of each Event, which is what the panel rows read.
     *
     * Kept per Event rather than globally: with two Events taking turns, a single "last execution" would make each
     * row's coordinates line appear and disappear at gesture rate, and rows changing height inside a fixed panel is
     * harder to read than no coordinates at all.
     */
    private val _lastActionPerEvent: MutableStateFlow<Map<Long, DebugLiveActionExecution>> =
        MutableStateFlow(emptyMap())
    val lastActionPerEvent: StateFlow<Map<Long, DebugLiveActionExecution>> = _lastActionPerEvent

    /** Only ever read and written on [coroutineScopeIo], which is single threaded. */
    private var actionExecutionCount: Long = 0L


    override fun onSessionStarted(
        scenario: Scenario,
        imageEvents: List<ImageEvent>,
        triggerEvents: List<TriggerEvent>,
        generateLiveEvents: Boolean,
    ) {
        coroutineScopeIo.launch {
            isReportEnabled = debugConfigurationLocalDataSource.isDebugReportEnabled()
            shouldGenerateLiveEvents = generateLiveEvents
            // Not only on session end: a session that was killed without one -- a crash, a service torn down -- would
            // otherwise open showing the previous run's coordinates as if they had just happened.
            resetActionExecutions()
            _isDebuggingSession.value = true

            if (shouldWriteReport) {
                overviewRecorder.onSessionStart(scenario)
                counterValuesRecorder.onSessionStarted(imageEvents, triggerEvents)
                debugReportLocalDataSource.startReportWrite()
            }
        }
    }

    // Processing started on current frame
    override fun onEventsListProcessingStarted(eventType: EventType) {
        coroutineScopeIo.launch {
            if (!shouldWriteReport) return@launch

            overviewRecorder.onFrameProcessingStarted()
        }
    }

    // Processing started for current Event
    override fun onEventProcessingStarted(event: Event) {
        coroutineScopeIo.launch {
            eventOccurrencesRecorder.onEventProcessingStarted()
            imgConditionOccurrenceRecorder.onEventProcessingStarted()

            if (!shouldWriteReport) return@launch
            counterValuesRecorder.onEventProcessingStarted()
            eventStateRecorder.onEventProcessingStarted()
        }
    }

    override fun onEventProcessingCompleted(event: Event, fulfilled: Boolean, results: List<ProcessedConditionResult>) {
        coroutineScopeIo.launch {
            if (fulfilled) eventOccurrencesRecorder.onEventFulfilled(event)
            if (!shouldGenerateLiveEvents) return@launch

            _lastEventProcessed.update {
                @Suppress("UNCHECKED_CAST")
                when (event) {
                    is ImageEvent -> getLiveImageEventOccurrence(
                        event = event,
                        fulfilled = fulfilled,
                        results = results as List<ProcessedConditionResult.Image>,
                    )
                    is TriggerEvent -> getLiveTriggerEventOccurrence(
                        event = event,
                        fulfilled = fulfilled,
                        results = results as List<ProcessedConditionResult.Trigger>,
                    )
                }
            }

            if (fulfilled) _lastEventProcessed.value?.let(::recordFulfilled)
        }
    }

    /** Only ever called on [coroutineScopeIo]. Nothing to clear on [_actionExecutions]: it replays nothing. */
    private fun resetActionExecutions() {
        _lastActionPerEvent.value = emptyMap()
        actionExecutionCount = 0L
    }

    /** Keep [occurrence] at the head of the recent list, replacing any earlier entry for the same Event. */
    private fun recordFulfilled(occurrence: DebugLiveEventOccurrence) {
        _recentEventsFulfilled.update { current ->
            buildList {
                add(occurrence)
                addAll(current.filter { it.event.id != occurrence.event.id })
            }.take(MAX_RECENT_EVENTS)
        }
    }

    // Processing ended for current Event
    override fun onEventActionsExecuted(event: Event, results: List<ProcessedConditionResult>) {
        coroutineScopeIo.launch {
            if (!shouldWriteReport) return@launch

            overviewRecorder.onActionsExecuted(event)

            @Suppress("UNCHECKED_CAST")
            when (event) {
                is ImageEvent -> {
                    writeImageEventToReport(event)
                    imgConditionOccurrenceRecorder.reset()
                }

                is TriggerEvent ->
                    writeTriggerEventToReport(event, results as List<ProcessedConditionResult.Trigger>)
            }
        }
    }

    override fun onActionExecuted(event: Event, action: Action, points: List<Point>) {
        coroutineScopeIo.launch {
            if (!shouldGenerateLiveEvents) return@launch

            actionExecutionCount++
            val execution = DebugLiveActionExecution(
                executionId = actionExecutionCount,
                eventId = event.id.databaseId,
                actionId = action.id.databaseId,
                points = points,
            )

            _actionExecutions.emit(execution)
            _lastActionPerEvent.update { current -> current + (execution.eventId to execution) }
        }
    }

    // Processing ended on current frame
    override fun onEventsProcessingCompleted(eventType: EventType) {
        coroutineScopeIo.launch {
            if (!shouldWriteReport) return@launch

            overviewRecorder.onFrameProcessingStopped()
        }
    }

    override fun onEventsProcessingCancelled() {
        coroutineScopeIo.launch {
            if (!shouldWriteReport) return@launch

            overviewRecorder.onFrameProcessingStopped()
            imgConditionOccurrenceRecorder.reset()
            eventOccurrencesRecorder.reset()
        }
    }

    // Image Condition is processed
    override fun onImageConditionProcessingStarted() {
        coroutineScopeIo.launch {
            if (!shouldWriteReport) return@launch

            imgConditionOccurrenceRecorder.onImageConditionProcessingStarted()
        }
    }

    // Called anyway,even if not matched
    override fun onImageConditionProcessingCompleted(result: ProcessedConditionResult.Image) {
        coroutineScopeIo.launch {
            if (!shouldWriteReport) return@launch

            imgConditionOccurrenceRecorder.onImageConditionProcessingCompleted(result)
        }
    }

    override fun onCounterValueChanged(counterName: String, previousValue: Int, newValue: Int) {
        coroutineScopeIo.launch {
            if (!shouldWriteReport) return@launch
            counterValuesRecorder.onCounterValueChanged(counterName, previousValue, newValue)
        }
    }

    override fun onEventStateChanged(event: Event, newValue: Boolean) {
        coroutineScopeIo.launch {
            if (!shouldWriteReport) return@launch
            eventStateRecorder.onEventStateChanged(event, newValue)
        }
    }

    override fun onSessionEnded() {
        coroutineScopeIo.launch {
            if (shouldWriteReport) {
                debugReportLocalDataSource.stopReportWrite(
                    overview = DebugReportOverview(
                        scenarioId = overviewRecorder.scenarioId,
                        duration = overviewRecorder.sessionDurationMs.milliseconds,
                        frameCount = overviewRecorder.frameCount,
                        averageFrameProcessingDuration = overviewRecorder.averageFrameProcessingDurationMs.milliseconds,
                        imageEventFulfilledCount = overviewRecorder.imageEventFulfilledCount,
                        triggerEventFulfilledCount = overviewRecorder.triggerEventFulfilledCount,
                        counterNames = counterValuesRecorder.counterNames,
                    )
                )

                overviewRecorder.reset()
                counterValuesRecorder.reset()
                eventStateRecorder.reset()
            }

            eventOccurrencesRecorder.reset()
            imgConditionOccurrenceRecorder.reset()
            _lastEventProcessed.value = null
            _recentEventsFulfilled.value = emptyList()
            resetActionExecutions()
            _isDebuggingSession.value = false
            isReportEnabled = false
            shouldGenerateLiveEvents= false
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun getLiveImageEventOccurrence(event: Event, fulfilled: Boolean, results: List<ProcessedConditionResult.Image>): DebugLiveEventOccurrence.Image =
        DebugLiveEventOccurrence.Image(
            event = event as ImageEvent,
            fulfilled = fulfilled,
            fulfilledCount = eventOccurrencesRecorder.getEventOccurrences(event.id.databaseId),
            processingDurationMs = eventOccurrencesRecorder.getLastEventDurationMs(),
            conditionsResults = results.map { result ->
                DebugLiveEventConditionResult.Image(
                    condition = result.condition,
                    isFulfilled = result.isFulfilled,
                    isDetected = result.haveBeenDetected,
                    confidenceRate = result.confidenceRate,
                    detectionArea = result.getDetectionArea(),
                )
            },
        )

    @Suppress("UNCHECKED_CAST")
    private fun getLiveTriggerEventOccurrence(event: Event, fulfilled: Boolean, results: List<ProcessedConditionResult.Trigger>): DebugLiveEventOccurrence.Trigger =
        DebugLiveEventOccurrence.Trigger(
            event = event as TriggerEvent,
            fulfilled = fulfilled,
            fulfilledCount = eventOccurrencesRecorder.getEventOccurrences(event.id.databaseId),
            processingDurationMs = eventOccurrencesRecorder.getLastEventDurationMs(),
            conditionsResults = results.map { result ->
                DebugLiveEventConditionResult.Trigger(
                    condition = result.condition,
                    isFulfilled = result.isFulfilled,
                )
            },
        )

    private suspend fun writeImageEventToReport(event: ImageEvent) {
        debugReportLocalDataSource.writeEventOccurrenceToReport(
            occurrence = DebugReportEventOccurrence.ImageEvent(
                eventId = event.id.databaseId,
                frameNumber = overviewRecorder.frameCount,
                relativeTimestampMs = overviewRecorder.sessionDurationMs,
                conditionsResults = imgConditionOccurrenceRecorder.imageConditionResults.toList(),
                counterChanges = counterValuesRecorder.eventCounterChanges.toList(),
                eventStateChanges = eventStateRecorder.changes.toList(),
            )
        )
    }

    private suspend fun writeTriggerEventToReport(event: TriggerEvent, results: List<ProcessedConditionResult.Trigger>) {
        debugReportLocalDataSource.writeEventOccurrenceToReport(
            occurrence = DebugReportEventOccurrence.TriggerEvent(
                eventId = event.id.databaseId,
                relativeTimestampMs = overviewRecorder.sessionDurationMs,
                counterChanges = counterValuesRecorder.eventCounterChanges.toList(),
                eventStateChanges = eventStateRecorder.changes.toList(),
                conditionsResults = results.map { result ->
                    DebugReportConditionResult.TriggerCondition(
                        conditionId = result.condition.id.databaseId,
                        isFulFilled = result.isFulfilled,
                    )
                }
            )
        )
    }
}

private fun ProcessedConditionResult.Image.getDetectionArea(): Rect? {
    val pos = position ?: return null
    val halfWidth = condition.area.width() / 2
    val halfHeight = condition.area.height() / 2


    return if (pos.x == 0 && pos.y == 0) Rect()
    else Rect(
        pos.x - halfWidth,
        pos.y - halfHeight,
        pos.x + halfWidth,
        pos.y + halfHeight,
    )
}/**
 * Events kept in the recent list.
 *
 * Two, because that is what the panel can show without shrinking the rows past
 * reading size, and because two is what the question usually is: what is holding
 * the screen, and what just fired.
 */
private const val MAX_RECENT_EVENTS = 2

/**
 * Gestures buffered for a UI that is momentarily behind.
 *
 * Small, and dropping the oldest when it fills: markers describe what is happening right now, so a backlog delivered
 * late would paint presses that are already over. Sized for the burst a multi-track Event produces in one frame.
 */
private const val ACTION_EXECUTION_BUFFER = 16


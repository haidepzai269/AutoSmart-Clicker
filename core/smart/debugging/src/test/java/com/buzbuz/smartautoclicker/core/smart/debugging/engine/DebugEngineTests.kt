/*
 * Copyright (C) 2026 Kevin Buzeau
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
import android.os.Build

import androidx.test.ext.junit.runners.AndroidJUnit4

import com.buzbuz.smartautoclicker.core.base.identifier.Identifier
import com.buzbuz.smartautoclicker.core.domain.model.AND
import com.buzbuz.smartautoclicker.core.domain.model.action.Click
import com.buzbuz.smartautoclicker.core.domain.model.event.ImageEvent
import com.buzbuz.smartautoclicker.core.domain.model.scenario.Scenario
import com.buzbuz.smartautoclicker.core.smart.debugging.data.DebugConfigurationLocalDataSource
import com.buzbuz.smartautoclicker.core.smart.debugging.data.DebugReportLocalDataSource
import com.buzbuz.smartautoclicker.core.smart.debugging.domain.model.live.DebugLiveActionExecution
import com.buzbuz.smartautoclicker.core.smart.debugging.engine.recorder.CounterValuesRecorder
import com.buzbuz.smartautoclicker.core.smart.debugging.engine.recorder.DebugReportOverviewRecorder
import com.buzbuz.smartautoclicker.core.smart.debugging.engine.recorder.EventOccurrencesRecorder
import com.buzbuz.smartautoclicker.core.smart.debugging.engine.recorder.EventStateRecorder
import com.buzbuz.smartautoclicker.core.smart.debugging.engine.recorder.ImageConditionOccurrenceRecorder

import io.mockk.every
import io.mockk.mockk

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

import org.robolectric.annotation.Config

/**
 * Tests for the gesture coordinates [DebugEngine] carries to the live debugging UI.
 *
 * The delivery guarantees are the point here, not the values: markers describe presses as they happen, so an execution
 * that gets conflated away, or one replayed to a late subscriber, is a marker painted for the wrong moment.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.Q])
class DebugEngineTests {

    private companion object {
        val EVENT_A = newEvent(1L)
        val EVENT_B = newEvent(2L)
        val CLICK = Click(
            id = Identifier(databaseId = 10L),
            eventId = Identifier(databaseId = 1L),
            name = "Click",
            priority = 0,
            pressDuration = 25L,
            positionType = Click.PositionType.USER_SELECTED,
            position = Point(1, 2),
        )
        val SCENARIO = Scenario(Identifier(databaseId = 7L), "Scenario", 600, false)

        fun newEvent(id: Long) = ImageEvent(
            id = Identifier(databaseId = id),
            scenarioId = Identifier(databaseId = 7L),
            name = "Event $id",
            conditionOperator = AND,
            actions = emptyList(),
            conditions = emptyList(),
            enabledOnStart = true,
            priority = 0,
            keepDetecting = false,
        )
    }

    private lateinit var configDataSource: DebugConfigurationLocalDataSource
    private lateinit var reportDataSource: DebugReportLocalDataSource

    @Before
    fun setUp() {
        configDataSource = mockk(relaxed = true)
        reportDataSource = mockk(relaxed = true)
        every { configDataSource.isDebugReportEnabled() } returns false
    }

    private fun newEngine(dispatcher: kotlinx.coroutines.CoroutineDispatcher): DebugEngine =
        DebugEngine(
            ioDispatcher = dispatcher,
            debugConfigurationLocalDataSource = configDataSource,
            debugReportLocalDataSource = reportDataSource,
            overviewRecorder = DebugReportOverviewRecorder(),
            eventOccurrencesRecorder = EventOccurrencesRecorder(),
            imgConditionOccurrenceRecorder = ImageConditionOccurrenceRecorder(),
            counterValuesRecorder = CounterValuesRecorder(),
            eventStateRecorder = EventStateRecorder(),
        )

    private fun DebugEngine.startLiveSession() =
        onSessionStarted(SCENARIO, listOf(EVENT_A, EVENT_B), emptyList(), generateLiveEvents = true)

    /**
     * The reason the stream is not a StateFlow.
     *
     * A multi-track Event enqueues several gestures inside one frame, and two presses at the same pixel are equal
     * values -- a conflating flow would show one marker where two presses happened.
     */
    @Test
    fun twoIdenticalExecutions_bothReachTheStream() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = newEngine(dispatcher)
        val received = mutableListOf<DebugLiveActionExecution>()
        val collectJob = launch(dispatcher) { engine.actionExecutions.collect(received::add) }
        advanceUntilIdle()

        engine.startLiveSession()
        engine.onActionExecuted(EVENT_A, CLICK, listOf(Point(50, 60)))
        engine.onActionExecuted(EVENT_A, CLICK, listOf(Point(50, 60)))
        advanceUntilIdle()

        assertEquals(2, received.size)
        assertEquals(listOf(Point(50, 60)), received[1].points)
        collectJob.cancel()
    }

    /** A subscriber arriving later must not be handed a press that is already over. */
    @Test
    fun aLateSubscriber_getsNoReplay() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = newEngine(dispatcher)

        engine.startLiveSession()
        engine.onActionExecuted(EVENT_A, CLICK, listOf(Point(50, 60)))
        advanceUntilIdle()

        val received = mutableListOf<DebugLiveActionExecution>()
        val collectJob = launch(dispatcher) { engine.actionExecutions.collect(received::add) }
        advanceUntilIdle()

        assertTrue("a past execution was replayed to a new subscriber", received.isEmpty())
        collectJob.cancel()
    }

    /** The matrix row "Debugging off": a report-only session generates no live events. */
    @Test
    fun withLiveEventsOff_nothingIsRecorded() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = newEngine(dispatcher)
        val received = mutableListOf<DebugLiveActionExecution>()
        val collectJob = launch(dispatcher) { engine.actionExecutions.collect(received::add) }
        advanceUntilIdle()

        engine.onSessionStarted(SCENARIO, listOf(EVENT_A), emptyList(), generateLiveEvents = false)
        engine.onActionExecuted(EVENT_A, CLICK, listOf(Point(50, 60)))
        advanceUntilIdle()

        assertTrue(received.isEmpty())
        assertTrue(engine.lastActionPerEvent.value.isEmpty())
        collectJob.cancel()
    }

    /** Each row reads its own Event's coordinates, so one Event pressing must not overwrite another's line. */
    @Test
    fun lastActionPerEvent_keepsOneEntryPerEvent() = runTest {
        val engine = newEngine(StandardTestDispatcher(testScheduler))

        engine.startLiveSession()
        engine.onActionExecuted(EVENT_A, CLICK, listOf(Point(1, 1)))
        engine.onActionExecuted(EVENT_B, CLICK, listOf(Point(2, 2)))
        engine.onActionExecuted(EVENT_A, CLICK, listOf(Point(3, 3)))
        advanceUntilIdle()

        val perEvent = engine.lastActionPerEvent.value
        assertEquals(2, perEvent.size)
        assertEquals(listOf(Point(3, 3)), perEvent[1L]?.points)
        assertEquals(listOf(Point(2, 2)), perEvent[2L]?.points)
    }

    /** The matrix row "Debug session ends": nothing of the finished run may survive into the panel. */
    @Test
    fun sessionEnd_clearsTheRecordedCoordinates() = runTest {
        val engine = newEngine(StandardTestDispatcher(testScheduler))

        engine.startLiveSession()
        engine.onActionExecuted(EVENT_A, CLICK, listOf(Point(1, 1)))
        advanceUntilIdle()
        assertTrue(engine.lastActionPerEvent.value.isNotEmpty())

        engine.onSessionEnded()
        advanceUntilIdle()

        assertTrue(engine.lastActionPerEvent.value.isEmpty())
    }

    /** A session killed without onSessionEnded -- a crash, a torn down service -- must not leak into the next one. */
    @Test
    fun sessionStart_clearsCoordinatesLeftByAnUncleanRun() = runTest {
        val engine = newEngine(StandardTestDispatcher(testScheduler))

        engine.startLiveSession()
        engine.onActionExecuted(EVENT_A, CLICK, listOf(Point(1, 1)))
        advanceUntilIdle()

        // No onSessionEnded in between, on purpose.
        engine.startLiveSession()
        advanceUntilIdle()

        assertTrue(engine.lastActionPerEvent.value.isEmpty())
    }

    @Test
    fun executionsCarryTheEventAndActionIds() = runTest {
        val engine = newEngine(StandardTestDispatcher(testScheduler))

        engine.startLiveSession()
        engine.onActionExecuted(EVENT_B, CLICK, listOf(Point(4, 5), Point(6, 7)))
        advanceUntilIdle()

        val execution = engine.lastActionPerEvent.value.getValue(2L)
        assertEquals(2L, execution.eventId)
        assertEquals(10L, execution.actionId)
        assertEquals(listOf(Point(4, 5), Point(6, 7)), execution.points)
    }
}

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
package com.buzbuz.smartautoclicker.feature.smart.config.ui.mainmenu.debugging

import android.content.Context
import android.graphics.Point
import android.os.Build

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4

import com.buzbuz.smartautoclicker.core.base.identifier.Identifier
import com.buzbuz.smartautoclicker.core.domain.model.AND
import com.buzbuz.smartautoclicker.core.domain.model.event.ImageEvent
import com.buzbuz.smartautoclicker.core.smart.debugging.domain.DebuggingRepository
import com.buzbuz.smartautoclicker.core.smart.debugging.domain.model.live.DebugLiveActionExecution
import com.buzbuz.smartautoclicker.core.smart.debugging.domain.model.live.DebugLiveEventOccurrence
import com.buzbuz.smartautoclicker.core.smart.debugging.domain.model.report.DebugReportEventOccurrence
import com.buzbuz.smartautoclicker.core.smart.debugging.domain.model.report.DebugReportOverview
import com.buzbuz.smartautoclicker.core.smart.debugging.domain.usecase.GetDebugLiveDetectionResultUseCase

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

import org.robolectric.annotation.Config

/**
 * Tests for the coordinates the live debugging panel shows.
 *
 * The rule under test is which row gets to show a pixel. Coordinates from one Event pinned onto another's row look
 * authoritative and describe something else, which is worse for tuning a zone than showing nothing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.Q])
class LiveDebuggingViewModelTests {

    private companion object {
        const val EVENT_A_ID = 1L
        const val EVENT_B_ID = 2L
    }

    /** Only the members this screen reads carry anything; the rest are the interface's price of admission. */
    private class FakeDebuggingRepository : DebuggingRepository {
        val liveDebugging = MutableStateFlow(true)
        val recent = MutableStateFlow<List<DebugLiveEventOccurrence>>(emptyList())
        val perEvent = MutableStateFlow<Map<Long, DebugLiveActionExecution>>(emptyMap())
        val executions = MutableSharedFlow<DebugLiveActionExecution>(extraBufferCapacity = 8)

        override val isLiveDebugging: Flow<Boolean> get() = liveDebugging
        override val lastImageEventProcessed: Flow<DebugLiveEventOccurrence?> get() = emptyFlow()
        override val recentEventsFulfilled: Flow<List<DebugLiveEventOccurrence>> get() = recent
        override val actionExecutions: Flow<DebugLiveActionExecution> get() = executions
        override val lastActionPerEvent: Flow<Map<Long, DebugLiveActionExecution>> get() = perEvent
        override val isDebugReportAvailable: StateFlow<Boolean> = MutableStateFlow(false)

        override fun isDebugViewEnabled(): Boolean = true
        override fun isDebugReportEnabled(): Boolean = false
        override fun setDebuggingConfig(debugView: Boolean, debugReport: Boolean) = Unit
        override fun getLastReportOverview(): Flow<DebugReportOverview?> = emptyFlow()
        override fun getLastReportEventsOccurrences(): Flow<List<DebugReportEventOccurrence>?> = emptyFlow()
    }

    private lateinit var context: Context
    private lateinit var repository: FakeDebuggingRepository
    private lateinit var viewModel: LiveDebuggingViewModel

    private fun occurrenceFor(eventId: Long): DebugLiveEventOccurrence.Image =
        DebugLiveEventOccurrence.Image(
            event = ImageEvent(
                id = Identifier(databaseId = eventId),
                scenarioId = Identifier(databaseId = 7L),
                name = "Event $eventId",
                conditionOperator = AND,
                priority = 0,
                keepDetecting = false,
            ),
            fulfilled = true,
            fulfilledCount = 1,
            processingDurationMs = 10L,
            conditionsResults = emptyList(),
        )

    private fun executionFor(eventId: Long, points: List<Point>) = DebugLiveActionExecution(
        executionId = 1L,
        eventId = eventId,
        actionId = 10L,
        points = points,
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        repository = FakeDebuggingRepository()
        viewModel = LiveDebuggingViewModel(
            context = context,
            debuggingRepository = repository,
            debugDetectionResultUseCase = GetDebugLiveDetectionResultUseCase(repository),
        )
    }

    @Test
    fun aRowShowsItsOwnEventsCoordinates() = runTest {
        repository.recent.value = listOf(occurrenceFor(EVENT_A_ID))
        repository.perEvent.value = mapOf(EVENT_A_ID to executionFor(EVENT_A_ID, listOf(Point(120, 340))))

        val row = viewModel.debugRecentEvents.first().single()

        assertEquals("(120, 340)", row.actionCoordinates)
    }

    /** The finding this exists for: Event B pressing must leave Event A's row alone. */
    @Test
    fun aRowShowsNothing_whenTheGestureBelongedToAnotherEvent() = runTest {
        repository.recent.value = listOf(occurrenceFor(EVENT_A_ID))
        repository.perEvent.value = mapOf(EVENT_B_ID to executionFor(EVENT_B_ID, listOf(Point(120, 340))))

        val row = viewModel.debugRecentEvents.first().single()

        assertTrue("event A borrowed event B's coordinates", row.actionCoordinates.isEmpty())
    }

    /** Empty renders as no line at all; the adapter keys the row's visibility off exactly this. */
    @Test
    fun anEventThatHasNotPressedYet_hasNoCoordinatesLine() = runTest {
        repository.recent.value = listOf(occurrenceFor(EVENT_A_ID))

        val row = viewModel.debugRecentEvents.first().single()

        assertTrue(row.actionCoordinates.isEmpty())
        assertTrue(row.actionCoordinatesDescription.isEmpty())
    }

    @Test
    fun aSwipeShowsBothOfItsEnds() = runTest {
        repository.recent.value = listOf(occurrenceFor(EVENT_A_ID))
        repository.perEvent.value =
            mapOf(EVENT_A_ID to executionFor(EVENT_A_ID, listOf(Point(1, 2), Point(3, 4))))

        val row = viewModel.debugRecentEvents.first().single()

        assertEquals("(1, 2) → (3, 4)", row.actionCoordinates)
    }

    /** The arrow above means nothing spoken aloud, so the description has to say it in words. */
    @Test
    fun theSpokenDescriptionNamesPressAndRelease() = runTest {
        repository.recent.value = listOf(occurrenceFor(EVENT_A_ID))
        repository.perEvent.value =
            mapOf(EVENT_A_ID to executionFor(EVENT_A_ID, listOf(Point(1, 2), Point(3, 4))))

        val row = viewModel.debugRecentEvents.first().single()

        assertEquals("Pressed at 1, 2, released at 3, 4", row.actionCoordinatesDescription)
    }

    @Test
    fun nothingIsShown_whenDebuggingIsOff() = runTest {
        repository.liveDebugging.value = false
        repository.recent.value = listOf(occurrenceFor(EVENT_A_ID))
        repository.perEvent.value = mapOf(EVENT_A_ID to executionFor(EVENT_A_ID, listOf(Point(1, 2))))

        assertTrue(viewModel.debugRecentEvents.first().isEmpty())
    }
}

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
package com.buzbuz.smartautoclicker.core.processing.tests

import android.accessibilityservice.GestureDescription
import android.graphics.Point
import android.graphics.Rect
import android.os.Build

import androidx.test.ext.junit.runners.AndroidJUnit4

import com.buzbuz.smartautoclicker.core.base.identifier.Identifier
import com.buzbuz.smartautoclicker.core.common.actions.AndroidActionExecutor
import com.buzbuz.smartautoclicker.core.domain.model.AND
import com.buzbuz.smartautoclicker.core.domain.model.EXACT
import com.buzbuz.smartautoclicker.core.domain.model.OR
import com.buzbuz.smartautoclicker.core.domain.model.action.Action
import com.buzbuz.smartautoclicker.core.domain.model.action.Click
import com.buzbuz.smartautoclicker.core.domain.model.action.Pause
import com.buzbuz.smartautoclicker.core.domain.model.action.RandomZone
import com.buzbuz.smartautoclicker.core.domain.model.action.Swipe
import com.buzbuz.smartautoclicker.core.domain.model.condition.ImageCondition
import com.buzbuz.smartautoclicker.core.domain.model.event.ImageEvent
import com.buzbuz.smartautoclicker.core.processing.data.processor.ActionExecutor
import com.buzbuz.smartautoclicker.core.processing.data.processor.ConditionsResults
import com.buzbuz.smartautoclicker.core.processing.data.processor.state.ProcessingState
import com.buzbuz.smartautoclicker.core.processing.utils.anyNotNull
import com.buzbuz.smartautoclicker.core.processing.domain.model.ProcessedConditionResult

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

import org.mockito.Mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when` as mockWhen
import org.mockito.MockitoAnnotations
import org.mockito.kotlin.*

import org.robolectric.annotation.Config

/** Test the [ActionExecutor] class. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.Q])
class ActionExecutorTests {

    private companion object {
        private val TEST_EVENT_ID = Identifier(databaseId = 42L)
        private const val TEST_NAME = "Action name"
        private const val TEST_DURATION = 25L
        private const val TEST_X1 = 12
        private const val TEST_X2 = 24
        private const val TEST_Y1 = 88
        private const val TEST_Y2 = 76
        private const val TEST_TRACK_1 = 1
        private const val TEST_TRACK_2 = 2
        private const val TEST_TRACK_3 = 3
        private const val TEST_TRACK_4 = 4

        fun getNewDefaultEvent(operator: Int = OR, conditions: List<ImageCondition> = emptyList(), actions: List<Action> = emptyList()) =
            ImageEvent(TEST_EVENT_ID, Identifier(databaseId = 12L), "Name", operator, actions, conditions, true, 0, keepDetecting = false)

        private val TEST_RECT_ZONE = RandomZone.Rectangle(Rect(100, 100, 300, 300))
        private val TEST_ELLIPSE_ZONE = RandomZone.Ellipse(Rect(100, 100, 300, 300))

        fun getNewDefaultClickUserPos(id: Long, duration: Long = TEST_DURATION, trackIndex: Int = TEST_TRACK_1) =
            Click(Identifier(databaseId = id), TEST_EVENT_ID, TEST_NAME, 0, duration, Click.PositionType.USER_SELECTED, Point(
                TEST_X1, TEST_Y1
            ), null, trackIndex = trackIndex)
        fun getNewDefaultClickWithZone(id: Long, zone: RandomZone, position: Point? = null, trackIndex: Int = TEST_TRACK_1) =
            Click(Identifier(databaseId = id), TEST_EVENT_ID, TEST_NAME, 0, TEST_DURATION, Click.PositionType.USER_SELECTED,
                position, null, clickZone = zone, trackIndex = trackIndex)
        fun getNewDefaultClickCondition(id: Long, conditionId: Long? = null, trackIndex: Int = TEST_TRACK_1) =
            Click(Identifier(databaseId = id), TEST_EVENT_ID, TEST_NAME, 1, TEST_DURATION, Click.PositionType.ON_DETECTED_CONDITION, null, conditionId?.let { Identifier(databaseId = conditionId) }, trackIndex = trackIndex)
        fun getNewDefaultSwipe(id: Long, trackIndex: Int = TEST_TRACK_1) =
            Swipe(Identifier(databaseId = id), TEST_EVENT_ID, TEST_NAME, 2, TEST_DURATION, Point(TEST_X1, TEST_Y1), Point(
                TEST_X2, TEST_Y2
            ), trackIndex = trackIndex)
        fun getNewDefaultSwipeWithZones(id: Long, fromZone: RandomZone, toZone: RandomZone, trackIndex: Int = TEST_TRACK_1) =
            Swipe(Identifier(databaseId = id), TEST_EVENT_ID, TEST_NAME, 2, TEST_DURATION,
                from = null, to = null, fromZone = fromZone, toZone = toZone, trackIndex = trackIndex)
        fun getNewDefaultPause(id: Long) =
            Pause(Identifier(databaseId = id), TEST_EVENT_ID, TEST_NAME, 3, TEST_DURATION)

        fun getNewDefaultCondition(id: Long) =
            ImageCondition(Identifier(databaseId = id), TEST_EVENT_ID, TEST_NAME, 0, "path", Rect(), 10, EXACT, true, null)
    }

    @Mock private lateinit var mockAndroidExecutor: AndroidActionExecutor
    @Mock private lateinit var mockProcessingState: ProcessingState

    private lateinit var actionExecutor: ActionExecutor

    private fun assertActionGesture(gesture: GestureDescription, expectedStrokeCount: Int = 1, expectedStartTimes: List<Long> = listOf(0L)) {
        assertEquals("Gesture contains an invalid stroke count", expectedStrokeCount, gesture.strokeCount)

        expectedStartTimes.forEachIndexed { index, expectedStartTime ->
            gesture.getStroke(index).let { stroke ->
                assertEquals("Gesture duration is invalid", TEST_DURATION, stroke.duration)
                assertEquals("Gesture start time is invalid", expectedStartTime, stroke.startTime)
            }
        }
    }

    @Before
    fun setUp() {
        MockitoAnnotations.openMocks(this)
        Dispatchers.setMain(StandardTestDispatcher())

        actionExecutor = ActionExecutor(mockAndroidExecutor, mockProcessingState, randomize = false)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun noActions() = runTest {
        val event = getNewDefaultEvent()
        actionExecutor.executeActions(event, ConditionsResults())
        verify(mockAndroidExecutor, never()).dispatchGesture(anyNotNull())
    }

    @Test
    fun execute_oneClick_notOnCondition() = runTest {
        val clickAction = getNewDefaultClickUserPos(1)
        val event = getNewDefaultEvent(actions = listOf(clickAction))

        actionExecutor.executeActions(event, ConditionsResults())

        val gestureCaptor = argumentCaptor<GestureDescription>()
        verify(mockAndroidExecutor).dispatchGesture(gestureCaptor.capture())
        assertActionGesture(gestureCaptor.lastValue)
    }

    @Test
    fun execute_oneClick_onCondition_or() = runTest {
        val clickAction = getNewDefaultClickUserPos(1)

        val condition = getNewDefaultCondition(42L)
        val event = getNewDefaultEvent(
            OR,
            conditions = listOf(condition),
            actions = listOf(clickAction),
        )

        val results = ConditionsResults()
        results.addResult(
            conditionId = condition.getDatabaseId(),
            result = ProcessedConditionResult.Image(
                isFulfilled = true,
                haveBeenDetected = true,
                condition = condition,
                position = Point(15, 15),
                confidenceRate = 100.0
            )
        )

        actionExecutor.executeActions(event, results)

        val gestureCaptor = argumentCaptor<GestureDescription>()
        verify(mockAndroidExecutor).dispatchGesture(gestureCaptor.capture())
        assertActionGesture(gestureCaptor.lastValue)
    }

    @Test
    fun execute_oneClick_onCondition_and() = runTest {
        val conditionValid = getNewDefaultCondition(42L)
        val conditionOther = getNewDefaultCondition(75L)
        val clickAction = getNewDefaultClickCondition(1, conditionValid.id.databaseId)

        val event = getNewDefaultEvent(
            AND,
            conditions = listOf(conditionValid, conditionOther),
            actions = listOf(clickAction),
        )
        val results = ConditionsResults()
        results.addResult(
            conditionId = conditionValid.getDatabaseId(),
            result = ProcessedConditionResult.Image(
                isFulfilled = true,
                haveBeenDetected = true,
                condition = conditionValid,
                position = Point(15, 15),
                confidenceRate = 100.0
            )
        )
        results.addResult(
            conditionId = conditionOther.getDatabaseId(),
            result = ProcessedConditionResult.Image(
                isFulfilled = true,
                haveBeenDetected = false,
                condition = conditionOther,
                position = Point(45, 45),
                confidenceRate = 98.0
            )
        )

        actionExecutor.executeActions(event, results)

        val gestureCaptor = argumentCaptor<GestureDescription>()
        verify(mockAndroidExecutor).dispatchGesture(gestureCaptor.capture())
        assertActionGesture(gestureCaptor.lastValue)
    }

    @Test
    fun execute_oneSwipe() = runTest {
        val swipeAction = getNewDefaultSwipe(1)

        actionExecutor.executeActions(
            event = getNewDefaultEvent(actions = listOf(swipeAction)),
            results = ConditionsResults(),
        )

        val gestureCaptor = argumentCaptor<GestureDescription>()
        verify(mockAndroidExecutor).dispatchGesture(gestureCaptor.capture())
        assertActionGesture(gestureCaptor.lastValue)
    }

    @Test
    fun execute_onePause() = runTest {
        val pause = getNewDefaultPause(1)

        // Execute the pause. As the handler is waiting to the finish the pause, we should stays in EXECUTING
        actionExecutor.executeActions(
            event = getNewDefaultEvent(actions = listOf(pause)),
            results = ConditionsResults(),
        )

        // Only a pause, there should be no gestures
        verify(mockAndroidExecutor, never()).dispatchGesture(anyNotNull())
    }

    @Test
    fun execute_parallelTracks_sameBatch() = runTest {
        val firstClick = getNewDefaultClickUserPos(1, trackIndex = TEST_TRACK_1)
        val secondSwipe = getNewDefaultSwipe(2, trackIndex = TEST_TRACK_2)

        actionExecutor.executeActions(
            event = getNewDefaultEvent(actions = listOf(firstClick, secondSwipe)),
            results = ConditionsResults(),
        )

        val gestureCaptor = argumentCaptor<GestureDescription>()
        verify(mockAndroidExecutor).dispatchGesture(gestureCaptor.capture())
        assertActionGesture(gestureCaptor.lastValue, expectedStrokeCount = 2, expectedStartTimes = listOf(0L, 0L))
    }

    @Test
    fun execute_fourParallelTracks_singleBatch() = runTest {
        val actions = listOf(
            getNewDefaultClickUserPos(1, trackIndex = TEST_TRACK_1),
            getNewDefaultSwipe(2, trackIndex = TEST_TRACK_2),
            getNewDefaultClickUserPos(3, trackIndex = TEST_TRACK_3),
            getNewDefaultSwipe(4, trackIndex = TEST_TRACK_4),
        )

        actionExecutor.executeActions(
            event = getNewDefaultEvent(actions = actions),
            results = ConditionsResults(),
        )

        // The four gestures must be dispatched as a single multi stroke gesture, all starting at the
        // same time: this is what makes them run in parallel on the device.
        val gestureCaptor = argumentCaptor<GestureDescription>()
        verify(mockAndroidExecutor, times(1)).dispatchGesture(gestureCaptor.capture())
        assertActionGesture(
            gestureCaptor.lastValue,
            expectedStrokeCount = 4,
            expectedStartTimes = listOf(0L, 0L, 0L, 0L),
        )
    }

    @Test
    fun execute_sameTrack_serializedInBatch() = runTest {
        val firstClick = getNewDefaultClickUserPos(1, trackIndex = TEST_TRACK_1)
        val secondSwipe = getNewDefaultSwipe(2, trackIndex = TEST_TRACK_1)

        actionExecutor.executeActions(
            event = getNewDefaultEvent(actions = listOf(firstClick, secondSwipe)),
            results = ConditionsResults(),
        )

        val gestureCaptor = argumentCaptor<GestureDescription>()
        verify(mockAndroidExecutor).dispatchGesture(gestureCaptor.capture())
        assertActionGesture(
            gestureCaptor.lastValue,
            expectedStrokeCount = 2,
            expectedStartTimes = listOf(0L, TEST_DURATION),
        )
    }

    @Test
    fun execute_mixed() = runTest {
        val click = getNewDefaultClickUserPos(1, trackIndex = TEST_TRACK_1)
        val pause = getNewDefaultPause(2)
        val swipe = getNewDefaultSwipe(3, trackIndex = TEST_TRACK_2)
        val gestureCaptor = argumentCaptor<GestureDescription>()

        // Execute the actions.
        actionExecutor.executeActions(
            event = getNewDefaultEvent(actions = listOf(click, pause, swipe)),
            results = ConditionsResults(),
        )

        // Verify the gestures executions
        verify(mockAndroidExecutor, times(2)).dispatchGesture(gestureCaptor.capture())
        assertActionGesture(gestureCaptor.firstValue)
        assertActionGesture(gestureCaptor.lastValue)
    }

    @Test
    fun execute_click_delay() = runTest {
        val executionDurationMs = 10L
        var isCompleted = false
        mockWhen(mockAndroidExecutor.dispatchGesture(anyNotNull())).doAnswer {
            runBlocking {
                // The execution is set to 10ms, but we simulate an input lag for a worst case scenario
                delay(executionDurationMs * 10)
                isCompleted = true
            }
        }

        launch(Dispatchers.IO) {
            actionExecutor.executeActions(
                event = getNewDefaultEvent(actions = listOf(getNewDefaultClickUserPos(1, executionDurationMs))),
                results = ConditionsResults(),
            )

            assertTrue("Action execution have not completed yet", isCompleted)
        }.join()
    }

    // ---- Random Zone tests ----

    @Test
    fun execute_click_withRectangleZone() = runTest {
        val click = getNewDefaultClickWithZone(1, TEST_RECT_ZONE)
        val event = getNewDefaultEvent(actions = listOf(click))

        actionExecutor.executeActions(event, ConditionsResults())

        val gestureCaptor = argumentCaptor<GestureDescription>()
        verify(mockAndroidExecutor).dispatchGesture(gestureCaptor.capture())
        assertEquals("Gesture should have 1 stroke", 1, gestureCaptor.lastValue.strokeCount)
    }

    @Test
    fun execute_click_withEllipseZone() = runTest {
        val click = getNewDefaultClickWithZone(1, TEST_ELLIPSE_ZONE)
        val event = getNewDefaultEvent(actions = listOf(click))

        actionExecutor.executeActions(event, ConditionsResults())

        val gestureCaptor = argumentCaptor<GestureDescription>()
        verify(mockAndroidExecutor).dispatchGesture(gestureCaptor.capture())
        assertEquals("Gesture should have 1 stroke", 1, gestureCaptor.lastValue.strokeCount)
    }

    @Test
    fun execute_click_zoneOnly_noPosition() = runTest {
        val click = getNewDefaultClickWithZone(1, TEST_RECT_ZONE, position = null)
        val event = getNewDefaultEvent(actions = listOf(click))

        actionExecutor.executeActions(event, ConditionsResults())

        verify(mockAndroidExecutor).dispatchGesture(anyNotNull())
    }

    @Test
    fun execute_click_zoneAndRandomizeOff() = runTest {
        val noRandomExecutor = ActionExecutor(mockAndroidExecutor, mockProcessingState, randomize = false)
        val click = getNewDefaultClickWithZone(1, TEST_RECT_ZONE, position = null)
        val event = getNewDefaultEvent(actions = listOf(click))

        noRandomExecutor.executeActions(event, ConditionsResults())

        verify(mockAndroidExecutor).dispatchGesture(anyNotNull())
    }

    @Test
    fun execute_swipe_withFromAndToZones() = runTest {
        val swipe = getNewDefaultSwipeWithZones(1, TEST_RECT_ZONE, TEST_ELLIPSE_ZONE)
        val event = getNewDefaultEvent(actions = listOf(swipe))

        actionExecutor.executeActions(event, ConditionsResults())

        val gestureCaptor = argumentCaptor<GestureDescription>()
        verify(mockAndroidExecutor).dispatchGesture(gestureCaptor.capture())
        assertEquals("Gesture should have 1 stroke", 1, gestureCaptor.lastValue.strokeCount)
    }

    @Test
    fun execute_swipe_zoneAndRandomizeOff() = runTest {
        val noRandomExecutor = ActionExecutor(mockAndroidExecutor, mockProcessingState, randomize = false)
        val swipe = getNewDefaultSwipeWithZones(1, TEST_RECT_ZONE, TEST_ELLIPSE_ZONE)
        val event = getNewDefaultEvent(actions = listOf(swipe))

        noRandomExecutor.executeActions(event, ConditionsResults())

        verify(mockAndroidExecutor).dispatchGesture(anyNotNull())
    }
}

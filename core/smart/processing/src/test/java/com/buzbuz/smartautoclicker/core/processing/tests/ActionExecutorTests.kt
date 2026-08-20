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
import com.buzbuz.smartautoclicker.core.common.actions.degradation.DegradationKind
import com.buzbuz.smartautoclicker.core.common.actions.degradation.DegradationReporter
import com.buzbuz.smartautoclicker.core.domain.model.action.Action
import com.buzbuz.smartautoclicker.core.domain.model.action.Click
import com.buzbuz.smartautoclicker.core.domain.model.action.GestureMode
import com.buzbuz.smartautoclicker.core.domain.model.action.Pause
import com.buzbuz.smartautoclicker.core.domain.model.action.RandomZone
import com.buzbuz.smartautoclicker.core.domain.model.action.Swipe
import com.buzbuz.smartautoclicker.core.domain.model.condition.ImageCondition
import com.buzbuz.smartautoclicker.core.domain.model.event.ImageEvent
import com.buzbuz.smartautoclicker.core.processing.data.processor.ActionExecutor
import com.buzbuz.smartautoclicker.core.processing.data.processor.ConditionsResults
import com.buzbuz.smartautoclicker.core.processing.data.processor.state.ProcessingState
import com.buzbuz.smartautoclicker.core.processing.utils.anyNotNull
import com.buzbuz.smartautoclicker.core.processing.domain.SmartProcessingListener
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
    fun execute_sameTrack_dispatchedSeparately() = runTest {
        val firstClick = getNewDefaultClickUserPos(1, trackIndex = TEST_TRACK_1)
        val secondSwipe = getNewDefaultSwipe(2, trackIndex = TEST_TRACK_1)

        actionExecutor.executeActions(
            event = getNewDefaultEvent(actions = listOf(firstClick, secondSwipe)),
            results = ConditionsResults(),
        )

        /*
         * One gesture each, not one gesture holding both. A batch is for presses that
         * happen at the same moment; two presses on one track merely follow each
         * other, and packing them together builds a description spanning the whole
         * sequence. The system turns those into a pointer stream that crashes
         * whichever application receives it.
         */
        val gestureCaptor = argumentCaptor<GestureDescription>()
        verify(mockAndroidExecutor, times(2)).dispatchGesture(gestureCaptor.capture())

        gestureCaptor.allValues.forEach { gesture ->
            assertActionGesture(gesture, expectedStrokeCount = 1, expectedStartTimes = listOf(0L))
        }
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

    /**
     * Hold only runs on an Event set to run in the background. Reaching the ordered loop with it
     * means the action does something other than what it says, and the user's report of that is
     * "I chose Hold and it just tapped" - so it has to be counted, not only logged.
     */
    @Test
    fun execute_holdClick_inOrderedLoop_reportsModeNotHonoured() = runTest {
        val reporter = DegradationReporter()
        val executor = ActionExecutor(
            mockAndroidExecutor, mockProcessingState, randomize = false, degradationReporter = reporter,
        )
        // No duration, which is exactly what a hold looks like: the mode does not ask for one.
        val click = getNewDefaultClickUserPos(1).copy(pressDuration = null, gestureMode = GestureMode.HOLD)

        executor.executeActions(getNewDefaultEvent(actions = listOf(click)), ConditionsResults())

        assertEquals(1, reporter.counts.value[DegradationKind.MODE_NOT_HONOURED])
    }

    /**
     * The whole point of holding a swipe: a floating joystick re-centers under the finger on press, so the direction
     * is the vector between where the press landed and where the contact is now. Pressing at the destination and
     * staying there produces no direction at all, which on screen looks like the character standing still.
     */
    @Test
    fun holdSwipe_pressesAtTheStart_thenTravelsToTheEnd() = runTest {
        mockWhen(mockAndroidExecutor.holdStart(any(), any(), any())).thenReturn(true)
        mockWhen(mockAndroidExecutor.holdMoveTo(any(), any(), any())).thenReturn(true)
        val swipe = getNewDefaultSwipe(1).copy(gestureMode = GestureMode.HOLD)

        assertTrue(actionExecutor.holdSwipe(slot = 10, swipe = swipe))

        inOrder(mockAndroidExecutor) {
            verify(mockAndroidExecutor).holdStart(10, TEST_X1, TEST_Y1)
            verify(mockAndroidExecutor).holdMoveTo(10, TEST_X2, TEST_Y2)
        }
    }

    @Test
    fun holdSwipe_doesNotTravel_whenThePressWasRefused() = runTest {
        mockWhen(mockAndroidExecutor.holdStart(any(), any(), any())).thenReturn(false)
        val swipe = getNewDefaultSwipe(1).copy(gestureMode = GestureMode.HOLD)

        assertFalse(actionExecutor.holdSwipe(slot = 10, swipe = swipe))

        verify(mockAndroidExecutor, never()).holdMoveTo(any(), any(), any())
    }

    @Test
    fun holdSwipe_refuses_whenThePointsAreMissing() = runTest {
        val swipe = getNewDefaultSwipe(1).copy(gestureMode = GestureMode.HOLD, from = null, to = null)

        assertFalse(actionExecutor.holdSwipe(slot = 10, swipe = swipe))

        verify(mockAndroidExecutor, never()).holdStart(any(), any(), any())
    }

    /** The ordinary case must stay quiet, or the count means nothing. */
    @Test
    fun execute_singleClick_reportsNothing() = runTest {
        val reporter = DegradationReporter()
        val executor = ActionExecutor(
            mockAndroidExecutor, mockProcessingState, randomize = false, degradationReporter = reporter,
        )

        executor.executeActions(
            getNewDefaultEvent(actions = listOf(getNewDefaultClickUserPos(1))),
            ConditionsResults(),
        )

        assertTrue(reporter.counts.value.isEmpty())
    }

    // ---- Injected coordinates reported to the live debugging listener ----

    /**
     * Records what the executor says it is about to press.
     *
     * A fake rather than a mock: the assertions are about the contents and the order of the points, which reads far
     * worse through argument captors.
     */
    private class RecordingListener : SmartProcessingListener {
        val reported: MutableList<Pair<Long, List<Point>>> = mutableListOf()

        override fun onEventProcessingCompleted(
            event: com.buzbuz.smartautoclicker.core.domain.model.event.Event,
            fulfilled: Boolean,
            results: List<ProcessedConditionResult>,
        ) = Unit

        override fun onActionExecuted(
            event: com.buzbuz.smartautoclicker.core.domain.model.event.Event,
            action: Action,
            points: List<Point>,
        ) {
            reported.add(action.id.databaseId to points)
        }
    }

    @Test
    fun execute_click_reportsTheSinglePressedPixel() = runTest {
        val listener = RecordingListener()
        val executor = ActionExecutor(
            mockAndroidExecutor, mockProcessingState, randomize = false, progressListener = listener,
        )
        val click = getNewDefaultClickUserPos(1)

        executor.executeActions(getNewDefaultEvent(actions = listOf(click)), ConditionsResults())

        assertEquals(1, listener.reported.size)
        assertEquals(1L, listener.reported[0].first)
        assertEquals(listOf(Point(TEST_X1, TEST_Y1)), listener.reported[0].second)
    }

    /** Order matters: the first point is where it pressed, the second where it let go, and swapping them is silent. */
    @Test
    fun execute_linearSwipe_reportsStartThenEnd() = runTest {
        val listener = RecordingListener()
        val executor = ActionExecutor(
            mockAndroidExecutor, mockProcessingState, randomize = false, progressListener = listener,
        )
        val swipe = getNewDefaultSwipe(1)

        executor.executeActions(getNewDefaultEvent(actions = listOf(swipe)), ConditionsResults())

        assertEquals(1, listener.reported.size)
        assertEquals(
            listOf(Point(TEST_X1, TEST_Y1), Point(TEST_X2, TEST_Y2)),
            listener.reported[0].second,
        )
    }

    /** A zigzag draws seven vertices; the answer to "where did it press and let go" is still two points. */
    @Test
    fun execute_zigzagSwipe_reportsOnlyTheTwoEnds() = runTest {
        val listener = RecordingListener()
        val executor = ActionExecutor(
            mockAndroidExecutor, mockProcessingState, randomize = false, progressListener = listener,
        )
        val swipe = getNewDefaultSwipe(1).copy(swipeType = Swipe.SwipeType.ZIGZAG)

        executor.executeActions(getNewDefaultEvent(actions = listOf(swipe)), ConditionsResults())

        assertEquals(2, listener.reported[0].second.size)
        assertEquals(Point(TEST_X1, TEST_Y1), listener.reported[0].second.first())
    }

    /** The matrix row "Debugging off -- no callback, no allocation": the null listener is the whole mechanism. */
    @Test
    fun execute_withNoListener_reportsNothing() = runTest {
        val listener = RecordingListener()
        val executor = ActionExecutor(
            mockAndroidExecutor, mockProcessingState, randomize = false, progressListener = null,
        )

        executor.executeActions(
            getNewDefaultEvent(actions = listOf(getNewDefaultClickUserPos(1), getNewDefaultSwipe(2))),
            ConditionsResults(),
        )

        assertTrue(listener.reported.isEmpty())
    }

    /** A click with no detection to aim at presses nothing, so it must not claim a pixel either. */
    @Test
    fun execute_clickOnMissingCondition_reportsNothing() = runTest {
        val listener = RecordingListener()
        val executor = ActionExecutor(
            mockAndroidExecutor, mockProcessingState, randomize = false, progressListener = listener,
        )
        val click = getNewDefaultClickCondition(1, conditionId = 404L)
        val event = getNewDefaultEvent(operator = AND, actions = listOf(click))

        executor.executeActions(event, ConditionsResults())

        assertTrue(listener.reported.isEmpty())
    }
}

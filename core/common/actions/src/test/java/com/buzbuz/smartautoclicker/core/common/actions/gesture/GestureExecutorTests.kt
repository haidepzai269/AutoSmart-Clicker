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
package com.buzbuz.smartautoclicker.core.common.actions.gesture

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.GestureResultCallback
import android.accessibilityservice.GestureDescription
import android.os.Build

import androidx.test.ext.junit.runners.AndroidJUnit4

import io.mockk.every
import io.mockk.mockk

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Tests for the cancellation and continuation safety of [GestureExecutor].
 *
 * mockk is used rather than Mockito because AccessibilityService.dispatchGesture is final.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.Q])
class GestureExecutorTests {

    private lateinit var mockService: AccessibilityService
    private lateinit var mockGesture: GestureDescription
    private lateinit var gestureExecutor: GestureExecutor

    /** Callbacks captured from the service, so a test decides when a gesture completes. */
    private val pendingCallbacks: MutableList<GestureResultCallback> = mutableListOf()

    @Before
    fun setUp() {
        pendingCallbacks.clear()
        gestureExecutor = GestureExecutor()

        mockGesture = mockk(relaxed = true)
        mockService = mockk(relaxed = true)
        givenServiceAcceptsGestures()
    }

    private fun givenServiceAcceptsGestures() {
        every { mockService.dispatchGesture(any(), any(), any()) } answers {
            pendingCallbacks.add(secondArg())
            true
        }
    }

    @Test
    fun cancel_whilePending_resumesImmediately() = runTest {
        val dispatchJob = launch { gestureExecutor.dispatchGesture(mockService, mockGesture) }
        advanceUntilIdle()

        assertEquals("Gesture should have been dispatched", 1, pendingCallbacks.size)
        assertTrue("Dispatch should still be waiting for its result", dispatchJob.isActive)

        // The gesture result never arrives: this is the shutdown case, where the engine cancels the
        // processing job while a gesture is in flight.
        dispatchJob.cancel()
        advanceUntilIdle()

        assertTrue("Cancelling must complete the dispatch, not wait for the gesture result", dispatchJob.isCompleted)
        assertTrue("Job should be cancelled", dispatchJob.isCancelled)
    }

    @Test
    fun cancelAndJoin_whilePending_doesNotHang() = runTest {
        val dispatchJob = launch { gestureExecutor.dispatchGesture(mockService, mockGesture) }
        advanceUntilIdle()
        assertEquals("Gesture should have been dispatched", 1, pendingCallbacks.size)

        // Mirrors DetectorEngine.stopDetection(), which cancels then joins the processing job.
        val joined = withTimeoutOrNull(JOIN_TIMEOUT_MS) {
            dispatchJob.cancel()
            dispatchJob.join()
            true
        }

        assertNotNull("cancelAndJoin must not hang when no gesture result ever arrives", joined)
    }

    @Test
    fun dispatch_whilePreviousPending_resumesPreviousOne() = runTest {
        val firstResult = CompletableDeferred<Boolean>()
        val firstJob = launch { firstResult.complete(gestureExecutor.dispatchGesture(mockService, mockGesture)) }
        advanceUntilIdle()
        assertFalse("First dispatch must still be pending", firstResult.isCompleted)

        // A second dispatch starts before the first one got its result. The first coroutine must not
        // be left suspended forever, or whoever joins it deadlocks.
        val secondJob = launch { gestureExecutor.dispatchGesture(mockService, mockGesture) }
        advanceUntilIdle()

        assertTrue("Previous dispatch must be resumed, not dropped", firstResult.isCompleted)
        assertEquals("A dropped gesture is an error, not a success", false, firstResult.getCompleted())

        firstJob.cancel()
        secondJob.cancel()
    }

    @Test
    fun dispatch_resultCompleted_returnsTrue() = runTest {
        val result = async { gestureExecutor.dispatchGesture(mockService, mockGesture) }
        advanceUntilIdle()

        pendingCallbacks.single().onCompleted(mockGesture)
        advanceUntilIdle()

        assertEquals(true, result.await())
    }

    @Test
    fun dispatch_resultCancelledByService_returnsTrue() = runTest {
        val result = async { gestureExecutor.dispatchGesture(mockService, mockGesture) }
        advanceUntilIdle()

        // A gesture cancelled by the system is not an executor error: the engine keeps going.
        pendingCallbacks.single().onCancelled(mockGesture)
        advanceUntilIdle()

        assertEquals(true, result.await())
    }

    @Test
    fun staleResultAfterCancellation_keepsExecutorUsable() = runTest {
        val dispatchJob = launch { gestureExecutor.dispatchGesture(mockService, mockGesture) }
        advanceUntilIdle()
        dispatchJob.cancel()
        advanceUntilIdle()

        // The result of the cancelled gesture arrives late: it must not throw nor break the executor.
        pendingCallbacks.single().onCompleted(mockGesture)
        advanceUntilIdle()

        val result = async { gestureExecutor.dispatchGesture(mockService, mockGesture) }
        advanceUntilIdle()
        pendingCallbacks.last().onCompleted(mockGesture)
        advanceUntilIdle()

        assertEquals("Executor must stay usable after a cancellation", true, result.await())
    }

    @Test
    fun dispatch_serviceThrows_returnsFalse() = runTest {
        every { mockService.dispatchGesture(any(), any(), any()) } throws RuntimeException("System is not responsive")

        val result = async { gestureExecutor.dispatchGesture(mockService, mockGesture) }
        advanceUntilIdle()

        assertEquals(false, result.await())
        assertNull("No callback should have been registered", pendingCallbacks.firstOrNull())
    }
}

private const val JOIN_TIMEOUT_MS = 5_000L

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
package com.buzbuz.smartautoclicker.core.common.actions.degradation

import android.os.Build

import androidx.test.ext.junit.runners.AndroidJUnit4

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config


/** Tests for [DegradationReporter]. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.Q])
class DegradationReporterTests {

    private lateinit var reporter: DegradationReporter

    @Before
    fun setUp() {
        reporter = DegradationReporter()
    }

    @Test
    fun counts_startEmpty() {
        assertTrue(reporter.counts.value.isEmpty())
    }

    @Test
    fun report_countsPerKind() {
        reporter.report(DegradationKind.HOLD_UNAVAILABLE)
        reporter.report(DegradationKind.HOLD_UNAVAILABLE)
        reporter.report(DegradationKind.MODE_NOT_HONOURED)

        assertEquals(2, reporter.counts.value[DegradationKind.HOLD_UNAVAILABLE])
        assertEquals(1, reporter.counts.value[DegradationKind.MODE_NOT_HONOURED])
    }

    /** Absent rather than zero: a report should say nothing about what never happened. */
    @Test
    fun report_leavesOtherKindsAbsent() {
        reporter.report(DegradationKind.HOLD_UNAVAILABLE)

        assertNull(reporter.counts.value[DegradationKind.PRECISE_INJECTION_UNAVAILABLE])
    }

    @Test
    fun reset_clearsEverything() {
        reporter.report(DegradationKind.PRECISE_INJECTION_UNAVAILABLE)
        reporter.reset()

        assertTrue(reporter.counts.value.isEmpty())
    }

    /**
     * The ordered loop and every background lane report at once, and a plain read-modify-write on
     * a map would silently drop some of it. Losing counts here would understate exactly the thing
     * the reporter exists to measure.
     */
    @Test
    fun report_isSafeFromManyCoroutinesAtOnce() = runTest {
        val reportsPerCoroutine = 200
        val coroutineCount = 8

        (0 until coroutineCount)
            .map {
                async {
                    repeat(reportsPerCoroutine) { reporter.report(DegradationKind.PRECISE_INJECTION_UNAVAILABLE) }
                }
            }
            .awaitAll()

        assertEquals(
            coroutineCount * reportsPerCoroutine,
            reporter.counts.value[DegradationKind.PRECISE_INJECTION_UNAVAILABLE],
        )
    }

    /**
     * Guard for the rule that every kind must have a place in the running code that reports it and
     * a test driving that place. Adding an entry here fails until both exist:
     *
     * - PRECISE_INJECTION_UNAVAILABLE, HOLD_UNAVAILABLE: AndroidActionExecutorImpl, on the
     *   dispatch and hold paths.
     * - MODE_NOT_HONOURED: ActionExecutor.fallbackDurationFor, covered by ActionExecutorTests.
     * - ACCESSIBILITY_ACTION_UNAVAILABLE: AndroidActionExecutorImpl, on the three paths that have no
     *   root equivalent, covered by AndroidActionExecutorImplTests.
     * - GESTURE_DROPPED: AndroidActionExecutorImpl.dispatchGesture, when neither path took it,
     *   covered by AndroidActionExecutorImplTests.
     *
     * A capability the app simply cannot offer does not belong in the enum. A gesture longer than
     * GESTURE_DURATION_MAX_VALUE, for instance, is refused by the input filter on the duration
     * field, so nothing ever silently shortens one and there is nothing to report.
     */
    @Test
    fun everyKindIsAccountedFor() {
        assertEquals(
            "A DegradationKind was added or removed. Add or remove the reporting site and its " +
                    "test, then update this count.",
            5,
            DegradationKind.entries.size,
        )
    }
}

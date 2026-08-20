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
package com.buzbuz.smartautoclicker.core.settings.autostop

import android.os.Build

import androidx.test.ext.junit.runners.AndroidJUnit4

import com.buzbuz.smartautoclicker.core.settings.SettingsRepository

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Tests for the countdown that closes the app after a while.
 *
 * Time is driven by hand rather than waited on: the countdown compares two readings of a monotonic clock, so a test
 * that only advanced the coroutine clock would prove nothing about the arithmetic that actually decides expiry.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.Q])
class AutoStopTimerTests {

    private var fakeClockMs: Long = 0L

    /**
     * Advances the coroutine clock and the monotonic clock together, one tick at a time.
     *
     * One step at a time and not one jump, because the countdown measures elapsed time between ticks: jumping both
     * clocks at once would hand the very first tick the whole duration and hide anything the loop gets wrong.
     */
    private fun TestScope.advanceBoth(durationMs: Long) {
        repeat((durationMs / TICK_MS).toInt()) {
            fakeClockMs += TICK_MS
            advanceTimeBy(TICK_MS)
            runCurrent()
        }
    }

    /**
     * Runs a test against a timer, and always disarms it.
     *
     * The countdown reschedules itself forever, so a timer left armed keeps the virtual clock permanently busy and
     * the test never returns.
     */
    private fun timerTest(selectedDurationMs: Long, body: suspend TestScope.(AutoStopTimer) -> Unit) = runTest {
        fakeClockMs = 0L
        val timer = AutoStopTimer(
            settingsRepository = FakeSettingsRepository(selectedDurationMs),
            // Unconfined so that starting the countdown reads the clock right away, like the real dispatcher does.
            coroutineScope = TestScope(UnconfinedTestDispatcher(testScheduler)),
            elapsedRealtimeMs = { fakeClockMs },
        )

        try {
            body(timer)
        } finally {
            timer.disarm()
        }
    }

    private fun TestScope.collectExpiries(timer: AutoStopTimer): List<Unit> {
        val expiries = mutableListOf<Unit>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            timer.expired.collect { expiries.add(it) }
        }
        return expiries
    }

    @Test
    fun timerIsNotArmed_whenTheUserPickedNoTimer() = timerTest(NO_AUTO_STOP) { timer ->

        timer.arm()

        assertFalse(timer.isArmed)
        assertNull(timer.remainingMs.value)
    }

    @Test
    fun arm_setsTheRemainingTimeToThePickedDuration() = timerTest(THIRTY_MINUTES_MS) { timer ->

        timer.arm()

        assertTrue(timer.isArmed)
        assertEquals(THIRTY_MINUTES_MS, timer.remainingMs.value)
    }

    /** The setting is written asynchronously, so a caller that just changed it must be able to pass the new value. */
    @Test
    fun arm_usesTheExplicitDuration_overTheStoredOne() = timerTest(THIRTY_MINUTES_MS) { timer ->

        timer.arm(durationMs = ONE_MINUTE_MS)

        assertEquals(ONE_MINUTE_MS, timer.remainingMs.value)
    }

    @Test
    fun remainingTimeDoesNotMove_whileTheScenarioIsNotRunning() = timerTest(ONE_MINUTE_MS) { timer ->
        timer.arm()

        advanceBoth(30_000L)

        assertEquals(ONE_MINUTE_MS, timer.remainingMs.value)
    }

    @Test
    fun remainingTimeGoesDown_whileTheScenarioRuns() = timerTest(ONE_MINUTE_MS) { timer ->
        timer.arm()
        timer.setRunning(true)

        advanceBoth(10_000L)

        assertEquals(50_000L, timer.remainingMs.value)
    }

    /** "Run for 30 minutes", not "close in 30 minutes": a pause has to hold the count where it is. */
    @Test
    fun pausingTheScenario_holdsTheCountdown() = timerTest(ONE_MINUTE_MS) { timer ->
        timer.arm()
        timer.setRunning(true)
        advanceBoth(10_000L)

        timer.setRunning(false)
        advanceBoth(30_000L)

        assertEquals(50_000L, timer.remainingMs.value)
    }

    @Test
    fun resumingTheScenario_continuesFromWhereItStopped() = timerTest(ONE_MINUTE_MS) { timer ->
        timer.arm()
        timer.setRunning(true)
        advanceBoth(10_000L)
        timer.setRunning(false)
        advanceBoth(30_000L)

        timer.setRunning(true)
        advanceBoth(10_000L)

        assertEquals(40_000L, timer.remainingMs.value)
    }

    @Test
    fun expiry_isReportedOnce_whenTheTimeIsUp() = timerTest(TEN_SECONDS_MS) { timer ->
        val expiries = collectExpiries(timer)

        timer.arm()
        timer.setRunning(true)
        advanceBoth(TEN_SECONDS_MS + 1_000L)

        assertEquals(1, expiries.size)
    }

    @Test
    fun expiry_disarmsTheTimer() = timerTest(TEN_SECONDS_MS) { timer ->
        timer.arm()
        timer.setRunning(true)

        advanceBoth(TEN_SECONDS_MS + 1_000L)

        assertFalse(timer.isArmed)
        assertNull(timer.remainingMs.value)
    }

    /** A timer surviving a shutdown would fire into a dead service, which is how ghost contacts get left behind. */
    @Test
    fun disarm_stopsTheCountdownForGood() = timerTest(TEN_SECONDS_MS) { timer ->
        val expiries = collectExpiries(timer)
        timer.arm()
        timer.setRunning(true)
        advanceBoth(2_000L)

        timer.disarm()
        advanceBoth(60_000L)

        assertFalse(timer.isArmed)
        assertTrue("The timer fired after being disarmed", expiries.isEmpty())
    }

    @Test
    fun addTime_pushesTheShutdownFurtherAway() = timerTest(ONE_MINUTE_MS) { timer ->
        timer.arm()
        timer.setRunning(true)
        advanceBoth(10_000L)

        timer.addTime(extraMs = 30_000L)

        assertEquals(80_000L, timer.remainingMs.value)
    }

    @Test
    fun addTime_doesNothing_whenNoTimerIsArmed() = timerTest(NO_AUTO_STOP) { timer ->
        timer.arm()

        timer.addTime()

        assertNull(timer.remainingMs.value)
    }

    /** setRunning is called on every state change of the scenario; it must not stack countdowns. */
    @Test
    fun setRunningTwice_doesNotDoubleTheCountdownSpeed() = timerTest(ONE_MINUTE_MS) { timer ->
        timer.arm()
        timer.setRunning(true)
        timer.setRunning(true)

        advanceBoth(10_000L)

        assertEquals(50_000L, timer.remainingMs.value)
    }

    @Test
    fun setRunning_doesNothing_whenNoTimerIsArmed() = timerTest(NO_AUTO_STOP) { timer ->
        timer.arm()

        timer.setRunning(true)
        advanceBoth(60_000L)

        assertNull(timer.remainingMs.value)
    }

    private companion object {
        private const val TICK_MS = 1_000L
        private const val TEN_SECONDS_MS = 10_000L
        private const val ONE_MINUTE_MS = 60_000L
        private const val THIRTY_MINUTES_MS = 30 * 60_000L
    }
}

/** Only the auto stop duration matters here; everything else answers with whatever keeps the compiler happy. */
private class FakeSettingsRepository(private val autoStopDuration: Long) : SettingsRepository {

    override val autoStopDurationMsFlow: Flow<Long> = MutableStateFlow(autoStopDuration)
    override fun autoStopDurationMs(): Long = autoStopDuration
    override suspend fun awaitAutoStopDurationMs(): Long = autoStopDuration
    override fun setAutoStopDurationMs(durationMs: Long) = Unit

    override val isLegacyActionUiEnabledFlow: Flow<Boolean> = MutableStateFlow(false)
    override fun isLegacyActionUiEnabled(): Boolean = false
    override fun toggleLegacyActionUi() = Unit

    override val isLegacyNotificationUiEnabledFlow: Flow<Boolean> = MutableStateFlow(false)
    override fun isLegacyNotificationUiEnabled(): Boolean = false
    override fun toggleLegacyNotificationUi() = Unit

    override val isEntireScreenCaptureForcedFlow: Flow<Boolean> = MutableStateFlow(false)
    override fun isEntireScreenCaptureForced(): Boolean = false
    override fun toggleForceEntireScreenCapture() = Unit

    override val isFilterScenarioUiEnabledFlow: Flow<Boolean> = MutableStateFlow(false)
    override fun isFilterScenarioUiEnabled(): Boolean = false
    override fun toggleFilterScenarioUi() = Unit

    override val isInputBlockWorkaroundEnabledFlow: Flow<Boolean> = MutableStateFlow(false)
    override fun isInputBlockWorkaroundEnabled(): Boolean = false
    override fun toggleInputBlockWorkaround() = Unit

    override val isRootInputEnabledFlow: Flow<Boolean> = MutableStateFlow(true)
    override fun isRootInputEnabled(): Boolean = true
    override fun toggleRootInput() = Unit

    override val lastKnownRootAvailabilityFlow: Flow<Boolean?> = MutableStateFlow(null)
    override fun lastKnownRootAvailability(): Boolean? = null
    override fun setLastKnownRootAvailability(available: Boolean) = Unit

    override val isRootInputUsableFlow: Flow<Boolean?> = MutableStateFlow(null)
    override fun isRootInputUsable(): Boolean? = null

    override val isAccessibilityFreeModeEnabledFlow: Flow<Boolean> = MutableStateFlow(false)
    override fun isAccessibilityFreeModeEnabled(): Boolean = false
    override fun toggleAccessibilityFreeMode() = Unit

    override val installSeedFlow: Flow<Long> = MutableStateFlow(0L)
    override fun installSeed(): Long = 0L

    override fun isDegradationWarningDismissed(): Boolean = false
    override fun setDegradationWarningDismissed() = Unit
}

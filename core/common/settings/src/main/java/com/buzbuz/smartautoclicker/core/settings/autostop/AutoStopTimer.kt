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

import android.os.SystemClock
import android.util.Log

import com.buzbuz.smartautoclicker.core.settings.SettingsRepository

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

import javax.inject.Inject
import javax.inject.Singleton

/** No timer. Also the default: nobody wants the app to close itself unless they asked for it. */
const val NO_AUTO_STOP: Long = 0L

/** Durations offered to the user, in milliseconds. The first one is "off". */
val AUTO_STOP_DURATIONS_MS: List<Long> = listOf(
    NO_AUTO_STOP,
    15 * 60 * 1000L,
    30 * 60 * 1000L,
    60 * 60 * 1000L,
    2 * 60 * 60 * 1000L,
    4 * 60 * 60 * 1000L,
)

/** How much time the "add time" action grants. */
const val AUTO_STOP_EXTRA_TIME_MS: Long = 15 * 60 * 1000L

/**
 * Counts down the time a scenario is allowed to run, and says when it is up.
 *
 * The count runs on *running* time only: pausing a scenario holds the countdown where it is, because the user asked
 * for "run for 30 minutes", not "close in 30 minutes whatever happens".
 *
 * It is a plain coroutine [delay], which is accurate while the device is awake and drifts once it sleeps deeply. That
 * is a deliberate trade for the emulator this is built for, where deep sleep does not happen; on a phone left to doze,
 * expect the shutdown to land late. Moving to `AlarmManager.setExactAndAllowWhileIdle` is the fix when that matters.
 *
 * This object only reports expiry. It never stops anything itself: tearing the app down is the service's job, and
 * splitting it that way keeps the single shutdown path that has already been debugged.
 */
@Singleton
class AutoStopTimer internal constructor(
    private val settingsRepository: SettingsRepository,
    private val coroutineScope: CoroutineScope,
    /** Monotonic clock, in milliseconds. A parameter so tests can drive the countdown without waiting for it. */
    private val elapsedRealtimeMs: () -> Long,
) {

    @Inject constructor(settingsRepository: SettingsRepository) : this(
        settingsRepository = settingsRepository,
        coroutineScope = CoroutineScope(Dispatchers.Default + SupervisorJob()),
        elapsedRealtimeMs = SystemClock::elapsedRealtime,
    )

    /** Ticks down the remaining time while the scenario runs. Null when no timer is armed. */
    @Volatile private var countdownJob: Job? = null

    /**
     * Which countdown is the current one.
     *
     * Cancelling a coroutine is cooperative and writing a StateFlow is not a cancellation point, so a tick that has
     * already woken from its delay still runs to completion after its replacement started. Both would then subtract
     * their own measured elapsed time from the same remaining value, and the countdown would run at double speed --
     * visible as a timer closing the app at half the duration asked for. A tick that is no longer the current
     * generation drops what it measured instead.
     */
    @Volatile private var generation: Int = 0

    private val _remainingMs: MutableStateFlow<Long?> = MutableStateFlow(null)
    /** Time left before the shutdown, in milliseconds. Null when no timer is armed. */
    val remainingMs: StateFlow<Long?> = _remainingMs

    private val _expired: MutableSharedFlow<Unit> = MutableSharedFlow(extraBufferCapacity = 1)
    /** Emits once when the countdown reaches zero. */
    val expired: SharedFlow<Unit> = _expired

    /** True while a timer is armed, whether it is currently counting or held by a pause. */
    val isArmed: Boolean
        get() = _remainingMs.value != null

    /**
     * Arm from the stored setting, waiting for it to actually be read.
     *
     * The cached value seeds at "no timer" and is filled in asynchronously, so a scenario started early enough --
     * from the quick settings tile right after the service comes up, typically -- armed with the seed and ran with
     * no timer at all, while the menu went on showing the duration the user had chosen.
     */
    suspend fun armFromSettings(): Unit = arm(settingsRepository.awaitAutoStopDurationMs())

    /**
     * Arm the timer with the duration the user picked.
     * Does nothing when the user picked no timer, so that starting a scenario never surprises them.
     *
     * The duration is a parameter rather than always read from the settings, because the setting is persisted
     * asynchronously: a caller that has just written a new choice would otherwise arm with the previous one.
     */
    fun arm(durationMs: Long = settingsRepository.autoStopDurationMs()) {
        val duration = durationMs
        if (duration <= NO_AUTO_STOP) {
            disarm()
            return
        }

        Log.i(TAG, "Arming the auto stop timer for ${duration / 1000}s")
        generation++
        countdownJob?.cancel()
        countdownJob = null
        _remainingMs.value = duration
    }

    /** Drop the timer. Called on every shutdown, so a new run always starts from a clean count. */
    fun disarm() {
        generation++
        countdownJob?.cancel()
        countdownJob = null
        _remainingMs.value = null
    }

    /**
     * Start or hold the countdown.
     * Called with whatever the scenario is doing, so the remaining time only decreases while it actually runs.
     */
    fun setRunning(isRunning: Boolean) {
        if (!isArmed) return

        if (!isRunning) {
            generation++
            countdownJob?.cancel()
            countdownJob = null
            return
        }

        if (countdownJob?.isActive == true) return
        val current = ++generation
        countdownJob = coroutineScope.launch { countdown(current) }
    }

    /** Grant more time. Useful right before the shutdown, when the user is not done after all. */
    fun addTime(extraMs: Long = AUTO_STOP_EXTRA_TIME_MS) {
        val remaining = _remainingMs.value ?: return
        _remainingMs.value = remaining + extraMs
    }

    private suspend fun countdown(ownGeneration: Int) {
        var lastTickAt = elapsedRealtimeMs()

        while (true) {
            delay(TICK_INTERVAL_MS)
            // Someone re-armed, paused or disarmed while this tick was asleep: whatever it measured belongs to a
            // countdown that no longer exists.
            if (ownGeneration != generation) return

            // Measured, not assumed: delay only promises "at least", and a busy device makes it longer.
            val now = elapsedRealtimeMs()
            val elapsed = now - lastTickAt
            lastTickAt = now

            val remaining = (_remainingMs.value ?: return) - elapsed
            if (remaining > 0) {
                _remainingMs.value = remaining
                continue
            }

            Log.i(TAG, "Auto stop timer expired, requesting the shutdown")
            _remainingMs.value = null
            countdownJob = null
            _expired.tryEmit(Unit)
            return
        }
    }

    private companion object {
        private const val TAG = "AutoStopTimer"
        /** Fine enough for a readable countdown, coarse enough to stay invisible in battery terms. */
        private const val TICK_INTERVAL_MS = 1_000L
    }
}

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
package com.buzbuz.smartautoclicker.core.processing.data.processor.lane

import android.util.Log

import com.buzbuz.smartautoclicker.core.domain.model.action.Action
import com.buzbuz.smartautoclicker.core.domain.model.action.Click
import com.buzbuz.smartautoclicker.core.domain.model.action.GestureMode
import com.buzbuz.smartautoclicker.core.domain.model.action.Swipe
import com.buzbuz.smartautoclicker.core.domain.model.event.ImageEvent
import com.buzbuz.smartautoclicker.core.processing.data.processor.ActionExecutor
import com.buzbuz.smartautoclicker.core.processing.data.processor.ConditionsResults

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

import kotlin.random.Random

/**
 * Runs one background event outside the ordered event loop.
 *
 * The loop stays the only thing allowed to look at the screen: it feeds
 * [onFrame] every frame and the lane only injects. That is not a simplification
 * but a constraint -- the image detector owns the frame bitmap for the duration
 * of a pass, and a lane reaching into it would pull the bitmap out from under
 * the loop.
 *
 * @param slotIndex this lane's place in the queue for a contact slot, resolved
 * against what the injection path offers at the moment the lane starts. Resolved
 * then rather than up front because the root backend starts lazily, on the first
 * injection: asking it earlier answers "no slots at all" and quietly demotes
 * every hold to a repeat.
 */
internal class BackgroundLane(
    val event: ImageEvent,
    private val slotIndex: Int,
    private val executor: ActionExecutor,
    private val scope: CoroutineScope,
    missesBeforeStop: Int = DEFAULT_MISSES_BEFORE_STOP,
) {

    private val gate: BackgroundLaneGate = BackgroundLaneGate(missesBeforeStop)

    /**
     * The action driving a held contact, if this lane holds rather than repeats.
     *
     * A swipe counts as much as a click: a click holds one point, a swipe presses at its start and stays at its end.
     * Only the click was honoured at first, which made a swipe set to hold fall through to the repeat path and replay
     * the whole swipe over and over, while the mode dropdown kept saying Hold.
     */
    private val holdAction: Action? = event.actions.firstOrNull { action ->
        when (action) {
            is Click -> action.gestureMode == GestureMode.HOLD
            is Swipe -> action.gestureMode == GestureMode.HOLD
            else -> false
        }
    }

    /**
     * Whether this lane replays its actions for as long as the condition holds.
     *
     * Spam is what asks for a repeat, and it says so on the action itself. An event whose actions are all plain
     * single ones asked to run once when its condition appears -- running it in the background changes *where* it
     * runs, not *how many times*. Repeating those anyway was the only thing on offer, which left a two action
     * sequence with nowhere to go: holding drops everything after the first action, and repeating fires the whole
     * sequence again and again for as long as the condition stays on screen.
     */
    private val repeatsWhileRunning: Boolean = backgroundLaneRepeats(event.actions)

    private var job: Job? = null

    /** Slot this lane took when it started, held until it stops. */
    private var slot: Int? = null


    /**
     * Guards the start and stop pair.
     *
     * Both are driven from the processing loop but do their work on the lane scope,
     * so a stop still winding down while the next frame starts the lane again would
     * have the old stop cancel the new job and leave the lane silently dead.
     */
    private val lifecycleLock: Mutex = Mutex()

    /**
     * Latest results the ordered loop published for this event.
     *
     * Read from the lane coroutine and written from the processing loop, hence the
     * volatile: the lane needs the newest position it can get, not a consistent
     * one, and a stale target is corrected on the next frame anyway.
     */
    @Volatile private var latestResults: ConditionsResults? = null

    val isRunning: Boolean
        get() = gate.isRunning

    /**
     * Feed one frame of detection. Returns without waiting: whatever the lane does
     * next happens on its own coroutine, so the loop is never held up by it.
     */
    fun onFrame(conditionFulfilled: Boolean, eventEnabled: Boolean, results: ConditionsResults?) {
        if (conditionFulfilled) latestResults = results

        when (gate.onFrame(conditionFulfilled, eventEnabled)) {
            BackgroundLaneGate.Transition.START -> start()
            BackgroundLaneGate.Transition.STOP -> stop()
            BackgroundLaneGate.Transition.CONTINUE, BackgroundLaneGate.Transition.IDLE -> Unit
        }
    }

    suspend fun onScenarioStopped() {
        if (gate.onScenarioStopped() == BackgroundLaneGate.Transition.STOP) stopAndJoin()
    }

    private fun start() {
        scope.launch {
            /*
             * Resolved outside the lock, and asked again on every start rather than
             * cached: the injection path that can hold a contact comes up in the
             * background, so an early "no slots" says it is not ready yet, not that
             * it never will be. The query itself no longer waits for it.
             */
            val takenSlot = executor.holdSlots().elementAtOrNull(slotIndex)

            lifecycleLock.withLock {
                slot = takenSlot

                if (holdAction != null && takenSlot == null) {
                    Log.w(TAG, "Lane '${event.name}' wants to hold but no slot is available, repeating instead")
                }
                Log.d(TAG, "Lane '${event.name}' started on slot $takenSlot")

                // Cancelled, not overwritten: resolving a slot can park this start for seconds while the injection
                // path comes up, long enough for a stop and another start to arrive behind it. An overwritten job
                // keeps running with nothing left holding a reference to it, so the gate can never stop it again.
                job?.cancel()
                job = scope.launch {
                    when {
                        holdAction != null && takenSlot != null -> runHold(takenSlot, holdAction)
                        repeatsWhileRunning -> runRepeat()
                        else -> runOnce()
                    }
                }
            }
        }
    }

    private fun stop() {
        scope.launch { stopAndJoin() }
    }

    private suspend fun stopAndJoin(): Unit = lifecycleLock.withLock {
        Log.d(TAG, "Lane '${event.name}' stopped")

        // Cancelled rather than asked to finish: the gesture in flight is awaited by
        // the coroutine itself, so cancellation lands between gestures, never inside
        // one. A held contact is not covered by that and is released explicitly.
        job?.cancelAndJoin()
        job = null

        slot?.let { held -> executor.releaseHold(held) }
        slot = null
    }

    /** Press once, then keep the contact alive until the lane is stopped. */
    private suspend fun runHold(slot: Int, action: Action) {
        val pressed = when (action) {
            is Click -> executor.holdClick(slot, event, action, latestResults)
            is Swipe -> executor.holdSwipe(slot, action)
            else -> false
        }

        if (!pressed) {
            Log.w(TAG, "Lane '${event.name}' could not hold, the injection path refused")
            return
        }

        // The lane's own job, not the scope: cancelling this lane leaves the scope
        // running for the others, and the loop must end with it rather than with them.
        while (currentCoroutineContext().isActive) {
            // Checked rather than fired and forgotten: the contact can be gone without this lane doing anything --
            // the daemon's watchdog lifts it, an abort takes the daemon down. Looping on a contact that no longer
            // exists is the worst outcome available, because the lane then does nothing at all for the whole run
            // while still looking healthy.
            if (!executor.keepHoldAlive(slot)) {
                Log.w(TAG, "Lane '${event.name}' lost its held contact, repeating instead")
                runRepeat()
                return
            }

            // Waited here rather than inside the injection: this delay is cancellable,
            // and the read the injection waits on is not.
            delay(executor.nextKeepAliveDelayMs())
        }
    }

    /**
     * Run the event's actions once, in order, and leave the lane idle afterwards.
     *
     * This is what "run in background" means for an ordinary event: the same single pass through the action list the
     * ordered loop would have done, moved off the loop so a long press stops making the app blind while it runs.
     * Measured on the device, one such event held the detection loop for 5.6 seconds per firing, 96% of its wall
     * time, while every other event waited.
     *
     * The next run comes when the condition drops and appears again, which is one firing per detection -- the same
     * count the ordered loop produced, rather than the endless replay [runRepeat] performs.
     */
    private suspend fun runOnce() {
        executor.executeActions(event, latestResults)
    }

    /** Replay the event's actions for as long as the lane runs. */
    private suspend fun runRepeat() {
        while (currentCoroutineContext().isActive) {
            executor.executeActions(event, latestResults)

            /*
             * Paced rather than run flat out. Without this the lane spins as fast as
             * the CPU allows: it holds the injection lock almost permanently, starves
             * the ordered loop competing for it, and leaves no suspension point where
             * stopping the scenario can take effect. It is also the wrong behaviour on
             * its own -- no hand taps at CPU speed.
             */
            delay(Random.nextLong(MIN_SPAM_GAP_MS, MAX_SPAM_GAP_MS))
        }
    }
}

/**
 * Gap between two passes of a spam lane, drawn per pass.
 *
 * A placeholder until a capture of someone actually spamming exists: the recorded
 * profile covers a person using the device, whose gaps say nothing about how fast
 * they tap when trying to tap fast.
 */
private const val MIN_SPAM_GAP_MS = 60L
private const val MAX_SPAM_GAP_MS = 140L

/**
 * Whether a background event replays its actions for as long as its condition holds.
 *
 * A named rule rather than a condition buried in a constructor, because getting it wrong is invisible: both answers
 * inject, both look busy in the log, and the only difference is how many times the user's sequence fires. Spam is the
 * mode that asks for a repeat and it says so on the action; everything else runs its list once per detection, exactly
 * as it did in the ordered loop.
 */
internal fun backgroundLaneRepeats(actions: List<Action>): Boolean =
    actions.any { action ->
        when (action) {
            is Click -> action.gestureMode == GestureMode.SPAM
            is Swipe -> action.gestureMode == GestureMode.SPAM
            else -> false
        }
    }

private const val TAG = "BackgroundLane"

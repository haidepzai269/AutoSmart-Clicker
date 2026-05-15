/*
 * Copyright (C) 2023 Kevin Buzeau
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
package com.buzbuz.smartautoclicker.core.dumb.engine

import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.util.Log

import com.buzbuz.smartautoclicker.core.base.workarounds.UnblockGestureScheduler
import com.buzbuz.smartautoclicker.core.base.workarounds.buildUnblockGesture
import com.buzbuz.smartautoclicker.core.common.actions.AndroidActionExecutor
import com.buzbuz.smartautoclicker.core.common.actions.gesture.buildSingleStroke
import com.buzbuz.smartautoclicker.core.common.actions.gesture.line
import com.buzbuz.smartautoclicker.core.common.actions.gesture.moveTo
import com.buzbuz.smartautoclicker.core.common.actions.gesture.ParallelGestureBatchBuilder
import com.buzbuz.smartautoclicker.core.common.actions.utils.getPauseDurationMs
import com.buzbuz.smartautoclicker.core.dumb.domain.model.DumbAction
import com.buzbuz.smartautoclicker.core.dumb.domain.model.Repeatable

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

@Singleton
class DumbActionExecutor @Inject constructor(
    private val androidExecutor: AndroidActionExecutor,
) {

    private val random: Random = Random(System.currentTimeMillis())
    private var randomize: Boolean = false

    private var unblockWorkaroundEnabled: Boolean = false

    private val unblockGestureScheduler: UnblockGestureScheduler? =
        if (unblockWorkaroundEnabled) UnblockGestureScheduler()
        else null

    fun setUnblockWorkaround(isEnabled: Boolean) {
        unblockWorkaroundEnabled = isEnabled
    }

    suspend fun onScenarioLoopFinished() {
        if (unblockGestureScheduler?.shouldTrigger() == true) {
            withContext(Dispatchers.Main) {
                Log.i(TAG, "Injecting unblock gesture")
                androidExecutor.dispatchGesture(
                    GestureDescription.Builder().buildUnblockGesture()
                )
            }
        }
    }

    suspend fun executeDumbAction(action: DumbAction, randomize: Boolean) {
        this.randomize = randomize
        when (action) {
            is DumbAction.DumbClick -> executeDumbClick(action)
            is DumbAction.DumbSwipe -> executeDumbSwipe(action)
            is DumbAction.DumbPause -> executeDumbPause(action)
        }
    }

    suspend fun executeDumbActions(actions: List<DumbAction>, randomize: Boolean) {
        if (actions.isEmpty()) return

        this.randomize = randomize
        val gestureBatchBuilder = ParallelGestureBatchBuilder(random)

        actions.forEach { action ->
            when (action) {
                is DumbAction.DumbClick -> enqueueDumbClick(action, gestureBatchBuilder)
                is DumbAction.DumbSwipe -> enqueueDumbSwipe(action, gestureBatchBuilder)
                is DumbAction.DumbPause -> Unit
            }
        }

        flushGestureBatch(gestureBatchBuilder)
    }

    private suspend fun executeDumbClick(dumbClick: DumbAction.DumbClick) {
        if (dumbClick.isRepeatInfinite) {
            val clickGesture = GestureDescription.Builder().buildSingleStroke(
                path = Path().apply { moveTo(dumbClick.position, random) },
                durationMs = dumbClick.pressDurationMs,
                random = random,
            )

            executeRepeatableGesture(clickGesture, dumbClick)
            return
        }

        executeDumbActions(listOf(dumbClick), randomize)
    }

    private suspend fun executeDumbSwipe(dumbSwipe: DumbAction.DumbSwipe) {
        if (dumbSwipe.isRepeatInfinite) {
            val swipeGesture = GestureDescription.Builder().buildSingleStroke(
                path = Path().apply {
                    line(
                        from = dumbSwipe.fromPosition,
                        to = dumbSwipe.toPosition,
                        random = random,
                    )
                },
                durationMs = dumbSwipe.swipeDurationMs,
                random = random,
            )

            executeRepeatableGesture(swipeGesture, dumbSwipe)
            return
        }

        executeDumbActions(listOf(dumbSwipe), randomize)
    }

    private suspend fun executeDumbPause(dumbPause: DumbAction.DumbPause) {
        delay(dumbPause.pauseDurationMs.getPauseDurationMs(random))
    }

    private suspend fun enqueueDumbClick(
        dumbClick: DumbAction.DumbClick,
        gestureBatchBuilder: ParallelGestureBatchBuilder,
    ) {
        repeat(dumbClick.repeatCount) {
            val clickPath = Path().apply { moveTo(dumbClick.position, random) }

            while (!gestureBatchBuilder.addGesture(dumbClick.trackIndex, clickPath, dumbClick.pressDurationMs)) {
                flushGestureBatch(gestureBatchBuilder)
            }

            gestureBatchBuilder.addDelay(dumbClick.trackIndex, dumbClick.repeatDelayMs)
        }
    }

    private suspend fun enqueueDumbSwipe(
        dumbSwipe: DumbAction.DumbSwipe,
        gestureBatchBuilder: ParallelGestureBatchBuilder,
    ) {
        repeat(dumbSwipe.repeatCount) {
            val swipePath = Path().apply {
                line(
                    from = dumbSwipe.fromPosition,
                    to = dumbSwipe.toPosition,
                    random = random,
                )
            }

            while (!gestureBatchBuilder.addGesture(dumbSwipe.trackIndex, swipePath, dumbSwipe.swipeDurationMs)) {
                flushGestureBatch(gestureBatchBuilder)
            }

            gestureBatchBuilder.addDelay(dumbSwipe.trackIndex, dumbSwipe.repeatDelayMs)
        }
    }

    private suspend fun flushGestureBatch(gestureBatchBuilder: ParallelGestureBatchBuilder) {
        val pendingGestureBatch = gestureBatchBuilder.build() ?: return

        withContext(Dispatchers.Main) {
            androidExecutor.dispatchGesture(pendingGestureBatch.gesture)
        }

        if (pendingGestureBatch.tailDelayMs > 0L) {
            delay(pendingGestureBatch.tailDelayMs)
        }
    }

    private suspend fun executeRepeatableGesture(gesture: GestureDescription, repeatable: Repeatable) {
        repeatable.repeat {
            withContext(Dispatchers.Main) {
                androidExecutor.dispatchGesture(gesture)
            }
        }
    }
}

private const val TAG = "DumbActionExecutor"

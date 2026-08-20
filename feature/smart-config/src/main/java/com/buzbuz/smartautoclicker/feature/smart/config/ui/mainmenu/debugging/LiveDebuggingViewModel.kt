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
import androidx.annotation.DrawableRes
import androidx.lifecycle.ViewModel
import com.buzbuz.smartautoclicker.core.domain.model.action.Action

import com.buzbuz.smartautoclicker.core.domain.model.event.Event
import com.buzbuz.smartautoclicker.core.domain.model.event.ImageEvent
import com.buzbuz.smartautoclicker.core.domain.model.event.TriggerEvent
import com.buzbuz.smartautoclicker.core.smart.debugging.domain.DebuggingRepository
import com.buzbuz.smartautoclicker.core.smart.debugging.domain.model.live.DebugLiveActionExecution
import com.buzbuz.smartautoclicker.core.smart.debugging.domain.model.live.DebugLiveEventOccurrence
import com.buzbuz.smartautoclicker.feature.smart.debugging.ui.dialog.live.uistate.ImageConditionResultUiState
import com.buzbuz.smartautoclicker.feature.smart.debugging.ui.dialog.live.uistate.mapping.toConditionResultsUiState
import com.buzbuz.smartautoclicker.core.smart.debugging.domain.usecase.GetDebugLiveDetectionResultUseCase
import com.buzbuz.smartautoclicker.feature.smart.config.ui.common.model.action.getIconRes
import com.buzbuz.smartautoclicker.feature.smart.config.R

import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import javax.inject.Inject
import kotlin.collections.toMutableList
import kotlin.time.Duration.Companion.milliseconds

class LiveDebuggingViewModel @Inject constructor(
    @ApplicationContext context: Context,
    debuggingRepository: DebuggingRepository,
    debugDetectionResultUseCase: GetDebugLiveDetectionResultUseCase,
) : ViewModel() {

    /** Tells if the current detection is running in debug mode. */
    val isDebugging = debuggingRepository.isLiveDebugging

    /** The info on the last positive detection. */
    val debugLastPositive: Flow<LiveDebuggingUiState?> = debugDetectionResultUseCase
        .invoke(minDisplayDuration = POSITIVE_VALUE_DISPLAY_TIMEOUT_MS)
        .combine(isDebugging) { results, isDebugging -> if (isDebugging) results else null }
        .map { result -> result?.toLastPositiveDebugInfo(context) }

    /**
     * Every Event that matched recently, newest first.
     *
     * [debugLastPositive] can only describe one, so Events matching on the same pass
     * hide each other and the panel shows whichever was processed last.
     */
    /**
     * Where the conditions of the last matching Event were found on screen.
     *
     * Drawn over the screen rather than listed in the panel: reading a rectangle out
     * of a table and finding it on a moving game is not something anyone does mid
     * play, and seeing the box light up where the match happened is the whole point.
     */
    val debugConditionResults: Flow<List<ImageConditionResultUiState>> = debugDetectionResultUseCase
        .invoke(minDisplayDuration = POSITIVE_VALUE_DISPLAY_TIMEOUT_MS)
        .combine(isDebugging) { results, isDebugging -> if (isDebugging) results else null }
        .map { result ->
            (result as? DebugLiveEventOccurrence.Image)?.toConditionResultsUiState() ?: emptyList()
        }

    /**
     * The last gesture of each Event, so a row only ever shows its own coordinates.
     *
     * Coordinates from one Event pinned onto another's row would be worse than no coordinates at all: a number that
     * looks authoritative and describes something else is exactly what makes tuning a zone guesswork.
     */
    private val lastActionPerEvent: Flow<Map<Long, DebugLiveActionExecution>> = debuggingRepository.lastActionPerEvent
        .combine(isDebugging) { executions, isDebugging -> if (isDebugging) executions else emptyMap() }

    /**
     * Ends on [distinctUntilChanged] on purpose.
     *
     * Both sources tick at gesture rate, and combine re-emits the whole list on either. Without this the adapter is
     * handed an identical list several times a second and runs a DiffUtil pass over it each time, for a panel whose
     * contents did not change.
     */
    val debugRecentEvents: Flow<List<LiveDebuggingUiState>> = debuggingRepository.recentEventsFulfilled
        .combine(isDebugging) { results, isDebugging -> if (isDebugging) results else emptyList() }
        .combine(lastActionPerEvent) { results, executions ->
            results.map { result ->
                result.toLastPositiveDebugInfo(
                    context = context,
                    points = executions[result.event.id.databaseId]?.points,
                )
            }
        }
        .distinctUntilChanged()

    /**
     * The pixels to mark on the debug overlay, one emission per gesture, never replayed.
     *
     * Drawn over the screen rather than only listed in the panel, for the same reason the condition boxes are: reading
     * a pair of numbers and locating them on a moving game is not something anyone does mid play.
     *
     * Deliberately not combined with [isDebugging]: combine caches the latest of each source and re-emits when either
     * changes, so gating this way would repaint the previous session's last press the moment debugging came back on.
     * The source only emits while live events are being generated, and the collector is cancelled with the panel.
     */
    val debugActionPoints: Flow<List<Point>> = debuggingRepository.actionExecutions
        .mapNotNull { execution -> execution.points.takeIf { points -> points.isNotEmpty() } }
}

private fun DebugLiveEventOccurrence.toLastPositiveDebugInfo(
    context: Context,
    points: List<Point>? = null,
): LiveDebuggingUiState =
    LiveDebuggingUiState(
        eventId = event.id.databaseId,
        eventIcon = event.getDebugIcon(),
        eventName = event.name,
        eventFulfilledCount = fulfilledCount.toString(),
        eventDuration = context.getDurationText(processingDurationMs),
        actions = event.actions.toActionItems(),
        actionCoordinates = formatPoints(points),
        actionCoordinatesDescription = context.describePoints(points),
    )

private fun List<Action>.toActionItems(): List<LiveDebuggingActionsItem> =
    if (size <= 5) map { action -> LiveDebuggingActionsItem(action.getIconRes()) }
    else subList(0, 4)
        .map { action -> LiveDebuggingActionsItem(action.getIconRes()) }
        .toMutableList()
        .apply { add(LiveDebuggingActionsItem(R.drawable.ic_more)) }

@DrawableRes
private fun Event.getDebugIcon(): Int =
    when (this) {
        is ImageEvent -> R.drawable.ic_condition
        is TriggerEvent -> R.drawable.ic_trigger_event
    }

private fun Context.getDurationText(durationMs: Long): String =
    "$durationMs${getString(R.string.dropdown_label_time_unit_ms)}"

/**
 * The injected pixels, on one line.
 *
 * Not localized and not labelled: the row is 200dp wide and shared with an arrow, and "(120, 340)" is already read as
 * a coordinate in every language this app ships in.
 */
private fun formatPoints(points: List<Point>?): String =
    points?.takeIf { it.isNotEmpty() }
        ?.joinToString(separator = " → ") { point -> "(${point.x}, ${point.y})" }
        ?: ""

/** The same coordinates as a sentence, since the arrow [formatPoints] uses carries the meaning visually only. */
private fun Context.describePoints(points: List<Point>?): String {
    val press = points?.firstOrNull() ?: return ""
    val release = points.getOrNull(1)

    return if (release == null) getString(R.string.content_desc_debug_action_press, press.x, press.y)
    else getString(R.string.content_desc_debug_action_swipe, press.x, press.y, release.x, release.y)
}

/**
 * Delay before removing the last positive result display in debug.
 *
 * Short on purpose: the panel is read while watching the screen it describes, and
 * a value held for over a second describes something that already happened.
 */
private val POSITIVE_VALUE_DISPLAY_TIMEOUT_MS = 300.milliseconds
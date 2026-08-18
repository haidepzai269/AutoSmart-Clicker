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

import android.util.Log

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

import javax.inject.Inject
import javax.inject.Singleton


/**
 * A way in which the app ran something differently from how it was configured.
 *
 * Every entry here must have a place in the running code that reports it, and a test that drives
 * that place. A capability the app merely lacks does not belong: a gesture longer than
 * [com.buzbuz.smartautoclicker.core.common.actions.GESTURE_DURATION_MAX_VALUE], for instance, cannot
 * be configured in the first place, so nothing ever silently shortens one.
 */
enum class DegradationKind {

    /**
     * A gesture took the accessibility path because the root one was not up.
     *
     * It still presses where it was told to, but the timing is the pipeline's rather than ours.
     * Expected, and reported once, on every device without root.
     */
    PRECISE_INJECTION_UNAVAILABLE,

    /**
     * A contact could not be held down, so a background lane could not do its job.
     *
     * Unlike the above there is no second-best here: a hold and a press mean different things to
     * the application being driven, so the caller is refused rather than given the wrong one.
     */
    HOLD_UNAVAILABLE,

    /**
     * An action set to spam or hold ran as a single press.
     *
     * A configuration problem rather than a device one: those modes only run on an Event set to
     * run in the background. Counted here because the symptom the user reports is identical -
     * "I chose Hold and it just tapped".
     */
    MODE_NOT_HONOURED,

    /**
     * Something that only the accessibility API can do was asked for while running without it.
     *
     * Covers the gesture fallback, the global actions (Back, Home, Recents) and writing text on the
     * focused item. Running without that permission is a choice -- it is what keeps the app out of
     * AccessibilityManager.getEnabledAccessibilityServiceList -- so this is the price of the choice
     * rather than a fault, and it has to be visible: without it a scenario that pressed nothing looks
     * like a detection problem instead of a missing capability.
     */
    ACCESSIBILITY_ACTION_UNAVAILABLE,

    /**
     * A gesture was not performed at all, by any path.
     *
     * Only reachable while running without an accessibility service: the evdev path either was not
     * up, refused the gesture, or lost it, and there was nothing left to hand it to. Separate from
     * [ACCESSIBILITY_ACTION_UNAVAILABLE] because this is the one the user feels -- a press that
     * never landed reads exactly like a condition that was never detected, and the two send you
     * looking in completely different places.
     */
    GESTURE_DROPPED,
}


/**
 * Counts what the app did differently from what it was told, so a report can say it plainly.
 *
 * This is the observed side of the story, not the predicted one. The configuration screens warn
 * ahead of time from what is known about the device, and are allowed to be wrong; this counts what
 * actually happened, and is not.
 */
@Singleton
class DegradationReporter @Inject constructor() {

    private val _counts: MutableStateFlow<Map<DegradationKind, Int>> = MutableStateFlow(emptyMap())
    /** How many times each kind happened since the last [reset]. Absent means it never did. */
    val counts: StateFlow<Map<DegradationKind, Int>> = _counts.asStateFlow()

    /**
     * Record one occurrence of [kind].
     *
     * Safe to call from the ordered loop and from every background lane at once, and cheap enough
     * to sit on the dispatch path: one compare-and-set on a tiny map.
     */
    fun report(kind: DegradationKind, detail: String? = null) {
        var isFirst = false

        _counts.update { current ->
            val previous = current[kind] ?: 0
            isFirst = previous == 0
            current + (kind to previous + 1)
        }

        // Only the first one of each kind is logged. A device without root reports
        // PRECISE_INJECTION_UNAVAILABLE on every single gesture, and logging each would push the
        // app past the rate at which Android starts dropping its lines - which has already cost a
        // debugging session, taking the lines that mattered down with it.
        if (isFirst) Log.w(TAG, "Degraded: $kind${detail?.let { " ($it)" } ?: ""}")
    }

    /** Forget everything, so a report reads as "since this scenario started". */
    fun reset() {
        _counts.value = emptyMap()
    }
}

private const val TAG = "DegradationReporter"

package com.buzbuz.smartautoclicker.core.common.actions.gesture

const val GESTURE_TRACK_MIN = 1
const val GESTURE_TRACK_MAX = 4
const val GESTURE_TRACK_DEFAULT = 1

internal fun Int.normalizeGestureTrack(): Int =
    coerceIn(GESTURE_TRACK_MIN, GESTURE_TRACK_MAX)

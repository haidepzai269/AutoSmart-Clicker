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
package com.buzbuz.smartautoclicker.core.detection

import android.graphics.Bitmap
import android.graphics.Rect

/**
 * Detects bitmaps within other bitmaps for conditions detection on the screen.
 * All calls should be made on the same thread.
 */
interface ImageDetector : AutoCloseable {

    /** Initialize the detector. Must be called on the same thread as the detection. */
    fun init()

    /**
     * Set the bitmap for the screen.
     * All following calls to [detectCondition] methods will be verified against this bitmap.
     *
     * @param screenBitmap the content of the screen as a bitmap.
     */
    fun setScreenBitmap(screenBitmap: Bitmap, metadata: String)

    /**
     * Detect if the bitmap is at a specific position in the current screen bitmap.
     * [setScreenBitmap] must have been called first with the content of the screen.
     *
     * @param conditionId identifies the condition across frames, so that the detector can tell it
     *                    is being asked the same question again. Two different conditions must
     *                    never share an id, or one would be answered with the other's result.
     * @param conditionBitmap the condition to detect in the screen.
     * @param conditionWidth the expected width of the condition at detection time.
     * @param conditionHeight the expected height of the condition at detection time.
     * @param detectionArea the position on the screen where the condition should be detected.
     * @param threshold the allowed error threshold allowed for the condition.
     * @param colorTolerance how far the average colour of a candidate may sit from the condition's own, in levels
     *                       (0-255), or [COLOR_TOLERANCE_DISABLED] to accept a match whatever its colours.
     *
     * @return the results of the detection.
     */
    fun detectCondition(
        conditionId: Long,
        conditionBitmap: Bitmap,
        conditionWidth: Int,
        conditionHeight: Int,
        detectionArea: Rect,
        threshold: Int,
        colorTolerance: Int = COLOR_TOLERANCE_DISABLED,
    ): DetectionResult

    /** Release the resources of the screen image set with [setScreenBitmap]. */
    fun releaseScreenBitmap(screenBitmap: Bitmap)
}

/** The minimum detection quality for the algorithm. */
const val DETECTION_QUALITY_MIN = 400L

/**
 * Colour tolerance meaning the colour check is off, and only the shape decides.
 *
 * The matching score is worked out per channel around each channel's own average, which is what makes it read a
 * shape rather than a picture -- and also what makes it blind to the shape being repainted. Off stays the default:
 * every scenario configured before this existed was tuned against that blindness.
 */
const val COLOR_TOLERANCE_DISABLED = -1

/** Widest average-colour gap the gate can be asked to allow, in levels. Past this it accepts everything. */
const val COLOR_TOLERANCE_MAX = 255
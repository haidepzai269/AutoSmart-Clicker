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
package com.buzbuz.smartautoclicker.core.common.actions.utils

import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * How much this particular installation stretches or shrinks the randomization every installation shares.
 *
 * The randomization constants are the same in every copy of the app, so two people running the same scenario file
 * randomize to the same *shape*: different rolls, one distribution. Detecting bots by how much they resemble each
 * other -- rather than how little they resemble a person -- keys on exactly that, and a scenario file passed around a
 * community is the strongest version of it there is.
 *
 * The scales are small on purpose. They are not there to make any single run look more human; the shared constants
 * already do that work, and they were chosen against measurements. They are there so that two installations do not
 * produce the same numbers, which a wide scale would achieve at the cost of making some installations obviously worse
 * than others.
 *
 * Neutral until [applySeed] is called with a non-zero seed, so a run that starts before the seed has been read behaves
 * exactly as the app always did.
 */
object InstallProfile {

    /** Multiplies the pixel jitter around a requested position. */
    @Volatile var positionScale: Double = 1.0
        private set

    /** Multiplies the jitter around a requested duration. */
    @Volatile var durationScale: Double = 1.0
        private set

    /**
     * Derive this installation's scales from its seed. Idempotent for a given seed.
     *
     * A zero seed means the installation has not drawn one yet and resets the scales to neutral, rather than seeding
     * every such installation identically from zero -- which would be the opposite of the point.
     */
    fun applySeed(seed: Long) {
        if (seed == 0L) {
            positionScale = 1.0
            durationScale = 1.0
            return
        }

        val random = Random(seed)
        positionScale = random.nextDouble(POSITION_SCALE_MIN, POSITION_SCALE_MAX)
        durationScale = random.nextDouble(DURATION_SCALE_MIN, DURATION_SCALE_MAX)
    }

    /** The position jitter this installation uses, in pixels, never rounded down to nothing. */
    fun positionOffsetPx(): Int =
        (RANDOMIZATION_POSITION_MAX_OFFSET_PX * positionScale).roundToInt().coerceAtLeast(1)
}

/*
 * Bounds kept narrow. The upper end of the position scale is where a jitter starts to miss small targets -- 44% of the
 * conditions in a real scenario are under 20px wide -- and the lower end is where it stops varying at all.
 */
private const val POSITION_SCALE_MIN = 0.8
private const val POSITION_SCALE_MAX = 1.4
private const val DURATION_SCALE_MIN = 0.85
private const val DURATION_SCALE_MAX = 1.25

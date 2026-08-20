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

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests for [InstallProfile]. */
class InstallProfileTests {

    /** Left neutral for every other test in the module, which asserts the unscaled constants. */
    @After
    fun tearDown() {
        InstallProfile.applySeed(0L)
    }

    @Test
    fun applySeed_zero_isNeutral() {
        InstallProfile.applySeed(0L)

        assertEquals(1.0, InstallProfile.positionScale, 0.0)
        assertEquals(1.0, InstallProfile.durationScale, 0.0)
        assertEquals(RANDOMIZATION_POSITION_MAX_OFFSET_PX, InstallProfile.positionOffsetPx())
    }

    /**
     * A seed that has been drawn must never leave the profile neutral by accident, because "neutral" is exactly the
     * shared shape this exists to break out of.
     */
    @Test
    fun applySeed_sameSeed_alwaysGivesTheSameProfile() {
        InstallProfile.applySeed(1234567L)
        val position = InstallProfile.positionScale
        val duration = InstallProfile.durationScale

        InstallProfile.applySeed(1234567L)

        assertEquals(position, InstallProfile.positionScale, 0.0)
        assertEquals(duration, InstallProfile.durationScale, 0.0)
    }

    /** The whole point: two installations must not randomize to the same shape. */
    @Test
    fun applySeed_differentSeeds_giveDifferentProfiles() {
        InstallProfile.applySeed(1L)
        val firstPosition = InstallProfile.positionScale
        val firstDuration = InstallProfile.durationScale

        InstallProfile.applySeed(2L)

        assertNotEquals(firstPosition, InstallProfile.positionScale)
        assertNotEquals(firstDuration, InstallProfile.durationScale)
    }

    /**
     * No installation may be scaled into uselessness or into missing its targets.
     *
     * A real scenario has 44% of its conditions under 20px wide, so a position jitter allowed to grow without bound
     * would make some installations quietly worse at hitting things than others.
     */
    @Test
    fun applySeed_anySeed_staysWithinBounds() {
        val seeds = listOf(1L, -1L, Long.MAX_VALUE, Long.MIN_VALUE, 42L, -987654321L)

        seeds.forEach { seed ->
            InstallProfile.applySeed(seed)

            assertTrue(
                "positionScale out of bounds for seed $seed: ${InstallProfile.positionScale}",
                InstallProfile.positionScale in 0.8..1.4,
            )
            assertTrue(
                "durationScale out of bounds for seed $seed: ${InstallProfile.durationScale}",
                InstallProfile.durationScale in 0.85..1.25,
            )
            assertTrue(
                "positionOffsetPx must never round away to nothing for seed $seed",
                InstallProfile.positionOffsetPx() >= 1,
            )
        }
    }
}

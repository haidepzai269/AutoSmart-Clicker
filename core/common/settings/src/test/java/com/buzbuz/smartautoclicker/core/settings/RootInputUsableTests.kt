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
package com.buzbuz.smartautoclicker.core.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test


/**
 * Tests for [resolveRootInputUsable].
 *
 * The case in [settingOff_isNotUsable_evenWhenRootIsThere] is the one that shipped wrong: measured
 * on a rooted emulator with the feature switched off, where the app reported itself perfectly
 * capable and then quietly turned every hold into a tap.
 */
class RootInputUsableTests {

    @Test
    fun settingOff_isNotUsable_evenWhenRootIsThere() {
        assertEquals(false, resolveRootInputUsable(lastKnownAvailable = true, settingEnabled = false))
    }

    @Test
    fun settingOff_isNotUsable_evenWhenAvailabilityUnknown() {
        assertEquals(false, resolveRootInputUsable(lastKnownAvailable = null, settingEnabled = false))
    }

    @Test
    fun settingOn_andRootThere_isUsable() {
        assertEquals(true, resolveRootInputUsable(lastKnownAvailable = true, settingEnabled = true))
    }

    @Test
    fun settingOn_andNoRoot_isNotUsable() {
        assertEquals(false, resolveRootInputUsable(lastKnownAvailable = false, settingEnabled = true))
    }

    /** Unknown must survive, so the screens stay silent instead of guessing. */
    @Test
    fun settingOn_andNeverAsked_staysUnknown() {
        assertNull(resolveRootInputUsable(lastKnownAvailable = null, settingEnabled = true))
    }
}

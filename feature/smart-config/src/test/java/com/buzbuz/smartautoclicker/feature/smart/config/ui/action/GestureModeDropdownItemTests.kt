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
package com.buzbuz.smartautoclicker.feature.smart.config.ui.action

import android.os.Build

import androidx.test.ext.junit.runners.AndroidJUnit4

import com.buzbuz.smartautoclicker.core.domain.model.action.GestureMode
import com.buzbuz.smartautoclicker.feature.smart.config.R

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config


/** Tests for what the mode dropdown says about this device. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.Q])
class GestureModeDropdownItemTests {

    /**
     * The rule that matters most here. Unknown is not the same as unavailable: root availability
     * reads unknown on a perfectly rooted device nobody has asked yet, and telling that user their
     * device cannot hold would be a plain lie. Silence is the correct answer to a question that
     * has not been asked.
     */
    @Test
    fun hold_saysNothingAboutRoot_whenAvailabilityUnknown() {
        val item = GestureModeDropdownItem.fromMode(GestureMode.HOLD, rootAvailable = null)

        assertEquals(R.string.dropdown_gesture_mode_needs_background, item.helperText)
    }

    @Test
    fun hold_saysNothingAboutRoot_whenRootIsAvailable() {
        val item = GestureModeDropdownItem.fromMode(GestureMode.HOLD, rootAvailable = true)

        assertEquals(R.string.dropdown_gesture_mode_needs_background, item.helperText)
    }

    @Test
    fun hold_warnsAboutRoot_whenKnownUnavailable() {
        val item = GestureModeDropdownItem.fromMode(GestureMode.HOLD, rootAvailable = false)

        assertEquals(R.string.dropdown_gesture_mode_needs_root, item.helperText)
    }

    /** Spam repeats gestures, which the accessibility path does just as well, only less precisely. */
    @Test
    fun spam_neverWarnsAboutRoot() {
        val item = GestureModeDropdownItem.fromMode(GestureMode.SPAM, rootAvailable = false)

        assertEquals(R.string.dropdown_gesture_mode_needs_background, item.helperText)
    }

    @Test
    fun single_hasNoHelperText() {
        assertEquals(null, GestureModeDropdownItem.fromMode(GestureMode.SINGLE, rootAvailable = false).helperText)
    }

    /** Every mode must be reachable from the list, whatever the device answered. */
    @Test
    fun items_coverEveryMode() {
        assertEquals(GestureMode.entries.toSet(), GestureModeDropdownItem.items.map { it.mode }.toSet())
    }
}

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

import com.buzbuz.smartautoclicker.core.domain.model.action.GestureMode
import com.buzbuz.smartautoclicker.core.ui.bindings.dropdown.DropdownItem
import com.buzbuz.smartautoclicker.feature.smart.config.R

/**
 * How long a click or a swipe touches the screen.
 *
 * [Spam] and [Hold] ask for no duration: they last as long as the Event that owns
 * them is triggered, and their timings are drawn from the injection profile. A
 * duration typed once and replayed unchanged for hours is the plainest signature
 * an injected stream can carry, so not asking is a feature rather than a shortcut.
 */
sealed class GestureModeDropdownItem(
    title: Int,
    val mode: GestureMode,
    helperText: Int? = null,
) : DropdownItem(title, helperText) {

    class Single : GestureModeDropdownItem(
        R.string.dropdown_gesture_mode_single,
        GestureMode.SINGLE,
    )

    // Both carry the requirement in their helper text rather than leaving it to be
    // discovered: neither does anything on an Event that runs in turn, and picking
    // one there used to look like nothing was wrong.
    class Spam : GestureModeDropdownItem(
        R.string.dropdown_gesture_mode_spam,
        GestureMode.SPAM,
        R.string.dropdown_gesture_mode_needs_background,
    )

    /**
     * @param rootAvailable what the device answered the last time it was asked, null when it never
     * was. Only a known false swaps the helper text: holding a contact is the one mode that needs
     * the root injection path, since the accessibility API can only describe a gesture that
     * releases itself. Staying silent on null is deliberate - the state reads unknown on a
     * perfectly rooted device that has not run anything yet, and warning there would be a lie.
     */
    class Hold(rootAvailable: Boolean? = null) : GestureModeDropdownItem(
        R.string.dropdown_gesture_mode_hold,
        GestureMode.HOLD,
        if (rootAvailable == false) R.string.dropdown_gesture_mode_needs_root
        else R.string.dropdown_gesture_mode_needs_background,
    )

    companion object {
        /**
         * The choices offered, without device specifics.
         *
         * The popup only ever shows labels; what the device can actually do is said on the
         * selected item, which is where the user is looking once they have chosen.
         */
        val items: List<GestureModeDropdownItem> = listOf(Single(), Spam(), Hold())

        fun fromMode(mode: GestureMode, rootAvailable: Boolean? = null): GestureModeDropdownItem =
            when (mode) {
                GestureMode.SINGLE -> Single()
                GestureMode.SPAM -> Spam()
                GestureMode.HOLD -> Hold(rootAvailable)
            }
    }
}

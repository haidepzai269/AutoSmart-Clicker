package com.buzbuz.smartautoclicker.feature.smart.config.ui.action

import com.buzbuz.smartautoclicker.core.ui.bindings.dropdown.DropdownItem
import com.buzbuz.smartautoclicker.feature.smart.config.R

sealed class ActionTrackDropdownItem(
    title: Int,
    val trackIndex: Int,
) : DropdownItem(title) {
    data object Track1 : ActionTrackDropdownItem(R.string.dropdown_action_track_1, 1)
    data object Track2 : ActionTrackDropdownItem(R.string.dropdown_action_track_2, 2)
    data object Track3 : ActionTrackDropdownItem(R.string.dropdown_action_track_3, 3)
    data object Track4 : ActionTrackDropdownItem(R.string.dropdown_action_track_4, 4)

    companion object {
        val items: List<ActionTrackDropdownItem> =
            listOf(Track1, Track2, Track3, Track4)

        fun fromTrackIndex(trackIndex: Int): ActionTrackDropdownItem =
            items.firstOrNull { it.trackIndex == trackIndex } ?: Track1
    }
}

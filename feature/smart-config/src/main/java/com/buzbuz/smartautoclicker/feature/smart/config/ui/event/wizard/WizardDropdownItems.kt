package com.buzbuz.smartautoclicker.feature.smart.config.ui.event.wizard

import com.buzbuz.smartautoclicker.core.ui.bindings.dropdown.DropdownItem
import com.buzbuz.smartautoclicker.feature.smart.config.R

sealed class TrackCountDropdownItem(
    title: Int,
    val count: Int,
) : DropdownItem(title) {
    data object Two : TrackCountDropdownItem(R.string.dropdown_track_count_2, 2)
    data object Three : TrackCountDropdownItem(R.string.dropdown_track_count_3, 3)
    data object Four : TrackCountDropdownItem(R.string.dropdown_track_count_4, 4)

    companion object {
        val items = listOf(Two, Three, Four)

        fun fromCount(count: Int): TrackCountDropdownItem =
            items.firstOrNull { it.count == count } ?: Two
    }
}

sealed class WizardActionTypeDropdownItem(
    title: Int,
    val isClick: Boolean,
) : DropdownItem(title) {
    data object Click : WizardActionTypeDropdownItem(R.string.dropdown_wizard_action_click, true)
    data object Swipe : WizardActionTypeDropdownItem(R.string.dropdown_wizard_action_swipe, false)

    companion object {
        val items = listOf(Click, Swipe)

        fun fromIsClick(isClick: Boolean): WizardActionTypeDropdownItem =
            if (isClick) Click else Swipe
    }
}

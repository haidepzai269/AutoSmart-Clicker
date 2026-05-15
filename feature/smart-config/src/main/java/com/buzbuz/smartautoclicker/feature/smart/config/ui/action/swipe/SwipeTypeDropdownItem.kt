package com.buzbuz.smartautoclicker.feature.smart.config.ui.action.swipe

import com.buzbuz.smartautoclicker.core.domain.model.action.Swipe
import com.buzbuz.smartautoclicker.core.ui.bindings.dropdown.DropdownItem
import com.buzbuz.smartautoclicker.feature.smart.config.R

sealed class SwipeTypeDropdownItem(
    title: Int,
    val swipeType: Swipe.SwipeType,
) : DropdownItem(title) {
    data object Linear : SwipeTypeDropdownItem(R.string.dropdown_swipe_type_linear, Swipe.SwipeType.LINEAR)
    data object Curve  : SwipeTypeDropdownItem(R.string.dropdown_swipe_type_curve,  Swipe.SwipeType.CURVE)
    data object Zigzag : SwipeTypeDropdownItem(R.string.dropdown_swipe_type_zigzag, Swipe.SwipeType.ZIGZAG)
    data object Bounce : SwipeTypeDropdownItem(R.string.dropdown_swipe_type_bounce, Swipe.SwipeType.BOUNCE)

    companion object {
        val items: List<SwipeTypeDropdownItem> = listOf(Linear, Curve, Zigzag, Bounce)

        fun fromSwipeType(type: Swipe.SwipeType): SwipeTypeDropdownItem =
            items.first { it.swipeType == type }
    }
}

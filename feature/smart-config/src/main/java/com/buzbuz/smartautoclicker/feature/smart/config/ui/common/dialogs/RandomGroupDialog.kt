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
package com.buzbuz.smartautoclicker.feature.smart.config.ui.common.dialogs

import android.content.Context
import androidx.annotation.StringRes

import com.buzbuz.smartautoclicker.core.common.overlays.manager.OverlayManager.Companion.showAsOverlay
import com.buzbuz.smartautoclicker.core.domain.model.NO_RANDOM_GROUP
import com.buzbuz.smartautoclicker.core.domain.model.RANDOM_GROUP_COUNT
import com.buzbuz.smartautoclicker.core.ui.utils.getDynamicColorsContext
import com.buzbuz.smartautoclicker.feature.smart.config.R
import com.buzbuz.smartautoclicker.feature.smart.config.ui.common.model.event.toRandomGroupName

import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Ask which set of alternatives something belongs to. Shared by the Event dialog and the gesture Action dialogs, so
 * the two levels of grouping cannot drift into looking like two different features.
 *
 * A plain list with the current choice marked in the text, rather than `setSingleChoiceItems`. The radio button of
 * the single choice list draws nothing under this app's dialog theme -- verified on the device, in both the raw and
 * the dynamic colors context -- which leaves the rows looking identical with no way to tell which one is already set.
 * A mark that is part of the string cannot be themed away.
 */
internal fun Context.showRandomGroupDialog(currentGroup: Int, onGroupSelected: (Int) -> Unit) {
    val items = (NO_RANDOM_GROUP..RANDOM_GROUP_COUNT).map { group ->
        val label =
            if (group == NO_RANDOM_GROUP) getString(R.string.field_random_group_item_none)
            else getString(R.string.field_random_group_item, group.toRandomGroupName())

        if (group == currentGroup) getString(R.string.field_random_group_item_current, label) else label
    }.toTypedArray()

    MaterialAlertDialogBuilder(getDynamicColorsContext(R.style.AppTheme))
        .setTitle(R.string.field_random_group_title)
        .setItems(items) { dialog, which ->
            onGroupSelected(which)
            dialog.dismiss()
        }
        .setNegativeButton(android.R.string.cancel, null)
        .create()
        .showAsOverlay()
}

/**
 * What the group field says under its title.
 *
 * It names the other members rather than only the group letter: a bare "Group A" makes the user open every other item
 * to find out who that is, and the whole point of a group is who else is in it.
 *
 * @param group the group of the item being configured.
 * @param otherMemberNames the names of the other members of that group, empty when it is alone in it.
 * @param noneRes what "no group" means here, which is the one part an Event and an Action do not share.
 */
internal fun Context.getRandomGroupDescription(
    group: Int,
    otherMemberNames: List<String>,
    @StringRes noneRes: Int,
): String {
    if (group == NO_RANDOM_GROUP) return getString(noneRes)

    val groupName = group.toRandomGroupName()
    return if (otherMemberNames.isEmpty()) getString(R.string.field_random_group_alone, groupName)
    else getString(R.string.field_random_group_with, groupName, otherMemberNames.joinToString())
}

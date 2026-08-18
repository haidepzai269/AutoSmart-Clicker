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
package com.buzbuz.smartautoclicker.feature.smart.config.ui.common.model.event

import com.buzbuz.smartautoclicker.core.base.identifier.Identifier

/**
 * Multi selection state of an event list.
 *
 * @param isActive true when the list is in selection mode, false when it behaves as usual.
 * @param selectedIds the identifiers of the currently selected events.
 */
data class EventListSelection(
    val isActive: Boolean = false,
    val selectedIds: Set<Identifier> = emptySet(),
) {

    fun contains(id: Identifier): Boolean = id in selectedIds

    fun toggle(id: Identifier): EventListSelection =
        copy(selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id)

    /** Select all the provided events, or clear the selection if they are all already selected. */
    fun toggleAll(allIds: Collection<Identifier>): EventListSelection =
        if (allIds.isNotEmpty() && selectedIds.containsAll(allIds)) copy(selectedIds = emptySet())
        else copy(selectedIds = allIds.toSet())
}

/**
 * State of the selection bar displayed above an event list.
 *
 * @param isActive true when the selection mode is on.
 * @param selectionCount the number of selected events.
 * @param allSelected true when every event of the list is selected.
 * @param canApply true when an action can be applied, ie when at least one event is selected.
 * @param enableActionTurnsOn what the enable/disable button will do: true to enable the selection, false to disable it.
 *                            It enables as soon as one selected event is disabled, so the button never becomes a no-op.
 */
data class EventSelectionUiState(
    val isActive: Boolean = false,
    val selectionCount: Int = 0,
    val allSelected: Boolean = false,
    val canApply: Boolean = false,
    val enableActionTurnsOn: Boolean = true,
)

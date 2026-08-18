/*
 * Copyright (C) 2024 Kevin Buzeau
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
package com.buzbuz.smartautoclicker.feature.smart.config.ui.scenario.triggerevents

import android.content.Context
import androidx.lifecycle.ViewModel

import com.buzbuz.smartautoclicker.core.domain.model.event.TriggerEvent
import com.buzbuz.smartautoclicker.feature.smart.config.domain.EditionRepository
import com.buzbuz.smartautoclicker.feature.smart.config.ui.common.model.event.EventListSelection
import com.buzbuz.smartautoclicker.feature.smart.config.ui.common.model.event.EventSelectionUiState
import com.buzbuz.smartautoclicker.feature.smart.config.ui.common.model.event.UiTriggerEvent
import com.buzbuz.smartautoclicker.feature.smart.config.ui.common.model.event.toUiTriggerEvent

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapNotNull
import javax.inject.Inject


class TriggerEventListViewModel @Inject constructor(
    private val editionRepository: EditionRepository,
) : ViewModel() {

    /** State of the multi selection mode. */
    private val selection: MutableStateFlow<EventListSelection> = MutableStateFlow(EventListSelection())

    /** Currently configured events. */
    private val editedEvents: Flow<List<TriggerEvent>> = editionRepository.editionState.editedTriggerEventsState
        .mapNotNull { triggerEventsState -> triggerEventsState.value }

    /** Currently configured events, with their selection state. */
    val triggerEvents: Flow<List<UiTriggerEvent>> = combine(editedEvents, selection) { events, currentSelection ->
        events.map { triggerEvent ->
            triggerEvent.toUiTriggerEvent(inError = !triggerEvent.isComplete()).copy(
                selectionMode = currentSelection.isActive,
                isSelected = currentSelection.contains(triggerEvent.id),
            )
        }
    }

    /** State of the selection bar displayed above the list. */
    val selectionState: Flow<EventSelectionUiState> = combine(editedEvents, selection) { events, currentSelection ->
        val selectedEvents = events.filter { currentSelection.contains(it.id) }

        EventSelectionUiState(
            isActive = currentSelection.isActive,
            selectionCount = selectedEvents.size,
            allSelected = events.isNotEmpty() && selectedEvents.size == events.size,
            canApply = selectedEvents.isNotEmpty(),
            enableActionTurnsOn = selectedEvents.any { !it.enabledOnStart },
        )
    }

    /** Tells if the copy button should be visible or not. */
    val copyButtonIsVisible: Flow<Boolean> = editionRepository.editionState.canCopyTriggerEvents

    fun isSelectionModeActive(): Boolean = selection.value.isActive

    fun getSelectedEventsCount(): Int = getSelectedEvents().size

    fun startSelectionMode() {
        selection.value = EventListSelection(isActive = true)
    }

    fun stopSelectionMode() {
        selection.value = EventListSelection()
    }

    fun toggleEventSelection(event: TriggerEvent) {
        selection.value = selection.value.toggle(event.id)
    }

    fun toggleSelectAll() {
        selection.value = selection.value.toggleAll(
            editionRepository.getEditedTriggerEvents().map { it.id }
        )
    }

    /** Delete every selected event. Buffered in the edition, applied only when the scenario is saved. */
    fun deleteSelectedEvents() {
        val selectedEvents = getSelectedEvents()
        if (selectedEvents.isEmpty()) return

        editionRepository.deleteTriggerEvents(selectedEvents)
        stopSelectionMode()
    }

    /** Enable or disable every selected event. The selection mode is kept, so actions can be chained. */
    fun setSelectedEventsEnabledOnStart(enabledOnStart: Boolean) {
        val selectedEvents = getSelectedEvents()
        if (selectedEvents.isEmpty()) return

        editionRepository.setTriggerEventsEnabledOnStart(selectedEvents, enabledOnStart)
    }

    private fun getSelectedEvents(): List<TriggerEvent> {
        val currentSelection = selection.value
        return editionRepository.getEditedTriggerEvents().filter { currentSelection.contains(it.id) }
    }

    /**
     * Creates a new event item.
     * @param context the Android context.
     * @return the new event item.
     */
    fun createNewEvent(context: Context, event: TriggerEvent? = null): TriggerEvent = with(editionRepository.editedItemsBuilder) {
        if (event == null) createNewTriggerEvent(context)
        else createNewTriggerEventFrom(from = event)
    }

    fun startEventEdition(event: TriggerEvent) = editionRepository.startEventEdition(event)

    /** Add or update an event. If the event id is unset, it will be added. If not, updated. */
    fun saveEventEdition() = editionRepository.upsertEditedEvent()

    /** Delete an event. */
    fun deleteEditedEvent() = editionRepository.deleteEditedEvent()

    /** Drop all changes made to the currently edited event. */
    fun dismissEditedEvent() = editionRepository.stopEventEdition()
}

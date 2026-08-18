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
package com.buzbuz.smartautoclicker.feature.smart.config.ui.scenario.imageevents

import android.content.Context
import android.view.View

import androidx.lifecycle.ViewModel

import com.buzbuz.smartautoclicker.core.domain.model.event.ImageEvent
import com.buzbuz.smartautoclicker.core.ui.monitoring.MonitoredViewType
import com.buzbuz.smartautoclicker.core.ui.monitoring.MonitoredViewsManager
import com.buzbuz.smartautoclicker.feature.smart.config.domain.EditionRepository
import com.buzbuz.smartautoclicker.feature.smart.config.ui.common.model.event.EventListSelection
import com.buzbuz.smartautoclicker.feature.smart.config.ui.common.model.event.EventSelectionUiState
import com.buzbuz.smartautoclicker.feature.smart.config.ui.common.model.event.UiImageEvent
import com.buzbuz.smartautoclicker.feature.smart.config.ui.common.model.event.toUiImageEvent

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapNotNull

import javax.inject.Inject

class ImageEventListViewModel @Inject constructor(
    private val editionRepository: EditionRepository,
    private val monitoredViewsManager: MonitoredViewsManager,
) : ViewModel() {

    /** State of the multi selection mode. */
    private val selection: MutableStateFlow<EventListSelection> = MutableStateFlow(EventListSelection())

    /** Currently configured events. */
    private val editedEvents: Flow<List<ImageEvent>> = editionRepository.editionState.editedImageEventsState
        .mapNotNull { imageEventsState -> imageEventsState.value }

    /** Currently configured events, with their selection state. */
    val eventsItems: Flow<List<UiImageEvent>> = combine(editedEvents, selection) { events, currentSelection ->
        events.map { imageEvent ->
            imageEvent.toUiImageEvent(inError = !imageEvent.isComplete()).copy(
                selectionMode = currentSelection.isActive,
                isSelected = currentSelection.contains(imageEvent.id),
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
    val copyButtonIsVisible: Flow<Boolean> = editionRepository.editionState.canCopyImageEvents

    fun isSelectionModeActive(): Boolean = selection.value.isActive

    fun getSelectedEventsCount(): Int = getSelectedEvents().size

    fun startSelectionMode() {
        selection.value = EventListSelection(isActive = true)
    }

    fun stopSelectionMode() {
        selection.value = EventListSelection()
    }

    fun toggleEventSelection(event: ImageEvent) {
        selection.value = selection.value.toggle(event.id)
    }

    fun toggleSelectAll() {
        selection.value = selection.value.toggleAll(
            editionRepository.getEditedImageEvents().map { it.id }
        )
    }

    /** Delete every selected event. Buffered in the edition, applied only when the scenario is saved. */
    fun deleteSelectedEvents() {
        val selectedEvents = getSelectedEvents()
        if (selectedEvents.isEmpty()) return

        editionRepository.deleteImageEvents(selectedEvents)
        stopSelectionMode()
    }

    /** Enable or disable every selected event. The selection mode is kept, so actions can be chained. */
    fun setSelectedEventsEnabledOnStart(enabledOnStart: Boolean) {
        val selectedEvents = getSelectedEvents()
        if (selectedEvents.isEmpty()) return

        editionRepository.setImageEventsEnabledOnStart(selectedEvents, enabledOnStart)
    }

    private fun getSelectedEvents(): List<ImageEvent> {
        val currentSelection = selection.value
        return editionRepository.getEditedImageEvents().filter { currentSelection.contains(it.id) }
    }

    /**
     * Creates a new event item.
     * @param context the Android context.
     * @return the new event item.
     */
    fun createNewEvent(context: Context, event: ImageEvent? = null): ImageEvent = with(editionRepository.editedItemsBuilder) {
        if (event == null) createNewImageEvent(context)
        else createNewImageEventFrom(event)
    }

    fun startEventEdition(event: ImageEvent) = editionRepository.startEventEdition(event)

    /** Add or update an event. If the event id is unset, it will be added. If not, updated. */
    fun saveEventEdition() = editionRepository.upsertEditedEvent()

    /** Delete an event. */
    fun deleteEditedEvent() = editionRepository.deleteEditedEvent()

    /** Drop all changes made to the currently edited event. */
    fun dismissEditedEvent() = editionRepository.stopEventEdition()

    /** Update the priority of the events in the scenario. */
    fun updateEventsPriority(uiEvents: List<UiImageEvent>) =
        editionRepository.updateImageEventsOrder(
            uiEvents.map { it.event }
        )

    fun monitorFirstEventView(view: View) {
        monitoredViewsManager.attach(MonitoredViewType.SCENARIO_DIALOG_ITEM_FIRST_EVENT, view)
    }

    fun stopViewMonitoring() {
        monitoredViewsManager.detach(MonitoredViewType.SCENARIO_DIALOG_ITEM_FIRST_EVENT)
    }
}

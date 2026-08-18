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
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DividerItemDecoration

import com.buzbuz.smartautoclicker.core.common.overlays.dialog.implementation.navbar.NavBarDialogContent
import com.buzbuz.smartautoclicker.core.common.overlays.dialog.implementation.navbar.viewModels
import com.buzbuz.smartautoclicker.core.ui.bindings.lists.setEmptyText
import com.buzbuz.smartautoclicker.core.ui.bindings.lists.updateState
import com.buzbuz.smartautoclicker.core.ui.databinding.IncludeLoadableListBinding
import com.buzbuz.smartautoclicker.core.domain.model.event.TriggerEvent
import com.buzbuz.smartautoclicker.feature.smart.config.R
import com.buzbuz.smartautoclicker.feature.smart.config.databinding.ContentEventListBinding
import com.buzbuz.smartautoclicker.feature.smart.config.di.ScenarioConfigViewModelsEntryPoint
import com.buzbuz.smartautoclicker.feature.smart.config.ui.event.EventDialog
import com.buzbuz.smartautoclicker.feature.smart.config.ui.event.copy.EventCopyDialog
import com.buzbuz.smartautoclicker.feature.smart.config.ui.common.dialogs.showDeleteEventsDialog
import com.buzbuz.smartautoclicker.feature.smart.config.ui.common.model.event.EventSelectionUiState
import com.buzbuz.smartautoclicker.feature.smart.config.ui.common.model.event.UiTriggerEvent

import kotlinx.coroutines.launch

class TriggerEventListContent(appContext: Context) : NavBarDialogContent(appContext) {

    /** View model for this content. */
    private val viewModel: TriggerEventListViewModel by viewModels(
        entryPoint = ScenarioConfigViewModelsEntryPoint::class.java,
        creator = { triggerEventListViewModel() },
    )

    /** View binding for all views in this content. */
    private lateinit var viewBinding: ContentEventListBinding
    /** View binding for the list part of this content. */
    private lateinit var listBinding: IncludeLoadableListBinding
    /** Adapter for the list of events. */
    private lateinit var eventAdapter: TriggerEventListAdapter

    /** What the enable/disable button will do with the current selection. Kept in sync by [updateSelectionBar]. */
    private var enableActionTurnsOn: Boolean = true

    override fun floatingActionButtonsAreAvailable(): Boolean = true

    override fun onCreateView(container: ViewGroup): ViewGroup {
        eventAdapter = TriggerEventListAdapter(
            itemClickedListener = ::onTriggerEventItemClicked,
        )

        viewBinding = ContentEventListBinding.inflate(LayoutInflater.from(context), container, false)
        listBinding = viewBinding.layoutList.apply {
            setEmptyText(
                id = R.string.message_empty_trigger_event_list_title,
                secondaryId = R.string.message_empty_trigger_event_list_desc,
            )
            list.apply {
                addItemDecoration(DividerItemDecoration(context, DividerItemDecoration.VERTICAL))
                adapter = eventAdapter
            }
        }

        viewBinding.layoutSelection.apply {
            btnStartSelection.setOnClickListener { viewModel.startSelectionMode() }
            btnCancelSelection.setOnClickListener { viewModel.stopSelectionMode() }
            btnSelectAll.setOnClickListener { viewModel.toggleSelectAll() }
            btnToggleEnabledSelection.setOnClickListener { onToggleEnabledSelectionClicked() }
            btnDeleteSelection.setOnClickListener { onDeleteSelectionClicked() }
        }

        return viewBinding.root
    }

    override fun onViewCreated() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.copyButtonIsVisible.collect(::updateCopyButtonVisibility) }
                launch { viewModel.triggerEvents.collect(::updateTriggerEventList) }
                launch { viewModel.selectionState.collect(::updateSelectionBar) }
            }
        }
    }

    override fun onPrimaryFloatingActionButtonClicked() {
        debounceUserInteraction {
            showTriggerEventConfigDialog(viewModel.createNewEvent(context))
        }
    }

    override fun onSecondaryFloatingActionButtonClicked() {
        debounceUserInteraction {
            showTriggerEventCopyDialog()
        }
    }

    private fun onTriggerEventItemClicked(event: TriggerEvent) {
        if (viewModel.isSelectionModeActive()) {
            viewModel.toggleEventSelection(event)
            return
        }

        debounceUserInteraction {
            showTriggerEventConfigDialog(event)
        }
    }

    private fun onToggleEnabledSelectionClicked() {
        debounceUserInteraction {
            viewModel.setSelectedEventsEnabledOnStart(enabledOnStart = enableActionTurnsOn)
        }
    }

    private fun onDeleteSelectionClicked() {
        val selectionCount = viewModel.getSelectedEventsCount()
        if (selectionCount == 0) return

        debounceUserInteraction {
            context.showDeleteEventsDialog(selectionCount) { viewModel.deleteSelectedEvents() }
        }
    }

    private fun updateSelectionBar(state: EventSelectionUiState) {
        enableActionTurnsOn = state.enableActionTurnsOn

        viewBinding.layoutSelection.apply {
            btnStartSelection.visibility = if (state.isActive) View.GONE else View.VISIBLE
            layoutSelectionActions.visibility = if (state.isActive) View.VISIBLE else View.GONE

            if (!state.isActive) return@apply

            textSelectionCount.text =
                if (state.selectionCount == 0) context.getString(R.string.message_event_selection_none)
                else context.getString(R.string.message_event_selection_count, state.selectionCount)

            btnSelectAll.isSelected = state.allSelected
            btnToggleEnabledSelection.isEnabled = state.canApply
            btnDeleteSelection.isEnabled = state.canApply
        }
    }

    private fun updateTriggerEventList(newItems: List<UiTriggerEvent>?) {
        listBinding.updateState(newItems)
        eventAdapter.submitList(newItems)
    }

    private fun updateCopyButtonVisibility(isVisible: Boolean) {
        dialogController.floatingActionButtons.secondary.apply {
            if (isVisible) show() else hide()
        }
    }

    /** Opens the dialog allowing the user to copy an event. */
    private fun showTriggerEventCopyDialog() {
        dialogController.overlayManager.navigateTo(
            context = context,
            newOverlay = EventCopyDialog(
                requestTriggerEvents = true,
                onEventSelected = { event ->
                    showTriggerEventConfigDialog(viewModel.createNewEvent(context, event as? TriggerEvent))
                },
            ),
        )
    }

    /** Opens the dialog allowing the user to add a new event. */
    private fun showTriggerEventConfigDialog(item: TriggerEvent) {
        viewModel.startEventEdition(item)

        dialogController.overlayManager.navigateTo(
            context = context,
            newOverlay = EventDialog(
                onConfigComplete = viewModel::saveEventEdition,
                onDelete = viewModel::deleteEditedEvent,
                onDismiss = viewModel::dismissEditedEvent,
            ),
            hideCurrent = true,
        )
    }
}
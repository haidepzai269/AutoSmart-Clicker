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
package com.buzbuz.smartautoclicker.feature.smart.config.ui.action.swipe

import com.buzbuz.smartautoclicker.feature.smart.config.ui.common.dialogs.showRandomGroupDialog
import android.graphics.Point
import android.text.InputFilter
import android.text.InputType
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.graphics.toPoint
import androidx.core.graphics.toPointF

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle

import com.buzbuz.smartautoclicker.core.common.actions.GESTURE_DURATION_MAX_VALUE
import com.buzbuz.smartautoclicker.core.ui.bindings.dialogs.setButtonEnabledState
import com.buzbuz.smartautoclicker.core.ui.bindings.fields.setLabel
import com.buzbuz.smartautoclicker.core.ui.bindings.fields.setOnTextChangedListener
import com.buzbuz.smartautoclicker.core.ui.bindings.fields.setText
import com.buzbuz.smartautoclicker.core.ui.utils.MinMaxInputFilter
import com.buzbuz.smartautoclicker.core.ui.bindings.fields.setError
import com.buzbuz.smartautoclicker.feature.smart.config.R
import com.buzbuz.smartautoclicker.feature.smart.config.databinding.DialogConfigActionSwipeBinding
import com.buzbuz.smartautoclicker.core.common.overlays.base.viewModels
import com.buzbuz.smartautoclicker.core.common.overlays.dialog.OverlayDialog
import com.buzbuz.smartautoclicker.core.common.overlays.menu.implementation.PositionSelectorMenu
import com.buzbuz.smartautoclicker.core.common.overlays.menu.implementation.ZoneSelectorMenu
import com.buzbuz.smartautoclicker.core.domain.model.action.Swipe
import com.buzbuz.smartautoclicker.core.ui.bindings.buttons.MultiStateButtonConfig
import com.buzbuz.smartautoclicker.core.ui.bindings.dialogs.DialogNavigationButton
import com.buzbuz.smartautoclicker.core.ui.bindings.fields.setButtonConfig
import com.buzbuz.smartautoclicker.core.ui.bindings.fields.setChecked
import com.buzbuz.smartautoclicker.core.ui.bindings.fields.setDescription
import com.buzbuz.smartautoclicker.core.ui.bindings.fields.setEnabled
import com.buzbuz.smartautoclicker.core.ui.bindings.fields.setIconBitmap
import com.buzbuz.smartautoclicker.core.ui.bindings.fields.setOnCheckedListener
import com.buzbuz.smartautoclicker.core.ui.bindings.fields.setOnClickListener
import com.buzbuz.smartautoclicker.core.ui.bindings.fields.setTitle
import com.buzbuz.smartautoclicker.core.ui.bindings.fields.setupDescriptions
import com.buzbuz.smartautoclicker.core.ui.bindings.dropdown.setItems
import com.buzbuz.smartautoclicker.core.ui.bindings.dropdown.setSelectedItem
import com.buzbuz.smartautoclicker.core.ui.views.itembrief.renderers.ClickDescription
import com.buzbuz.smartautoclicker.core.ui.views.itembrief.renderers.SwipeDescription
import com.buzbuz.smartautoclicker.feature.smart.config.di.ScenarioConfigViewModelsEntryPoint
import com.buzbuz.smartautoclicker.feature.smart.config.ui.action.OnActionConfigCompleteListener
import com.buzbuz.smartautoclicker.feature.smart.config.ui.action.ActionTrackDropdownItem
import com.buzbuz.smartautoclicker.feature.smart.config.ui.action.GestureModeDropdownItem
import com.buzbuz.smartautoclicker.feature.smart.config.ui.action.toRandomZone
import com.buzbuz.smartautoclicker.feature.smart.config.ui.action.toZoneResult
import com.buzbuz.smartautoclicker.feature.smart.config.ui.common.dialogs.showCloseWithoutSavingDialog
import com.buzbuz.smartautoclicker.feature.smart.config.ui.condition.image.ImageConditionSelectionDialog
import com.google.android.material.bottomsheet.BottomSheetDialog

import kotlinx.coroutines.launch

class SwipeDialog(
    private val listener: OnActionConfigCompleteListener,
) : OverlayDialog(R.style.ScenarioConfigTheme) {

    /** The view model for this dialog. */
    private val viewModel: SwipeViewModel by viewModels(
        entryPoint = ScenarioConfigViewModelsEntryPoint::class.java,
        creator = { swipeViewModel() },
    )

    /** ViewBinding containing the views for this dialog. */
    private lateinit var viewBinding: DialogConfigActionSwipeBinding

    override fun onCreateView(): ViewGroup {
        viewBinding = DialogConfigActionSwipeBinding.inflate(LayoutInflater.from(context)).apply {
            layoutTopBar.apply {
                dialogTitle.setText(R.string.dialog_title_swipe)

                buttonDismiss.setDebouncedOnClickListener { back() }
                buttonSave.apply {
                    visibility = View.VISIBLE
                    setDebouncedOnClickListener { onSaveButtonClicked() }
                }
                buttonDelete.apply {
                    visibility = View.VISIBLE
                    setDebouncedOnClickListener { onDeleteButtonClicked() }
                }
            }

            fieldName.apply {
                setLabel(R.string.generic_name)
                setOnTextChangedListener { viewModel.setName(it.toString()) }
                textField.filters = arrayOf<InputFilter>(
                    InputFilter.LengthFilter(context.resources.getInteger(R.integer.name_max_length))
                )
            }
            hideSoftInputOnFocusLoss(fieldName.textField)

            fieldSwipeDuration.apply {
                textField.filters = arrayOf(MinMaxInputFilter(1, GESTURE_DURATION_MAX_VALUE.toInt()))
                setLabel(R.string.input_field_label_swipe_duration)
                setOnTextChangedListener {
                    viewModel.setSwipeDuration(if (it.isNotEmpty()) it.toString().toLong() else null)
                }
            }
            hideSoftInputOnFocusLoss(fieldSwipeDuration.textField)

            fieldSwipeType.setItems(
                label = context.getString(R.string.dropdown_swipe_type_label),
                items = SwipeTypeDropdownItem.items,
                onItemSelected = viewModel::setSwipeType,
            )

            fieldGestureMode.setItems(
                label = context.getString(R.string.dropdown_gesture_mode_label),
                items = GestureModeDropdownItem.items,
                onItemSelected = viewModel::setGestureMode,
            )

            fieldTrack.setItems(
                label = context.getString(R.string.dropdown_action_track_label),
                items = ActionTrackDropdownItem.items,
                onItemSelected = viewModel::setTrack,
            )

            fieldSwipeFromMode.apply {
                setTitle(context.getString(R.string.field_position_mode_title))
                setupDescriptions(listOf(
                    context.getString(R.string.field_position_mode_desc_fixed),
                    context.getString(R.string.field_position_mode_desc_zone),
                ))
                setButtonConfig(MultiStateButtonConfig(
                    icons = listOf(R.drawable.ic_click_on_condition, R.drawable.ic_detect_in_area),
                    singleSelection = true,
                    selectionRequired = true,
                ))
                setOnCheckedListener { checkedId ->
                    viewModel.setFromPositionMode(isZone = checkedId == 1)
                }
            }

            fieldSelectionSwipePosition.apply {
                setTitle(context.getString(R.string.field_swipe_positions_title))
                setOnClickListener { debounceUserInteraction { showPositionSelector() } }
            }

            fieldSwipeToPosMode.apply {
                setTitle(context.getString(R.string.field_position_mode_title))
                setupDescriptions(listOf(
                    context.getString(R.string.field_position_mode_desc_fixed),
                    context.getString(R.string.field_position_mode_desc_zone),
                ))
                setButtonConfig(MultiStateButtonConfig(
                    icons = listOf(R.drawable.ic_click_on_condition, R.drawable.ic_detect_in_area),
                    singleSelection = true,
                    selectionRequired = true,
                ))
                setOnCheckedListener { checkedId ->
                    viewModel.setToPositionMode(isZone = checkedId == 1)
                }
            }

            fieldSwipeToType.apply {
                setTitle(context.getString(R.string.field_swipe_to_type_title))
                setupDescriptions(listOf(
                    context.getString(R.string.field_swipe_to_type_desc_fixed),
                    context.getString(R.string.field_swipe_to_type_desc_condition),
                ))
                setButtonConfig(MultiStateButtonConfig(
                    icons = listOf(R.drawable.ic_click_on_condition, R.drawable.ic_condition),
                    singleSelection = true,
                    selectionRequired = true,
                ))
                setOnCheckedListener { checkedId ->
                    viewModel.setToPositionType(
                        if (checkedId == 0) Swipe.PositionType.USER_SELECTED
                        else Swipe.PositionType.ON_DETECTED_CONDITION
                    )
                }
            }
        
            fieldRandomGroup.apply {
                setTitle(context.getString(R.string.field_random_group_title))
                setOnClickListener {
                    debounceUserInteraction {
                        context.showRandomGroupDialog(viewModel.getRandomGroup(), viewModel::setRandomGroup)
                    }
                }
            }
        }

        return viewBinding.root
    }

    private fun updateDurationVisibility(isVisible: Boolean) {
        // Hidden rather than disabled: in spam and hold the timings come from the
        // injection profile, so a greyed out box would still suggest it matters.
        viewBinding.fieldSwipeDuration.root.visibility = if (isVisible) View.VISIBLE else View.GONE
    }

    override fun onDialogCreated(dialog: BottomSheetDialog) {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.CREATED) {
                launch { viewModel.isEditingAction.collect(::onActionEditingStateChanged) }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.name.collect(::updateClickName) }
                launch { viewModel.nameError.collect(viewBinding.fieldName::setError)}
                launch { viewModel.swipeDuration.collect(::updateSwipeDuration) }
                launch { viewModel.swipeDurationError.collect(viewBinding.fieldSwipeDuration::setError)}
                launch { viewModel.swipeTypeItem.collect(viewBinding.fieldSwipeType::setSelectedItem) }
                launch { viewModel.trackItem.collect(viewBinding.fieldTrack::setSelectedItem) }
                launch { viewModel.gestureModeItem.collect(viewBinding.fieldGestureMode::setSelectedItem) }
                launch { viewModel.isDurationVisible.collect(::updateDurationVisibility) }
                launch { viewModel.positions.collect(::updateSwipePositionsField) }
                launch { viewModel.fromPositionUi.collect(::updateFromPositionUiState) }
                launch { viewModel.toPositionStateUi.collect(::updateToPositionUiState) }
                launch { viewModel.isValidAction.collect(::updateSaveButton) }
                launch { viewModel.randomGroupDescription.collect(viewBinding.fieldRandomGroup::setDescription) }
            }
        }
    }

    override fun back() {
        if (viewModel.hasUnsavedModifications()) {
            context.showCloseWithoutSavingDialog {
                listener.onDismissClicked()
                super.back()
            }
            return
        }

        listener.onDismissClicked()
        super.back()
    }

    private fun onSaveButtonClicked() {
        viewModel.saveLastConfig()
        listener.onConfirmClicked()
        super.back()
    }

    private fun onDeleteButtonClicked() {
        listener.onDeleteClicked()
        super.back()
    }

    private fun updateClickName(newName: String?) {
        viewBinding.fieldName.setText(newName)
    }

    private fun updateSwipeDuration(newDuration: String?) {
        viewBinding.fieldSwipeDuration.setText(newDuration, InputType.TYPE_CLASS_NUMBER)
    }

    private fun updateSwipePositionsField(positions: Pair<Point, Point>?) {
        viewBinding.fieldSelectionSwipePosition.setDescription(
            if (positions != null)
                context.getString(
                    R.string.field_swipe_positions_desc,
                    positions.first.x,
                    positions.first.y,
                    positions.second.x,
                    positions.second.y,
                )
            else context.getString(R.string.generic_select_the_position)
        )
    }

    private fun updateToPositionUiState(state: SwipeToPositionUiState?) {
        state ?: return
        viewBinding.apply {
            fieldSwipeToType.root.visibility = if (state.isTypeFieldVisible) android.view.View.VISIBLE else android.view.View.GONE
            val checkIndex = if (state.positionType == Swipe.PositionType.USER_SELECTED) 0 else 1
            fieldSwipeToType.setChecked(checkIndex)
            fieldSwipeToType.setDescription(checkIndex)

            fieldToConditionSelection.apply {
                root.visibility = if (state.isSelectorVisible) android.view.View.VISIBLE else android.view.View.GONE
                setTitle(state.selectorTitle)
                setDescription(state.selectorDescription)
                setEnabled(state.isSelectorEnabled)
                setIconBitmap(state.selectorBitmap)
                setOnClickListener {
                    if (state.isSelectorEnabled) debounceUserInteraction { showConditionSelector() }
                }
            }
        }
    }

    private fun updateFromPositionUiState(state: SwipeFromPositionUiState) {
        viewBinding.apply {
            val fromModeIndex = if (state.isFromZoneMode) 1 else 0
            fieldSwipeFromMode.setChecked(fromModeIndex)
            fieldSwipeFromMode.setDescription(fromModeIndex)

            fieldSelectionSwipePosition.apply {
                setTitle(state.fromSelectorTitle)
                setDescription(state.fromSelectorDescription)
                setOnClickListener {
                    debounceUserInteraction {
                        if (state.isFromZoneMode) showFromZoneSelector()
                        else showPositionSelector()
                    }
                }
            }

            dividerSwipeToMode.visibility = if (state.isToModeVisible) View.VISIBLE else View.GONE
            fieldSwipeToPosMode.root.visibility = if (state.isToModeVisible) View.VISIBLE else View.GONE
            if (state.isToModeVisible) {
                val toModeIndex = if (state.isToZoneMode) 1 else 0
                fieldSwipeToPosMode.setChecked(toModeIndex)
                fieldSwipeToPosMode.setDescription(toModeIndex)
            }

            dividerSwipeToSel.visibility = if (state.isToSelectorVisible) View.VISIBLE else View.GONE
            fieldSwipeToSelector.apply {
                root.visibility = if (state.isToSelectorVisible) View.VISIBLE else View.GONE
                if (state.isToSelectorVisible) {
                    setTitle(state.toSelectorTitle)
                    setDescription(state.toSelectorDescription)
                    setOnClickListener {
                        debounceUserInteraction {
                            if (state.isToZoneMode) showToZoneSelector()
                            else showToPositionSelector()
                        }
                    }
                }
            }
        }
    }

    private fun updateSaveButton(isValidCondition: Boolean) {
        viewBinding.layoutTopBar.setButtonEnabledState(DialogNavigationButton.SAVE, isValidCondition)
    }

    private fun showConditionSelector() =
        overlayManager.navigateTo(
            context = context,
            newOverlay = ImageConditionSelectionDialog(
                conditionList = viewModel.availableConditions.value,
                bitmapProvider = viewModel::getConditionBitmap,
                onConditionSelected = viewModel::setConditionToSwipeTo,
            ),
            hideCurrent = false,
        )

    private fun showFromZoneSelector() {
        viewModel.getEditedSwipe()?.let { swipe ->
            overlayManager.navigateTo(
                context = context,
                newOverlay = ZoneSelectorMenu(
                    initialZone = swipe.fromZone?.toZoneResult(),
                    onConfirm = { result ->
                        viewModel.setFromZone(result.toRandomZone())
                    },
                ),
                hideCurrent = true,
            )
        }
    }

    private fun showToZoneSelector() {
        viewModel.getEditedSwipe()?.let { swipe ->
            overlayManager.navigateTo(
                context = context,
                newOverlay = ZoneSelectorMenu(
                    initialZone = swipe.toZone?.toZoneResult(),
                    onConfirm = { result ->
                        viewModel.setToZone(result.toRandomZone())
                    },
                ),
                hideCurrent = true,
            )
        }
    }

    private fun showToPositionSelector() {
        viewModel.getEditedSwipe()?.let { swipe ->
            overlayManager.navigateTo(
                context = context,
                newOverlay = PositionSelectorMenu(
                    itemBriefDescription = ClickDescription(
                        position = swipe.to?.toPointF(),
                        pressDurationMs = 1L,
                    ),
                    onConfirm = { description ->
                        (description as ClickDescription).position?.let {
                            viewModel.setToPosition(it.toPoint())
                        }
                    },
                ),
                hideCurrent = true,
            )
        }
    }

    private fun showPositionSelector() {
        viewModel.getEditedSwipe()?.let { swipe ->
            overlayManager.navigateTo(
                context = context,
                newOverlay = PositionSelectorMenu(
                    itemBriefDescription = SwipeDescription(
                        from = swipe.from?.toPointF(),
                        to = swipe.to?.toPointF(),
                        swipeDurationMs = swipe.swipeDuration ?: 250L,
                    ),
                    onConfirm = { description ->
                        (description as SwipeDescription).let { swipeDesc ->
                            viewModel.setPositions(swipeDesc.from!!.toPoint(), swipeDesc.to!!.toPoint())
                        }
                    },
                ),
                hideCurrent = true,
            )
        }
    }

    private fun onActionEditingStateChanged(isEditingAction: Boolean) {
        if (!isEditingAction) {
            Log.e(TAG, "Closing ClickDialog because there is no action edited")
            finish()
        }
    }
}

private const val TAG = "SwipeDialog"

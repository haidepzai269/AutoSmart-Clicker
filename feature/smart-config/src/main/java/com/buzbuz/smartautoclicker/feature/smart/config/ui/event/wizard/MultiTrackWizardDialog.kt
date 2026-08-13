package com.buzbuz.smartautoclicker.feature.smart.config.ui.event.wizard

import android.text.InputFilter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle

import com.buzbuz.smartautoclicker.core.common.overlays.base.viewModels
import com.buzbuz.smartautoclicker.core.common.overlays.dialog.OverlayDialog
import com.buzbuz.smartautoclicker.core.ui.bindings.dialogs.DialogNavigationButton
import com.buzbuz.smartautoclicker.core.ui.bindings.dialogs.setButtonEnabledState
import com.buzbuz.smartautoclicker.core.ui.bindings.dropdown.setItems
import com.buzbuz.smartautoclicker.core.ui.bindings.dropdown.setSelectedItem
import com.buzbuz.smartautoclicker.core.ui.bindings.fields.setLabel
import com.buzbuz.smartautoclicker.core.ui.bindings.fields.setOnTextChangedListener
import com.buzbuz.smartautoclicker.core.ui.bindings.fields.setText
import com.buzbuz.smartautoclicker.core.domain.model.event.ImageEvent
import com.buzbuz.smartautoclicker.feature.smart.config.R
import com.buzbuz.smartautoclicker.feature.smart.config.databinding.DialogMultiTrackWizardBinding
import com.buzbuz.smartautoclicker.feature.smart.config.di.ScenarioConfigViewModelsEntryPoint

import com.google.android.material.bottomsheet.BottomSheetDialog

import kotlinx.coroutines.launch

class MultiTrackWizardDialog(
    private val onEventCreated: (ImageEvent) -> Unit,
) : OverlayDialog(R.style.ScenarioConfigTheme) {

    private val viewModel: MultiTrackWizardViewModel by viewModels(
        entryPoint = ScenarioConfigViewModelsEntryPoint::class.java,
        creator = { multiTrackWizardViewModel() },
    )

    private lateinit var viewBinding: DialogMultiTrackWizardBinding

    override fun onCreateView(): ViewGroup {
        viewBinding = DialogMultiTrackWizardBinding.inflate(LayoutInflater.from(context)).apply {
            layoutTopBar.apply {
                dialogTitle.setText(R.string.dialog_title_multi_track_wizard)

                buttonDismiss.setDebouncedOnClickListener { back() }
                buttonSave.apply {
                    visibility = View.VISIBLE
                    setDebouncedOnClickListener { onConfirmClicked() }
                }
                buttonDelete.visibility = View.GONE
            }

            fieldNamePrefix.apply {
                setLabel(R.string.field_wizard_name_prefix)
                setOnTextChangedListener { viewModel.setNamePrefix(it.toString()) }
                textField.filters = arrayOf<InputFilter>(
                    InputFilter.LengthFilter(context.resources.getInteger(R.integer.name_max_length))
                )
            }
            hideSoftInputOnFocusLoss(fieldNamePrefix.textField)

            fieldTrackCount.setItems(
                label = context.getString(R.string.dropdown_track_count_label),
                items = TrackCountDropdownItem.items,
                onItemSelected = viewModel::setTrackCount,
            )

            fieldTrack1Type.setItems(
                label = context.getString(R.string.dropdown_wizard_track_label, 1),
                items = WizardActionTypeDropdownItem.items,
                onItemSelected = { viewModel.setTrackType(0, it) },
            )

            fieldTrack2Type.setItems(
                label = context.getString(R.string.dropdown_wizard_track_label, 2),
                items = WizardActionTypeDropdownItem.items,
                onItemSelected = { viewModel.setTrackType(1, it) },
            )

            fieldTrack3Type.setItems(
                label = context.getString(R.string.dropdown_wizard_track_label, 3),
                items = WizardActionTypeDropdownItem.items,
                onItemSelected = { viewModel.setTrackType(2, it) },
            )

            fieldTrack4Type.setItems(
                label = context.getString(R.string.dropdown_wizard_track_label, 4),
                items = WizardActionTypeDropdownItem.items,
                onItemSelected = { viewModel.setTrackType(3, it) },
            )
        }

        return viewBinding.root
    }

    override fun onDialogCreated(dialog: BottomSheetDialog) {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.trackCountItem.collect(::updateTrackCount) }
                launch { viewModel.isValid.collect(::updateSaveButton) }
                launch { viewModel.getTrackTypeItem(0).collect(viewBinding.fieldTrack1Type::setSelectedItem) }
                launch { viewModel.getTrackTypeItem(1).collect(viewBinding.fieldTrack2Type::setSelectedItem) }
                launch { viewModel.getTrackTypeItem(2).collect(viewBinding.fieldTrack3Type::setSelectedItem) }
                launch { viewModel.getTrackTypeItem(3).collect(viewBinding.fieldTrack4Type::setSelectedItem) }
            }
        }
    }

    private fun updateTrackCount(item: TrackCountDropdownItem) {
        viewBinding.fieldTrackCount.setSelectedItem(item)

        val count = item.count
        viewBinding.fieldTrack3Type.root.visibility = if (count >= 3) View.VISIBLE else View.GONE
        viewBinding.fieldTrack4Type.root.visibility = if (count >= 4) View.VISIBLE else View.GONE
    }

    private fun updateSaveButton(isValid: Boolean) {
        viewBinding.layoutTopBar.setButtonEnabledState(DialogNavigationButton.SAVE, isValid)
    }

    private fun onConfirmClicked() {
        val event = viewModel.createMultiTrackEvent(context)
        back()
        onEventCreated(event)
    }
}

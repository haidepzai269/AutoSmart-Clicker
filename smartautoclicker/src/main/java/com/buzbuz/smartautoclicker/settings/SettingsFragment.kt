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
package com.buzbuz.smartautoclicker.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.Toast
import android.view.ViewGroup

import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.buzbuz.smartautoclicker.R
import com.buzbuz.smartautoclicker.core.ui.bindings.fields.setChecked
import com.buzbuz.smartautoclicker.core.ui.bindings.fields.setDescription
import com.buzbuz.smartautoclicker.core.ui.bindings.fields.setOnClickListener
import com.buzbuz.smartautoclicker.core.ui.bindings.fields.setTitle

import com.buzbuz.smartautoclicker.databinding.DialogDiagnosticsBinding
import com.buzbuz.smartautoclicker.databinding.FragmentSettingsBinding

import com.google.android.material.dialog.MaterialAlertDialogBuilder

import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class SettingsFragment : Fragment() {

    private val viewModel: SettingsViewModel by viewModels()
    private lateinit var viewBinding: FragmentSettingsBinding

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        viewBinding = FragmentSettingsBinding.inflate(inflater, container, false)
        return viewBinding.root
    }

    private fun onRootAccessAnswered(granted: Boolean) {
        Toast.makeText(
            requireContext(),
            getString(
                if (granted) R.string.toast_root_input_granted
                else R.string.toast_root_input_denied
            ),
            Toast.LENGTH_LONG,
        ).show()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        viewBinding.fieldShowScenarioFilters.apply {
            setTitle(requireContext().getString(R.string.field_show_scenario_filters_ui_title))
            setDescription(requireContext().getString(R.string.field_show_scenario_filters_ui_desc))
            setOnClickListener(viewModel::toggleScenarioFiltersUi)
        }

        viewBinding.fieldLegacyActionsUi.apply {
            setTitle(requireContext().getString(R.string.field_legacy_action_ui_title))
            setDescription(requireContext().getString(R.string.field_legacy_action_ui_desc))
            setOnClickListener(viewModel::toggleLegacyActionUi)
        }

        viewBinding.fieldLegacyNotificationUi.apply {
            setTitle(requireContext().getString(R.string.field_legacy_notification_ui_title))
            setDescription(requireContext().getString(R.string.field_legacy_notification_ui_desc))
            setOnClickListener(viewModel::toggleLegacyNotificationUi)
        }

        viewBinding.fieldForceEntireScreen.apply {
            setTitle(requireContext().getString(R.string.field_force_entire_screen_title))
            setDescription(requireContext().getString(R.string.field_force_entire_screen_desc))
            setOnClickListener(viewModel::toggleForceEntireScreenCapture)
        }

        viewBinding.fieldInputBlockWorkaround.apply {
            setTitle(requireContext().getString(R.string.field_input_block_workaround_title))
            setDescription(requireContext().getString(R.string.field_input_block_workaround_desc))
            setOnClickListener(viewModel::toggleInputBlockWorkaround)
        }

        viewBinding.fieldRootInput.apply {
            setTitle(requireContext().getString(R.string.field_root_input_title))
            setDescription(requireContext().getString(R.string.field_root_input_desc))
            setOnClickListener(viewModel::toggleRootInput)
        }

        viewBinding.fieldAccessibilityFree.apply {
            setTitle(requireContext().getString(R.string.field_accessibility_free_title))
            setDescription(requireContext().getString(R.string.field_accessibility_free_desc))
            setOnClickListener(viewModel::toggleAccessibilityFreeMode)
        }

        viewBinding.fieldPrivacySettings.apply {
            setTitle(requireContext().getString(R.string.field_privacy))
            setOnClickListener { viewModel.showPrivacySettings(requireActivity()) }
        }

        viewBinding.fieldRemoveAds.apply {
            setTitle(requireContext().getString(R.string.field_remove_ads))
            setOnClickListener { viewModel.showPurchaseActivity(requireActivity()) }
        }

        viewBinding.fieldTroubleshooting.apply {
            setTitle(requireContext().getString(R.string.field_troubleshooting))
            setOnClickListener { viewModel.showTroubleshootingDialog(requireActivity()) }
        }

        viewBinding.fieldDiagnostics.apply {
            setTitle(requireContext().getString(R.string.field_diagnostics))
            setOnClickListener { showDiagnosticsDialog() }
        }

        lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.isScenarioFiltersUiEnabled.collect(viewBinding.fieldShowScenarioFilters::setChecked) }
                launch { viewModel.isLegacyActionUiEnabled.collect(viewBinding.fieldLegacyActionsUi::setChecked) }
                launch { viewModel.isLegacyNotificationUiEnabled.collect(viewBinding.fieldLegacyNotificationUi::setChecked) }
                launch { viewModel.isEntireScreenCaptureForced.collect(viewBinding.fieldForceEntireScreen::setChecked) }
                launch { viewModel.isInputWorkaroundEnabled.collect(viewBinding.fieldInputBlockWorkaround::setChecked) }
                launch { viewModel.isRootInputEnabled.collect(viewBinding.fieldRootInput::setChecked) }
                launch { viewModel.isAccessibilityFreeModeEnabled.collect(viewBinding.fieldAccessibilityFree::setChecked) }
                launch { viewModel.shouldShowAccessibilityFreeMode.collect(::updateAccessibilityFreeVisibility) }
                launch { viewModel.rootAccessGranted.collect(::onRootAccessAnswered) }
                launch { viewModel.shouldShowInputBlockWorkaround.collect(::updateInputBlockWorkaroundVisibility) }
                launch { viewModel.shouldShowEntireScreenCapture.collect(::updateForceEntireScreenVisibility) }
                launch { viewModel.shouldShowPrivacySettings.collect(::updatePrivacySettingsVisibility) }
                launch { viewModel.shouldShowPurchase.collect(::updateRemoveAdsVisibility) }
            }
        }
    }

    /**
     * Show what this device lets the app do, in a form that can be pasted into a bug report.
     *
     * A dialog rather than a screen of its own: it is read once, by someone who is already being
     * asked for it, and never browsed.
     */
    private fun showDiagnosticsDialog() {
        val report = viewModel.diagnosticsReportText()
        val dialogBinding = DialogDiagnosticsBinding.inflate(layoutInflater).apply {
            textDiagnostics.text = report
        }

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.dialog_diagnostics_title)
            .setMessage(R.string.dialog_diagnostics_desc)
            .setView(dialogBinding.root)
            .setPositiveButton(R.string.button_diagnostics_copy) { _, _ -> copyDiagnostics(report) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun copyDiagnostics(report: String) {
        val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.dialog_diagnostics_title), report))

        // Android 13 and up shows its own copy confirmation, and a toast on top of it reads as the
        // app not knowing that.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(requireContext(), R.string.toast_diagnostics_copied, Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateForceEntireScreenVisibility(shouldBeVisible: Boolean) {
        if (shouldBeVisible) {
            viewBinding.dividerForceEntireScreen.visibility = View.VISIBLE
            viewBinding.fieldForceEntireScreen.root.visibility = View.VISIBLE
        } else {
            viewBinding.dividerForceEntireScreen.visibility = View.GONE
            viewBinding.fieldForceEntireScreen.root.visibility = View.GONE
        }
    }

    /** Hidden until root has answered yes once: see SettingsViewModel.shouldShowAccessibilityFreeMode. */
    private fun updateAccessibilityFreeVisibility(shouldBeVisible: Boolean) {
        val visibility = if (shouldBeVisible) View.VISIBLE else View.GONE
        viewBinding.dividerAccessibilityFree.visibility = visibility
        viewBinding.fieldAccessibilityFree.root.visibility = visibility
    }

    private fun updateInputBlockWorkaroundVisibility(shouldBeVisible: Boolean) {
        if (shouldBeVisible) {
            viewBinding.dividerInputBlockWorkaround.visibility = View.VISIBLE
            viewBinding.fieldInputBlockWorkaround.root.visibility = View.VISIBLE
        } else {
            viewBinding.dividerInputBlockWorkaround.visibility = View.GONE
            viewBinding.fieldInputBlockWorkaround.root.visibility = View.GONE
        }
    }

    private fun updatePrivacySettingsVisibility(shouldBeVisible: Boolean) {
        if (shouldBeVisible) {
            viewBinding.dividerPrivacySettings.visibility = View.VISIBLE
            viewBinding.fieldPrivacySettings.root.visibility = View.VISIBLE
        } else {
            viewBinding.dividerPrivacySettings.visibility = View.GONE
            viewBinding.fieldPrivacySettings.root.visibility = View.GONE
        }
    }

    private fun updateRemoveAdsVisibility(shouldBeVisible: Boolean) {
        if (shouldBeVisible) {
            viewBinding.dividerRemoveAds.visibility = View.VISIBLE
            viewBinding.fieldRemoveAds.root.visibility = View.VISIBLE
        } else {
            viewBinding.dividerRemoveAds.visibility = View.GONE
            viewBinding.fieldRemoveAds.root.visibility = View.GONE
        }
    }
}
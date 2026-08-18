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

import android.app.Activity
import android.content.Context
import android.os.Build
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModel
import com.buzbuz.smartautoclicker.core.base.workarounds.isImpactedByInputBlock
import com.buzbuz.smartautoclicker.core.common.quality.domain.QualityRepository
import com.buzbuz.smartautoclicker.core.settings.SettingsRepository
import com.buzbuz.smartautoclicker.feature.revenue.IRevenueRepository
import com.buzbuz.smartautoclicker.feature.revenue.UserBillingState
import dagger.hilt.android.lifecycle.HiltViewModel
import androidx.lifecycle.viewModelScope

import com.buzbuz.smartautoclicker.core.common.rootinput.RootInputBackend
import com.buzbuz.smartautoclicker.settings.diagnostics.EnvironmentProbe

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.flowOf
import com.buzbuz.smartautoclicker.service.AccessibilityComponentGate

import kotlinx.coroutines.flow.map
import javax.inject.Inject


@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val qualityRepository: QualityRepository,
    private val revenueRepository: IRevenueRepository,
    private val settingsRepository: SettingsRepository,
    private val rootInputBackend: RootInputBackend,
    private val environmentProbe: EnvironmentProbe,
    private val accessibilityComponentGate: AccessibilityComponentGate,
) : ViewModel() {

    /**
     * Snapshot of what this device lets the app do, taken when asked rather than observed.
     *
     * A snapshot and not a flow because it is read once to fill a dialog, and because half of what
     * goes in it only changes when a scenario runs.
     */
    fun diagnosticsReportText(): String =
        environmentProbe.probe().toReportText()

    private val _rootAccessGranted: MutableSharedFlow<Boolean> = MutableSharedFlow()
    /** Emits once per permission request, so the screen can report how it went. */
    val rootAccessGranted: SharedFlow<Boolean> = _rootAccessGranted

    val isScenarioFiltersUiEnabled: Flow<Boolean> =
        settingsRepository.isFilterScenarioUiEnabledFlow

    val isLegacyActionUiEnabled: Flow<Boolean> =
        settingsRepository.isLegacyActionUiEnabledFlow

    val isLegacyNotificationUiEnabled: Flow<Boolean> =
        settingsRepository.isLegacyNotificationUiEnabledFlow

    val isEntireScreenCaptureForced: Flow<Boolean> =
        settingsRepository.isEntireScreenCaptureForcedFlow

    val isInputWorkaroundEnabled: Flow<Boolean> =
        settingsRepository.isInputBlockWorkaroundEnabledFlow

    val isRootInputEnabled: Flow<Boolean> =
        settingsRepository.isRootInputEnabledFlow

    val isAccessibilityFreeModeEnabled: Flow<Boolean> =
        settingsRepository.isAccessibilityFreeModeEnabledFlow

    /**
     * Hidden until root has actually answered yes once.
     *
     * Offering it earlier would offer to remove the only way the device has of pressing the screen, on the strength of
     * a guess. Null means nobody has asked yet, and stays hidden for the same reason it stays silent everywhere else.
     */
    val shouldShowAccessibilityFreeMode: Flow<Boolean> =
        settingsRepository.isRootInputUsableFlow.map { usable -> usable == true }

    val shouldShowEntireScreenCapture: Flow<Boolean> =
        flowOf(Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM)

    val shouldShowPrivacySettings: Flow<Boolean> =
        revenueRepository.isPrivacySettingRequired

    val shouldShowPurchase: Flow<Boolean> =
        revenueRepository.userBillingState.map { billingState ->
            billingState != UserBillingState.PURCHASED
        }

    val shouldShowInputBlockWorkaround: Flow<Boolean> =
        flowOf(isImpactedByInputBlock())


    fun toggleScenarioFiltersUi() {
        settingsRepository.toggleFilterScenarioUi()
    }

    fun toggleLegacyActionUi() {
        settingsRepository.toggleLegacyActionUi()
    }

    fun toggleLegacyNotificationUi() {
        settingsRepository.toggleLegacyNotificationUi()
    }

    fun toggleForceEntireScreenCapture() {
        settingsRepository.toggleForceEntireScreenCapture()
    }

    fun toggleInputBlockWorkaround() {
        settingsRepository.toggleInputBlockWorkaround()
    }

    /**
     * Takes effect on the next start of the app rather than now: which service hosts the app is decided when that host
     * is created, and the one already running cannot change what it is.
     */
    fun toggleAccessibilityFreeMode() {
        // Read before the write and negated, for the same reason toggleRootInput does it: the write is asynchronous and
        // the getter reads a cache filled from it, so asking straight afterwards answers with the value from before.
        val willBeEnabled = !settingsRepository.isAccessibilityFreeModeEnabled()
        settingsRepository.toggleAccessibilityFreeMode()

        // Done here as well as on the next start, so switching back off puts the app into the system's accessibility
        // settings screen again straight away. A user who turned the mode off is usually on their way there.
        accessibilityComponentGate.setAccessibilityServiceVisible(!willBeEnabled)
    }

    fun toggleRootInput() {
        /*
         * Read before the write, and negated: the switch is about to become the opposite of what it is now.
         *
         * toggleRootInput persists asynchronously and the getter reads a cache filled from that write, so asking it
         * straight afterwards answers with the value from before the toggle -- the check was inverted in practice.
         * Switching the feature ON raised no prompt at all, which is the one thing this code exists to do, and
         * switching it OFF raised one for a feature the user had just turned off.
         */
        val willBeEnabled = !settingsRepository.isRootInputEnabled()
        settingsRepository.toggleRootInput()

        // Asked here rather than when a scenario first needs it: during a scenario the
        // dialog competes with the gestures being injected, and it is taken down again
        // as soon as the scenario ends, which looks like it flashed up and vanished.
        if (!willBeEnabled) return

        viewModelScope.launch {
            val granted = rootInputBackend.requestRootAccess()

            // Only a refusal is recorded, and deliberately so. No su means nothing downstream can
            // hold a contact, which is final and worth warning about. A granted prompt only proves
            // su works, not that the daemon behind it starts, so claiming availability from here
            // would over-promise; the backend records the whole-path answer once it has actually
            // tried. Leaving it unknown until then keeps the UI silent, which is the right
            // behaviour for a user who just granted root.
            if (!granted) settingsRepository.setLastKnownRootAvailability(false)
            _rootAccessGranted.emit(granted)
        }
    }

    fun showPrivacySettings(activity: Activity) {
        revenueRepository.startPrivacySettingUiFlow(activity)
    }

    fun showPurchaseActivity(context: Context) {
        revenueRepository.startPurchaseUiFlow(context)
    }

    fun showTroubleshootingDialog(activity: FragmentActivity) {
        qualityRepository.startTroubleshootingUiFlow(activity)
    }
}
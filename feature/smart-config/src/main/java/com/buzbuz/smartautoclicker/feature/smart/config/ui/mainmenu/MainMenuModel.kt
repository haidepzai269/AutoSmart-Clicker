/*
 * Copyright (C) 2025 Kevin Buzeau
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
package com.buzbuz.smartautoclicker.feature.smart.config.ui.mainmenu

import android.content.Context
import android.util.Log
import android.view.View

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.buzbuz.smartautoclicker.core.processing.domain.SmartProcessingRepository

import com.buzbuz.smartautoclicker.core.domain.IRepository
import com.buzbuz.smartautoclicker.core.domain.model.action.Click
import com.buzbuz.smartautoclicker.core.domain.model.action.GestureMode
import com.buzbuz.smartautoclicker.core.domain.model.action.Swipe
import com.buzbuz.smartautoclicker.core.domain.model.event.Event
import com.buzbuz.smartautoclicker.core.processing.domain.model.DetectionState
import com.buzbuz.smartautoclicker.core.settings.SettingsRepository
import com.buzbuz.smartautoclicker.core.settings.autostop.AutoStopTimer
import com.buzbuz.smartautoclicker.core.settings.autostop.NO_AUTO_STOP
import com.buzbuz.smartautoclicker.core.smart.debugging.domain.DebuggingRepository
import com.buzbuz.smartautoclicker.feature.revenue.IRevenueRepository
import com.buzbuz.smartautoclicker.feature.smart.config.domain.EditionRepository
import com.buzbuz.smartautoclicker.core.ui.monitoring.MonitoredViewsManager
import com.buzbuz.smartautoclicker.core.ui.monitoring.ViewPositioningType
import com.buzbuz.smartautoclicker.core.ui.monitoring.MonitoredViewType
import com.buzbuz.smartautoclicker.feature.revenue.UserBillingState
import com.buzbuz.smartautoclicker.feature.tutorial.domain.TutorialRepository

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

import javax.inject.Inject

/** View model for the [MainMenu]. */
class MainMenuModel @Inject constructor(
    private val smartProcessingRepository: SmartProcessingRepository,
    private val editionRepository: EditionRepository,
    private val tutorialRepository: TutorialRepository,
    private val revenueRepository: IRevenueRepository,
    private val monitoredViewsManager: MonitoredViewsManager,
    private val debuggingRepository: DebuggingRepository,
    private val repository: IRepository,
    private val settingsRepository: SettingsRepository,
    private val autoStopTimer: AutoStopTimer,
) : ViewModel() {

    /**
     * State of the shutdown timer, for the menu button.
     *
     * Two different things on purpose: what the user picked survives across runs and is what the picker shows, while
     * the remaining time only exists during a run. Reading one for the other is how a button ends up claiming a timer
     * is running when nothing is armed.
     */
    val autoStopState: StateFlow<AutoStopUiState> = combine(
        settingsRepository.autoStopDurationMsFlow,
        autoStopTimer.remainingMs,
    ) { selectedDuration, remaining ->
        AutoStopUiState(selectedDurationMs = selectedDuration, remainingMs = remaining)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, AutoStopUiState())

    /** @return the duration currently selected by the user, in milliseconds. 0 when the timer is off. */
    fun getAutoStopDurationMs(): Long = settingsRepository.autoStopDurationMs()

    /**
     * Pick how long a scenario may run before the app closes itself.
     * Applies to the run in progress as well, so the choice is never one run late.
     */
    fun setAutoStopDurationMs(durationMs: Long) {
        settingsRepository.setAutoStopDurationMs(durationMs)
        autoStopTimer.arm(durationMs)
        autoStopTimer.setRunning(smartProcessingRepository.isRunning())
    }

    /** Grant more time to a running countdown. */
    fun addAutoStopTime() {
        autoStopTimer.addTime()
    }

    private val scenarioDbId: StateFlow<Long?> = smartProcessingRepository.scenarioId
        .map { it?.databaseId }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = null,
        )

    private var paywallResultJob: Job? = null

    /** Tells if the paywall is currently displayed. */
    val paywallIsVisible: Flow<Boolean> =
        revenueRepository.isBillingFlowInProgress

    /** The current of the detection. */
    val detectionState: StateFlow<UiState> = smartProcessingRepository.detectionState
        .map { if (it == DetectionState.DETECTING) UiState.Detecting else UiState.Idle }
        .distinctUntilChanged()
        .stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            UiState.Idle,
        )

    val isMediaProjectionStarted: StateFlow<Boolean> = smartProcessingRepository.detectionState
        .map { it == DetectionState.RECORDING || it == DetectionState.DETECTING }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** Tells if the scenario can be started. Edited scenario must be synchronized and engine should allow it. */
    val isStartButtonEnabled: Flow<Boolean> = combine(
        smartProcessingRepository.canStartDetection,
        editionRepository.isEditionSynchronized,
        isMediaProjectionStarted
    ) { canStartDetection, isSynchronized, isProjectionStarted ->
        (canStartDetection || !isProjectionStarted) && isSynchronized
    }

    /**
     * How many actions of this scenario ask for something this device cannot do.
     *
     * Zero whenever root availability is unknown, which is not the same as available: warning from
     * a guess is worse than not warning, and the state reads unknown on a rooted device that has
     * not been asked yet.
     *
     * Kept as a flow rather than counted when the button is pressed so the check at that moment
     * stays synchronous, like the other pre-flight checks around it.
     */
    val unsupportedActionCount: StateFlow<Int> = combine(
        scenarioDbId,
        settingsRepository.isRootInputUsableFlow,
    ) { scenarioId, rootAvailable ->
        if (scenarioId == null || rootAvailable != false) 0
        else countRootRequiringActions(scenarioId)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    /** Tells if the detector can't work due to a native library load error. */
    val nativeLibError: Flow<Boolean> = smartProcessingRepository.detectionState
        .map { it == DetectionState.ERROR_NO_NATIVE_LIB }
        .distinctUntilChanged()

    /** Load an advertisement, if needed. Should be called before showing the paywall to reduce user waiting time. */
    fun loadAdIfNeeded(context: Context) {
        revenueRepository.loadAdIfNeeded(context)
    }

    /** Start/Stop the detection. */
    fun toggleDetection(context: Context) {
        when (detectionState.value) {
            UiState.Detecting -> stopDetection()
            UiState.Idle -> {
                if (revenueRepository.userBillingState.value.isAdRequested()) startPaywall(context)
                else startDetection(context)
            }
        }
    }

    /** Stop the detection. Returns true if it was started, false if not. */
    fun stopDetection(): Boolean {
        if (detectionState.value !is UiState.Detecting) return false

        smartProcessingRepository.stopDetection()
        return true
    }

    private fun startPaywall(context: Context) {
        revenueRepository.startPaywallUiFlow(context)

        paywallResultJob = combine(revenueRepository.isBillingFlowInProgress, revenueRepository.userBillingState) { inProgress, state ->
            if (inProgress) return@combine

            Log.d(TAG, "onPaywall finished")

            if (!state.isAdRequested()) startDetection(context)
            paywallResultJob?.cancel()
            paywallResultJob = null
        }.launchIn(viewModelScope)
    }

    private fun startDetection(context: Context) {
        viewModelScope.launch {
            smartProcessingRepository.startDetection(
                context = context,
                autoStopDuration = revenueRepository.consumeTrial(),
                liveDebugging = debuggingRepository.isDebugViewEnabled(),
                generateReport = debuggingRepository.isDebugReportEnabled(),
            )
        }
    }

    fun startScenarioEdition(onEditionStarted: () -> Unit) {
        scenarioDbId.value?.let { scenarioDatabaseId ->
            viewModelScope.launch(Dispatchers.IO) {
                if (editionRepository.startEdition(scenarioDatabaseId)) {
                    withContext(Dispatchers.Main) { onEditionStarted() }
                }
            }
        }
    }

    /** Save the configured scenario in the database. */
    fun saveScenarioChanges(onCompleted: (success: Boolean) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = editionRepository.saveEditions()

            withContext(Dispatchers.Main) {
                onCompleted(result)
            }
        }
    }

    /** Cancel all changes made by the user. */
    fun cancelScenarioChanges() {
        viewModelScope.launch(Dispatchers.IO) {
            editionRepository.stopEdition()
        }
    }

    fun monitorViews(playMenuButton: View, configMenuButton: View) {
        monitoredViewsManager.apply {
            attach(MonitoredViewType.MAIN_MENU_BUTTON_PLAY, playMenuButton, ViewPositioningType.SCREEN)
            attach(MonitoredViewType.MAIN_MENU_BUTTON_CONFIG, configMenuButton, ViewPositioningType.SCREEN)
        }
    }

    fun stopViewMonitoring() {
        monitoredViewsManager.apply {
            detach(MonitoredViewType.MAIN_MENU_BUTTON_PLAY)
            detach(MonitoredViewType.MAIN_MENU_BUTTON_CONFIG)
        }
    }

    fun shouldRestartMediaProjection(): Boolean =
        !isMediaProjectionStarted.value

    fun shouldShowStopVolumeDownTutorialDialog(): Boolean =
        detectionState.value == UiState.Idle && tutorialRepository.shouldShowStopWithVolumeDownTutorialDialog()

    fun setStopWithVolumeDownDontShowAgain(): Unit =
        tutorialRepository.setStopWithVolumeDownDontShowAgain()

    fun shouldShowDegradationWarningDialog(): Boolean =
        detectionState.value == UiState.Idle &&
                unsupportedActionCount.value > 0 &&
                !settingsRepository.isDegradationWarningDismissed()

    fun setDegradationWarningDontShowAgain(): Unit =
        settingsRepository.setDegradationWarningDismissed()

    /**
     * Actions that only the root injection path can carry out.
     *
     * Only hold, and not because the accessibility API cannot hold a contact -- on Android 8 and up
     * StrokeDescription.willContinue with continueStroke does exactly that. It is that dispatching
     * any gesture there cancels every gesture in progress, so a held contact cannot coexist with the
     * taps the rest of the scenario keeps making, which is the entire point of holding one. Spam
     * runs on either path, just less precisely.
     */
    private suspend fun countRootRequiringActions(scenarioId: Long): Int {
        val events: List<Event> =
            repository.getImageEvents(scenarioId) + repository.getTriggerEvents(scenarioId)

        return events.sumOf { event ->
            event.actions.count { action ->
                when (action) {
                    is Click -> action.gestureMode == GestureMode.HOLD
                    is Swipe -> action.gestureMode == GestureMode.HOLD
                    else -> false
                }
            }
        }
    }

    private fun UserBillingState.isAdRequested(): Boolean =
        this == UserBillingState.AD_REQUESTED
}

sealed class UiState {
    data object Detecting: UiState()
    data object Idle: UiState()
}

/**
 * State of the shutdown timer for the menu button.
 *
 * @param selectedDurationMs what the user picked, kept across runs. 0 when the timer is off.
 * @param remainingMs time left in the current run, null when nothing is counting.
 */
data class AutoStopUiState(
    val selectedDurationMs: Long = NO_AUTO_STOP,
    val remainingMs: Long? = null,
) {
    val isArmed: Boolean get() = remainingMs != null
}

private const val TAG = "MainMenuViewModel"
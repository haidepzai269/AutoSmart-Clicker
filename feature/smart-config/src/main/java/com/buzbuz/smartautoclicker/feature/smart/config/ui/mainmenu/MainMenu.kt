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
package com.buzbuz.smartautoclicker.feature.smart.config.ui.mainmenu

import android.content.DialogInterface
import android.util.Size
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.buzbuz.smartautoclicker.core.base.extensions.setLeftCompoundDrawable

import com.buzbuz.smartautoclicker.core.base.isStopScenarioKey
import com.buzbuz.smartautoclicker.core.common.overlays.base.viewModels
import com.buzbuz.smartautoclicker.core.common.overlays.manager.OverlayManager.Companion.showAsOverlay
import com.buzbuz.smartautoclicker.core.common.overlays.menu.OverlayMenu
import com.buzbuz.smartautoclicker.core.ui.utils.AnimatedStatesImageButtonController
import com.buzbuz.smartautoclicker.core.settings.autostop.AUTO_STOP_DURATIONS_MS
import com.buzbuz.smartautoclicker.core.settings.autostop.NO_AUTO_STOP
import com.buzbuz.smartautoclicker.core.ui.utils.getDynamicColorsContext
import com.buzbuz.smartautoclicker.feature.smart.config.R
import com.buzbuz.smartautoclicker.feature.smart.config.databinding.OverlayMenuBinding
import com.buzbuz.smartautoclicker.feature.smart.config.di.ScenarioConfigViewModelsEntryPoint
import com.buzbuz.smartautoclicker.feature.smart.config.ui.common.starters.newRestartMediaProjectionStarterOverlay
import com.buzbuz.smartautoclicker.feature.smart.config.ui.mainmenu.debugging.LiveDebuggingActionsAdapter
import com.buzbuz.smartautoclicker.feature.smart.config.ui.mainmenu.debugging.LiveDebuggingEventsAdapter
import com.buzbuz.smartautoclicker.feature.smart.debugging.ui.view.DebugOverlayView
import com.buzbuz.smartautoclicker.feature.smart.config.ui.mainmenu.debugging.LiveDebuggingUiState
import com.buzbuz.smartautoclicker.feature.smart.config.ui.mainmenu.debugging.LiveDebuggingViewModel
import com.buzbuz.smartautoclicker.feature.smart.config.ui.scenario.ScenarioDialog
import com.buzbuz.smartautoclicker.feature.tutorial.ui.dialogs.createStopWithVolumeDownTutorialDialog

import com.google.android.material.dialog.MaterialAlertDialogBuilder

import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

import java.util.Locale

/**
 * [OverlayMenu] implementation for displaying the main menu overlay.
 *
 * This is the menu displayed once the service is started via the [com.buzbuz.smartautoclicker.scenarios.ScenarioActivity]
 * once the user has selected a scenario to be used. It allows the user to start the detection on the currently loaded
 * scenario, as well as editing the attached list of events.
 *
 * There is no overlay views attached to this overlay menu, meaning that the user will always be able to clicks on the
 * Activities displayed below it.
 */
class MainMenu(private val onStopClicked: () -> Unit) : OverlayMenu() {

    /** The view model for this menu. */
    private val viewModel: MainMenuModel by viewModels(
        entryPoint = ScenarioConfigViewModelsEntryPoint::class.java,
        creator = { mainMenuViewModel() },
    )

    /** The view model for the live debugging. */
    private val debuggingViewModel: LiveDebuggingViewModel by viewModels(
        entryPoint = ScenarioConfigViewModelsEntryPoint::class.java,
        creator = { liveDebuggingViewModel() },
    )

    private var isHiddenForPaywall: Boolean = false

    /** View binding for the content of the overlay. */
    private lateinit var viewBinding: OverlayMenuBinding
    /** Controls the animations of the play/pause button. */
    private lateinit var playPauseButtonController: AnimatedStatesImageButtonController
    /** Adapter upon actions being executed while in live debugging. */
    private val debugLiveEventsAdapter: LiveDebuggingEventsAdapter = LiveDebuggingEventsAdapter()

    /** Draws the condition markers over the screen. Null until the menu is created. */
    private var debugConditionsView: DebugOverlayView? = null

    /** The coroutine job for the observable used in debug mode. Null when not in debug mode. */
    private var debugObservableJob: Job? = null

    /**
     * Tells if this service has handled onKeyEvent with ACTION_DOWN for a key in order to return
     * the correct value when ACTION_UP is received.
     */
    private var keyDownHandled: Boolean = false

    override fun onCreateMenu(layoutInflater: LayoutInflater): ViewGroup {
        playPauseButtonController = AnimatedStatesImageButtonController(
            context = context,
            state1StaticRes = R.drawable.ic_play_arrow,
            state2StaticRes = R.drawable.ic_pause,
            state1to2AnimationRes = R.drawable.anim_play_pause,
            state2to1AnimationRes = R.drawable.anim_pause_play,
        )
        viewBinding = OverlayMenuBinding.inflate(layoutInflater)
        playPauseButtonController.attachView(viewBinding.btnPlay)

        return viewBinding.root
    }

    override fun onCreate() {
        super.onCreate()

        // Ensure the debug view state is correct
        viewBinding.layoutDebug.visibility = View.GONE
        viewBinding.debugEventList.adapter = debugLiveEventsAdapter
        // Rows appear and update several times a second; animating that turns the
        // panel into a flicker rather than something readable.
        viewBinding.debugEventList.itemAnimator = null

        setOverlayViewVisibility(false)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.CREATED) {
                launch { viewModel.paywallIsVisible.collect(::updateVisibilityForPaywall) }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.isStartButtonEnabled.collect(::updatePlayPauseButtonEnabledState) }
                launch { viewModel.isMediaProjectionStarted.collect(::updateProjectionErrorBadge) }
                launch { viewModel.detectionState.collect(::updateDetectionState) }
                launch { viewModel.nativeLibError.collect(::showNativeLibErrorDialogIfNeeded) }
                launch { viewModel.autoStopState.collect(::updateAutoStopButton) }
                launch { debuggingViewModel.isDebugging.collect(::updateDebugOverlayViewVisibility) }
            }
        }
    }

    override fun onStart() {
        super.onStart()

        viewModel.monitorViews(
            playMenuButton = viewBinding.btnPlay,
            configMenuButton = viewBinding.btnClickList,
        )

        // Start loading advertisement if needed
        viewModel.loadAdIfNeeded(context)
    }

    override fun onStop() {
        super.onStop()
        viewModel.stopViewMonitoring()
    }

    override fun onDestroy() {
        super.onDestroy()
        playPauseButtonController.detachView()
    }

    override fun onKeyEvent(keyEvent: KeyEvent): Boolean {
        if (!keyEvent.isStopScenarioKey()) return false

        when (keyEvent.action) {
            KeyEvent.ACTION_DOWN -> {
                if (viewModel.stopDetection()) {
                    keyDownHandled = true
                    return true
                }
            }

            KeyEvent.ACTION_UP -> {
                if (keyDownHandled) {
                    keyDownHandled = false
                    return true
                }
            }
        }

        return false
    }

    override fun onMenuItemClicked(viewId: Int) {
        when (viewId) {
            R.id.btn_play -> onPlayPauseClicked()
            R.id.btn_click_list -> onConfigureClicked()
            R.id.btn_stop -> onStopClicked()
            R.id.btn_timer -> onTimerClicked()
        }
    }

    override fun getWindowMaximumSize(backgroundView: ViewGroup): Size {
        val bgSize = super.getWindowMaximumSize(backgroundView)
        return Size(
            bgSize.width + context.resources.getDimensionPixelSize(R.dimen.overlay_debug_panel_width),
            bgSize.height,
        )
    }

    fun onMediaProjectionLost() {
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.CREATED)) return

        overlayManager.navigateUpToRoot(context)
        viewModel.cancelScenarioChanges()
    }

    /**
     * The button never shows a countdown itself: it is an icon in a floating strip, and cramming a clock in there
     * makes both unreadable. It says armed or not, and the time left is spoken by the picker and the notification.
     */
    private fun updateAutoStopButton(state: AutoStopUiState) {
        viewBinding.btnTimer.isSelected = state.isArmed
        viewBinding.btnTimer.alpha = if (state.isArmed) 1f else 0.5f
    }

    private fun onTimerClicked() {
        val currentState = viewModel.autoStopState.value
        val durations = AUTO_STOP_DURATIONS_MS
        val checkedIndex = durations.indexOf(viewModel.getAutoStopDurationMs()).coerceAtLeast(0)

        val builder = MaterialAlertDialogBuilder(context.getDynamicColorsContext(R.style.AppTheme))
            /*
             * The remaining time goes in the title, never in the message.
             *
             * AlertController only attaches the single choice list when no message is set: adding one made the
             * duration list silently disappear the moment a timer was armed, which is exactly when the user wants
             * to change or cancel it.
             */
            .setTitle(
                if (currentState.isArmed) context.getString(
                    R.string.dialog_title_auto_stop_running,
                    formatAutoStopRemaining(currentState.remainingMs ?: 0L),
                )
                else context.getString(R.string.dialog_title_auto_stop)
            )
            .setSingleChoiceItems(
                durations.map(::autoStopDurationLabel).toTypedArray(),
                checkedIndex,
            ) { dialog: DialogInterface, which: Int ->
                viewModel.setAutoStopDurationMs(durations[which])
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)

        // Only offered while something is actually counting: adding time to a timer that is not armed means nothing.
        if (currentState.isArmed) {
            builder.setPositiveButton(R.string.dialog_button_auto_stop_add_time) { _: DialogInterface, _: Int ->
                viewModel.addAutoStopTime()
            }
        }

        builder.create().showAsOverlay()
    }

    private fun autoStopDurationLabel(durationMs: Long): String = when {
        durationMs <= NO_AUTO_STOP -> context.getString(R.string.item_auto_stop_off)
        durationMs < ONE_HOUR_MS -> context.getString(
            R.string.item_auto_stop_minutes,
            (durationMs / ONE_MINUTE_MS).toInt(),
        )
        else -> context.getString(R.string.item_auto_stop_hours, (durationMs / ONE_HOUR_MS).toInt())
    }

    private fun formatAutoStopRemaining(remainingMs: Long): String {
        val totalSeconds = remainingMs / 1_000L
        return String.format(
            Locale.getDefault(),
            "%02d:%02d:%02d",
            totalSeconds / 3600,
            (totalSeconds % 3600) / 60,
            totalSeconds % 60,
        )
    }

    private fun onConfigureClicked() {
        if (viewModel.shouldRestartMediaProjection()) {
            showRestartMediaProjectionScreen()
            return
        }

        viewModel.startScenarioEdition {
            showScenarioConfigDialog()
        }
    }

    private fun onPlayPauseClicked() {
        if (viewModel.shouldRestartMediaProjection()) {
            showRestartMediaProjectionScreen()
            return
        }

        if (viewModel.shouldShowStopVolumeDownTutorialDialog()) {
            showStopVolumeDownTutorialDialog()
            return
        }

        // Last chance to say it: the mode dropdown warns when the choice is made, but a scenario
        // built before root was ever asked for, or imported from somewhere else, never went past
        // that screen on this device.
        if (viewModel.shouldShowDegradationWarningDialog()) {
            showDegradationWarningDialog()
            return
        }

        viewModel.toggleDetection(context)
    }

    /** Refresh the play menu item according to the scenario state. */
    private fun updatePlayPauseButtonEnabledState(canStartDetection: Boolean) =
        setMenuItemViewEnabled(viewBinding.btnPlay, canStartDetection)

    /** Refresh the menu layout according to the detection state. */
    private fun updateDetectionState(newState: UiState) {
        val currentState = viewBinding.btnPlay.tag
        if (currentState == newState) return

        viewBinding.btnPlay.tag = newState
        when (newState) {
            UiState.Idle -> {
                if (currentState == null) {
                    playPauseButtonController.toState1(false)
                } else {
                    animateLayoutChanges {
                        setMenuItemVisibility(viewBinding.btnStop, true)
                        setMenuItemVisibility(viewBinding.btnClickList, true)
                        playPauseButtonController.toState1(true)
                    }
                }
            }

            UiState.Detecting -> {
                if (currentState == null) {
                    playPauseButtonController.toState2(false)
                } else {
                    animateLayoutChanges {
                        setMenuItemVisibility(viewBinding.btnStop, false)
                        setMenuItemVisibility(viewBinding.btnClickList, false)
                        playPauseButtonController.toState2(true)
                    }
                }
            }
        }
    }

    private fun updateVisibilityForPaywall(isHidden: Boolean) {
        if (isHidden) {
            isHiddenForPaywall = true
            hide()
        } else if (isHiddenForPaywall) {
            isHiddenForPaywall = false
            show()
        }
    }

    private fun updateProjectionErrorBadge(isProjectionStarted: Boolean) {
        viewBinding.errorBadge.visibility = if (isProjectionStarted) View.GONE else View.VISIBLE
    }

    /**
     * Change the debug state of this UI.
     * @param isVisible true when the debug view should be shown, false to hide it.
     */
    private fun updateDebugOverlayViewVisibility(isVisible: Boolean) {
        // The marker layer follows debugging, and nothing else.
        //
        // It used to be shown for the whole session whatever the debugging state: a full screen translucent layer
        // stacked over whatever the device was doing, from the moment the menu appeared until the service died.
        // Measured on the device, the app owned two windows with detection not even running, the second one 960x540.
        setOverlayViewVisibility(isVisible)

        if (isVisible && debugObservableJob == null) {
            viewBinding.layoutDebug.visibility = View.VISIBLE
            debugObservableJob = observeDebugValues()

        } else if (!isVisible && debugObservableJob != null) {
            debugObservableJob?.cancel()
            debugObservableJob = null

            updateLiveDebugUiState(emptyList())
            viewBinding.layoutDebug.visibility = View.GONE
            // Cleared as well as hidden: the boxes of the last matching pass stayed painted over the screen until
            // the service was restarted, because hiding the panel never touched the markers themselves.
            debugConditionsView?.clear()
        }
    }

    /**
     * Observe the values for the debug and update the debug views.
     * @return the coroutine job for the observable. Can be cancelled to stop the observation.
     */
    /**
     * A transparent layer over the screen, marking where each condition of the last
     * matching Event was looked for and whether it was found.
     */
    override fun onCreateOverlayView(): View =
        DebugOverlayView(context).also { view -> debugConditionsView = view }

    /**
     * The markers are not part of the menu's show and hide animation.
     *
     * Being animated with it meant every start of the menu forced them visible again, overriding the state debugging
     * had asked for -- which is how a layer nobody had turned on ended up covering the screen for the whole session.
     */
    override fun animateOverlayView(): Boolean = false

    /**
     * The condition markers are something to look at, never something to press.
     *
     * Without this the layer covers the whole screen and takes every touch with it,
     * so the device underneath stops responding entirely -- which is a far worse
     * thing to ship than no markers at all.
     */
    override fun onCreateOverlayViewLayoutParams(): WindowManager.LayoutParams =
        super.onCreateOverlayViewLayoutParams().apply {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }

    private fun observeDebugValues() = lifecycleScope.launch {
        repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch {
                debuggingViewModel.debugRecentEvents.collect(::updateLiveDebugUiState)
            }
            launch {
                debuggingViewModel.debugConditionResults.collect { results ->
                    debugConditionsView?.setResults(results)
                }
            }
            // Where the gestures actually pressed, which is not where the conditions were found as soon as a random
            // zone, a click offset or the position jitter is in play.
            launch {
                debuggingViewModel.debugActionPoints.collect { points ->
                    debugConditionsView?.addGesturePoints(points)
                }
            }
        }
    }

    private fun updateLiveDebugUiState(uiStates: List<LiveDebuggingUiState>) {
        debugLiveEventsAdapter.submitList(uiStates)
    }

    private fun showScenarioConfigDialog() =
        overlayManager.navigateTo(
            context = context,
            newOverlay = ScenarioDialog(
                onConfigDiscarded = viewModel::cancelScenarioChanges,
                onConfigSaved = { viewModel.saveScenarioChanges { success -> if (!success) showScenarioSaveErrorDialog() } },
            ),
            hideCurrent = true,
        )

    private fun showScenarioSaveErrorDialog() {
        MaterialAlertDialogBuilder(context.getDynamicColorsContext(R.style.AppTheme))
            .setTitle(R.string.dialog_overlay_title_warning)
            .setMessage(R.string.error_dialog_message_scenario_saving)
            .setPositiveButton(R.string.generic_modify) { _: DialogInterface, _: Int ->
                showScenarioConfigDialog()
            }
            .setNegativeButton(android.R.string.cancel) { _: DialogInterface, _: Int ->
                viewModel.cancelScenarioChanges()
            }
            .create()
            .showAsOverlay()
    }

    private fun showStopVolumeDownTutorialDialog() {
        context.createStopWithVolumeDownTutorialDialog(
            theme = R.style.AppTheme,
            onDismissed = { showAgain ->
                if (!showAgain) viewModel.setStopWithVolumeDownDontShowAgain()
                viewModel.toggleDetection(context)
            }
        ).showAsOverlay()
    }

    /**
     * Warn that part of this scenario will not run as configured, then start anyway.
     *
     * Never blocks the start: root can be granted between now and the next attempt, and refusing
     * to run on a state read this early is the mistake that made lanes silently take no slot.
     */
    private fun showDegradationWarningDialog() {
        val count = viewModel.unsupportedActionCount.value

        MaterialAlertDialogBuilder(context.getDynamicColorsContext(R.style.AppTheme))
            .setTitle(R.string.dialog_overlay_title_warning)
            .setMessage(context.resources.getQuantityString(R.plurals.message_degraded_actions, count, count))
            .setPositiveButton(android.R.string.ok) { _: DialogInterface, _: Int ->
                viewModel.toggleDetection(context)
            }
            .setNegativeButton(R.string.message_dont_show_again) { _: DialogInterface, _: Int ->
                viewModel.setDegradationWarningDontShowAgain()
                viewModel.toggleDetection(context)
            }
            .create()
            .showAsOverlay()
    }

    private fun showNativeLibErrorDialogIfNeeded(haveError: Boolean) {
        if (!haveError) return

        MaterialAlertDialogBuilder(context.getDynamicColorsContext(R.style.AppTheme))
            .setTitle(R.string.dialog_overlay_title_warning)
            .setMessage(R.string.error_dialog_message_error_native_lib)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                onStopClicked()
            }
            .create()
            .showAsOverlay()
    }

    private fun showRestartMediaProjectionScreen() {
        overlayManager.navigateTo(
            context = context,
            newOverlay = newRestartMediaProjectionStarterOverlay(context),
            hideCurrent = true,
        )
    }
}
private const val ONE_MINUTE_MS = 60 * 1000L
private const val ONE_HOUR_MS = 60 * ONE_MINUTE_MS

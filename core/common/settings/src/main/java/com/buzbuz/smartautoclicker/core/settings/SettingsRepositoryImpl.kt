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
package com.buzbuz.smartautoclicker.core.settings

import com.buzbuz.smartautoclicker.core.base.di.Dispatcher
import com.buzbuz.smartautoclicker.core.base.di.HiltCoroutineDispatchers.IO
import com.buzbuz.smartautoclicker.core.settings.autostop.NO_AUTO_STOP
import com.buzbuz.smartautoclicker.core.settings.data.SettingsDataSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Whether anything can count on the root injection path.
 *
 * A rule of its own rather than a lambda inline, because getting it wrong is not visible: reading
 * availability alone reported a rooted device with the feature switched off as perfectly capable,
 * while every hold on it silently became a tap. Off beats unknown; unknown only survives while the
 * setting is on.
 */
internal fun resolveRootInputUsable(lastKnownAvailable: Boolean?, settingEnabled: Boolean): Boolean? =
    if (!settingEnabled) false else lastKnownAvailable

@Singleton
internal class SettingsRepositoryImpl @Inject constructor(
    @Dispatcher(IO) ioDispatcher: CoroutineDispatcher,
    private val dataSource: SettingsDataSource,
) : SettingsRepository {

    private val coroutineScope: CoroutineScope = CoroutineScope(ioDispatcher + SupervisorJob())

    init {
        // Drawn as early as anything in the app can draw it, so the first scenario of a fresh install already runs with
        // this installation's own randomization rather than the one every other copy shares.
        coroutineScope.launch { dataSource.ensureInstallSeed() }
    }

    private val _isLegacyActionUiEnabledFlow: StateFlow<Boolean> = dataSource.isLegacyActionUiEnabled()
        .stateIn(coroutineScope, SharingStarted.Eagerly, false)
    override val isLegacyActionUiEnabledFlow: Flow<Boolean> = _isLegacyActionUiEnabledFlow

    private val _isLegacyNotificationUiEnabledFlow: StateFlow<Boolean> = dataSource.isLegacyNotificationUiEnabled()
        .stateIn(coroutineScope, SharingStarted.Eagerly, false)
    override val isLegacyNotificationUiEnabledFlow: Flow<Boolean> = _isLegacyNotificationUiEnabledFlow

    private val _isEntireScreenCaptureForcedFlow: StateFlow<Boolean> = dataSource.isEntireScreenCaptureForced()
        .stateIn(coroutineScope, SharingStarted.Eagerly, false)
    override val isEntireScreenCaptureForcedFlow: Flow<Boolean> = _isEntireScreenCaptureForcedFlow

    private val _isFilterScenarioUiEnabled: StateFlow<Boolean> = dataSource.isFilterScenarioUiEnabled()
        .stateIn(coroutineScope, SharingStarted.Eagerly, false)
    override val isFilterScenarioUiEnabledFlow: Flow<Boolean> = _isFilterScenarioUiEnabled

    private val _isInputBlockWorkaroundEnabledFlow: StateFlow<Boolean> = dataSource.isInputBlockWorkaroundEnabled()
        .stateIn(coroutineScope, SharingStarted.Eagerly, false)
    override val isInputBlockWorkaroundEnabledFlow: Flow<Boolean> = _isInputBlockWorkaroundEnabledFlow

    private val _isRootInputEnabledFlow: StateFlow<Boolean> = dataSource.isRootInputEnabled()
        .stateIn(coroutineScope, SharingStarted.Eagerly, true)
    override val isRootInputEnabledFlow: Flow<Boolean> = _isRootInputEnabledFlow

    // Starts at null on purpose, and null is not "no root": it is "nobody has asked yet".
    private val _lastKnownRootAvailabilityFlow: StateFlow<Boolean?> = dataSource.lastKnownRootAvailability()
        .stateIn(coroutineScope, SharingStarted.Eagerly, null)
    override val lastKnownRootAvailabilityFlow: Flow<Boolean?> = _lastKnownRootAvailabilityFlow

    // Off beats unknown: switching the feature off is a decision, and behaves exactly like having
    // no root at all. Unknown only survives when the setting is on and nobody has asked yet.
    private val _isRootInputUsableFlow: StateFlow<Boolean?> = combine(
        _lastKnownRootAvailabilityFlow,
        _isRootInputEnabledFlow,
    ) { available, enabled -> resolveRootInputUsable(available, enabled) }
        .stateIn(coroutineScope, SharingStarted.Eagerly, null)
    override val isRootInputUsableFlow: Flow<Boolean?> = _isRootInputUsableFlow

    // Off by default: turning it on takes the accessibility service away, and on a device where the root path does not
    // work that leaves nothing able to press the screen at all.
    private val _isAccessibilityFreeModeEnabledFlow: StateFlow<Boolean> = dataSource.isAccessibilityFreeModeEnabled()
        .stateIn(coroutineScope, SharingStarted.Eagerly, false)
    override val isAccessibilityFreeModeEnabledFlow: Flow<Boolean> = _isAccessibilityFreeModeEnabledFlow

    // Drawn here rather than on first use: it has to exist before anything reads it, and the read is synchronous.
    private val _installSeedFlow: StateFlow<Long> = dataSource.installSeed()
        .stateIn(coroutineScope, SharingStarted.Eagerly, 0L)
    override val installSeedFlow: Flow<Long> = _installSeedFlow

    private val _isDegradationWarningDismissedFlow: StateFlow<Boolean> = dataSource.isDegradationWarningDismissed()
        .stateIn(coroutineScope, SharingStarted.Eagerly, false)

    private val _autoStopDurationMsFlow: StateFlow<Long> = dataSource.autoStopDurationMs()
        .stateIn(coroutineScope, SharingStarted.Eagerly, NO_AUTO_STOP)
    override val autoStopDurationMsFlow: Flow<Long> = _autoStopDurationMsFlow


    override fun isFilterScenarioUiEnabled(): Boolean =
        _isFilterScenarioUiEnabled.value


    override fun toggleFilterScenarioUi() {
        coroutineScope.launch {
            dataSource.toggleFilterScenarioUi()
        }
    }


    override fun isLegacyActionUiEnabled(): Boolean =
        _isLegacyActionUiEnabledFlow.value

    override fun toggleLegacyActionUi() {
        coroutineScope.launch {
            dataSource.toggleLegacyActionUi()
        }
    }


    override fun isLegacyNotificationUiEnabled(): Boolean =
        _isLegacyNotificationUiEnabledFlow.value

    override fun toggleLegacyNotificationUi() {
        coroutineScope.launch {
            dataSource.toggleLegacyNotificationUi()
        }
    }


    override fun isEntireScreenCaptureForced(): Boolean =
        _isEntireScreenCaptureForcedFlow.value

    override fun toggleForceEntireScreenCapture() {
        coroutineScope.launch {
            dataSource.toggleForceEntireScreenCapture()
        }
    }


    override fun isInputBlockWorkaroundEnabled(): Boolean =
        _isInputBlockWorkaroundEnabledFlow.value

    override fun toggleInputBlockWorkaround() {
        coroutineScope.launch {
            dataSource.toggleInputBlockWorkaround()
        }
    }


    override fun isRootInputEnabled(): Boolean =
        _isRootInputEnabledFlow.value

    override fun toggleRootInput() {
        coroutineScope.launch {
            dataSource.toggleRootInput()
        }
    }


    override fun lastKnownRootAvailability(): Boolean? =
        _lastKnownRootAvailabilityFlow.value

    override fun setLastKnownRootAvailability(available: Boolean) {
        coroutineScope.launch {
            dataSource.setLastKnownRootAvailability(available)
        }
    }


    override fun isRootInputUsable(): Boolean? =
        _isRootInputUsableFlow.value


    override fun isAccessibilityFreeModeEnabled(): Boolean =
        _isAccessibilityFreeModeEnabledFlow.value

    override fun installSeed(): Long =
        _installSeedFlow.value

    override fun toggleAccessibilityFreeMode() {
        coroutineScope.launch {
            dataSource.toggleAccessibilityFreeMode()
        }
    }


    override fun autoStopDurationMs(): Long =
        _autoStopDurationMsFlow.value

    override suspend fun awaitAutoStopDurationMs(): Long =
        dataSource.autoStopDurationMs().first()

    override fun setAutoStopDurationMs(durationMs: Long) {
        coroutineScope.launch {
            dataSource.setAutoStopDurationMs(durationMs)
        }
    }


    override fun isDegradationWarningDismissed(): Boolean =
        _isDegradationWarningDismissedFlow.value

    override fun setDegradationWarningDismissed() {
        coroutineScope.launch {
            dataSource.setDegradationWarningDismissed()
        }
    }
}
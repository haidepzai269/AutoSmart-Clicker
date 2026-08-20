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
package com.buzbuz.smartautoclicker.core.settings.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey

import com.buzbuz.smartautoclicker.core.base.PreferencesDataStore
import com.buzbuz.smartautoclicker.core.base.di.Dispatcher
import com.buzbuz.smartautoclicker.core.base.di.HiltCoroutineDispatchers.IO
import com.buzbuz.smartautoclicker.core.base.workarounds.isImpactedByInputBlock
import com.buzbuz.smartautoclicker.core.settings.autostop.NO_AUTO_STOP

import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random


@Singleton
internal class SettingsDataSource @Inject constructor(
    @ApplicationContext context: Context,
    @Dispatcher(IO) ioDispatcher: CoroutineDispatcher,
) {

    internal companion object {
        const val PREFERENCES_FILE_NAME = "settings"

        val KEY_IS_FILTER_SCENARIO_UI_ENABLED: Preferences.Key<Boolean> =
            booleanPreferencesKey("isFilterScenarioUiEnabled")
        val KEY_IS_LEGACY_ACTION_UI: Preferences.Key<Boolean> =
            booleanPreferencesKey("isLegacyActionUiEnabled")
        val KEY_IS_LEGACY_NOTIFICATION_UI: Preferences.Key<Boolean> =
            booleanPreferencesKey("isLegacyNotificationUiEnabled")
        val KEY_FORCE_ENTIRE_SCREEN: Preferences.Key<Boolean> =
            booleanPreferencesKey("forceEntireScreen")
        val KEY_INPUT_BLOCK_WORKAROUND: Preferences.Key<Boolean> =
            booleanPreferencesKey("inputBlockWorkaround")
        val KEY_ROOT_INPUT: Preferences.Key<Boolean> =
            booleanPreferencesKey("rootInputEnabled")
        val KEY_ROOT_LAST_KNOWN: Preferences.Key<Boolean> =
            booleanPreferencesKey("rootLastKnownAvailable")
        val KEY_ACCESSIBILITY_FREE: Preferences.Key<Boolean> =
            booleanPreferencesKey("accessibilityFreeMode")
        val KEY_INSTALL_SEED: Preferences.Key<Long> =
            longPreferencesKey("installSeed")
        val KEY_DEGRADATION_WARNING_DISMISSED: Preferences.Key<Boolean> =
            booleanPreferencesKey("degradationWarningDismissed")
        val KEY_AUTO_STOP_DURATION_MS: Preferences.Key<Long> =
            longPreferencesKey("autoStopDurationMs")
    }

    private val dataStore: PreferencesDataStore =
        PreferencesDataStore(
            context = context,
            dispatcher = ioDispatcher,
            fileName = PREFERENCES_FILE_NAME,
            migrations = listOf(LegacySettingsMigration(context, ioDispatcher))
        )

    internal fun isFilterScenarioUiEnabled(): Flow<Boolean> =
        dataStore.data.map { preferences -> preferences[KEY_IS_FILTER_SCENARIO_UI_ENABLED] ?: true }

    internal suspend fun toggleFilterScenarioUi() =
        dataStore.edit { preferences ->
            preferences[KEY_IS_FILTER_SCENARIO_UI_ENABLED] = !(preferences[KEY_IS_FILTER_SCENARIO_UI_ENABLED] ?: true)
        }

    internal fun isLegacyActionUiEnabled(): Flow<Boolean> =
        dataStore.data.map { preferences -> preferences[KEY_IS_LEGACY_ACTION_UI] ?: false }

    internal suspend fun toggleLegacyActionUi() =
        dataStore.edit { preferences ->
            preferences[KEY_IS_LEGACY_ACTION_UI] = !(preferences[KEY_IS_LEGACY_ACTION_UI] ?: false)
        }

    internal fun isLegacyNotificationUiEnabled(): Flow<Boolean> =
        dataStore.data.map { preferences -> preferences[KEY_IS_LEGACY_NOTIFICATION_UI] ?: false }

    internal suspend fun toggleLegacyNotificationUi() =
        dataStore.edit { preferences ->
            preferences[KEY_IS_LEGACY_NOTIFICATION_UI] = !(preferences[KEY_IS_LEGACY_NOTIFICATION_UI] ?: false)
        }

    internal fun isEntireScreenCaptureForced(): Flow<Boolean> =
        dataStore.data.map { preferences -> preferences[KEY_FORCE_ENTIRE_SCREEN] ?: false }

    internal suspend fun toggleForceEntireScreenCapture() =
        dataStore.edit { preferences ->
            preferences[KEY_FORCE_ENTIRE_SCREEN] = !(preferences[KEY_FORCE_ENTIRE_SCREEN] ?: false)
        }

    internal fun isInputBlockWorkaroundEnabled(): Flow<Boolean> =
        dataStore.data.map { preferences -> preferences[KEY_INPUT_BLOCK_WORKAROUND] ?: false }

    internal suspend fun toggleInputBlockWorkaround() {
        if (!isImpactedByInputBlock()) return
        dataStore.edit { preferences ->
            preferences[KEY_INPUT_BLOCK_WORKAROUND] = !(preferences[KEY_INPUT_BLOCK_WORKAROUND] ?: false)
        }
    }

    /** Enabled by default: it only ever engages on a device where root is available. */
    internal fun isRootInputEnabled(): Flow<Boolean> =
        dataStore.data.map { preferences -> preferences[KEY_ROOT_INPUT] ?: true }

    internal suspend fun toggleRootInput() =
        dataStore.edit { preferences ->
            preferences[KEY_ROOT_INPUT] = !(preferences[KEY_ROOT_INPUT] ?: true)
        }

    /**
     * Whether root was available the last time the device was actually asked, null until it has
     * been asked once.
     *
     * Asking is not free: it spawns su, which can sit on a manager dialog for as long as the user
     * takes to answer it, and reading that pipe answers to neither thread interruption nor
     * coroutine cancellation. The answer is therefore recorded here whenever something already
     * had a reason to ask, so that a screen wanting to know can read it without asking again.
     * Null is meaningful and must stay distinct from false: it means unknown, and callers are
     * expected to say nothing rather than guess.
     */
    internal fun lastKnownRootAvailability(): Flow<Boolean?> =
        dataStore.data.map { preferences -> preferences[KEY_ROOT_LAST_KNOWN] }

    internal suspend fun setLastKnownRootAvailability(available: Boolean) =
        dataStore.edit { preferences -> preferences[KEY_ROOT_LAST_KNOWN] = available }

    /**
     * Whether the app should run without an accessibility service at all.
     *
     * Off by default, and deliberately not the kind of default that can be flipped for everyone: switching it on
     * removes the only way most devices have of pressing the screen. It is worth having because an enabled
     * accessibility service is listed by AccessibilityManager.getEnabledAccessibilityServiceList together with its
     * gesture capability, which any app reads with no permission, and no amount of care over the injected events hides
     * a name sitting in that list.
     */
    internal fun isAccessibilityFreeModeEnabled(): Flow<Boolean> =
        dataStore.data.map { preferences -> preferences[KEY_ACCESSIBILITY_FREE] ?: false }

    internal suspend fun toggleAccessibilityFreeMode() =
        dataStore.edit { preferences ->
            preferences[KEY_ACCESSIBILITY_FREE] = !(preferences[KEY_ACCESSIBILITY_FREE] ?: false)
        }

    /**
     * A number drawn once per installation and never again, used to give this copy of the app its own randomization.
     *
     * Everything the app randomizes is drawn from the same published constants, so two people running the same
     * scenario file produce the same *distribution* of positions and delays -- different rolls, identical shape. The
     * research on detecting bots by cross-account similarity keys on exactly that: bots resemble each other because
     * they share a program. This seed is what stops the shared scenario file from being a shared fingerprint.
     *
     * 0 means "not drawn yet", and callers must read it as "randomize exactly as configured", never as a seed value.
     */
    internal fun installSeed(): Flow<Long> =
        dataStore.data.map { preferences -> preferences[KEY_INSTALL_SEED] ?: 0L }

    /** Draw the seed if this installation has never had one. Does nothing on every later call. */
    internal suspend fun ensureInstallSeed() =
        dataStore.edit { preferences ->
            if (preferences[KEY_INSTALL_SEED] == null || preferences[KEY_INSTALL_SEED] == 0L) {
                // Nanoseconds rather than milliseconds: two instances of the same emulator image, started together by
                // the same script, can share a millisecond.
                preferences[KEY_INSTALL_SEED] = Random(System.nanoTime()).nextLong()
            }
        }

    /** Whether the user asked not to be told again that a scenario will run degraded. */
    internal fun isDegradationWarningDismissed(): Flow<Boolean> =
        dataStore.data.map { preferences -> preferences[KEY_DEGRADATION_WARNING_DISMISSED] ?: false }

    internal suspend fun setDegradationWarningDismissed() =
        dataStore.edit { preferences -> preferences[KEY_DEGRADATION_WARNING_DISMISSED] = true }

    /** How long a scenario may run before the app shuts itself down. 0 means no timer, and is the default. */
    internal fun autoStopDurationMs(): Flow<Long> =
        dataStore.data.map { preferences -> preferences[KEY_AUTO_STOP_DURATION_MS] ?: NO_AUTO_STOP }

    internal suspend fun setAutoStopDurationMs(durationMs: Long) =
        dataStore.edit { preferences ->
            preferences[KEY_AUTO_STOP_DURATION_MS] = durationMs.coerceAtLeast(NO_AUTO_STOP)
        }
}
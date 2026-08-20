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
package com.buzbuz.smartautoclicker.core.settings

import kotlinx.coroutines.flow.Flow


interface SettingsRepository {

    val isLegacyActionUiEnabledFlow: Flow<Boolean>
    fun isLegacyActionUiEnabled(): Boolean
    fun toggleLegacyActionUi()

    val isLegacyNotificationUiEnabledFlow: Flow<Boolean>
    fun isLegacyNotificationUiEnabled(): Boolean
    fun toggleLegacyNotificationUi()

    val isEntireScreenCaptureForcedFlow: Flow<Boolean>
    fun isEntireScreenCaptureForced(): Boolean
    fun toggleForceEntireScreenCapture()

    val isFilterScenarioUiEnabledFlow: Flow<Boolean>
    fun isFilterScenarioUiEnabled(): Boolean
    fun toggleFilterScenarioUi()

    val isInputBlockWorkaroundEnabledFlow: Flow<Boolean>
    fun isInputBlockWorkaroundEnabled(): Boolean
    fun toggleInputBlockWorkaround()

    val isRootInputEnabledFlow: Flow<Boolean>
    fun isRootInputEnabled(): Boolean
    fun toggleRootInput()

    /**
     * Whether root was available the last time the device was actually asked, null until it has
     * been asked once.
     *
     * This is the value a screen should read: asking spawns su and can block on a manager dialog,
     * so nothing outside the injection path may ask on its own. Null means unknown and callers
     * must stay silent on it, because a wrong "no root" is worse than saying nothing.
     */
    val lastKnownRootAvailabilityFlow: Flow<Boolean?>
    fun lastKnownRootAvailability(): Boolean?
    fun setLastKnownRootAvailability(available: Boolean)

    /**
     * Whether anything can count on the root injection path: root answered yes the last time it was
     * asked, and the user has not switched the feature off. Null when root has never been asked.
     *
     * This, and not [lastKnownRootAvailabilityFlow], is what a screen predicting behaviour should
     * read. A rooted device with the setting turned off behaves exactly like a device without
     * root, and reading availability alone reported it as fine while hold silently did nothing.
     */
    val isRootInputUsableFlow: Flow<Boolean?>
    fun isRootInputUsable(): Boolean?

    /**
     * Whether the app should run without an accessibility service, hosted by a plain foreground service instead.
     *
     * Only meaningful together with [isRootInputUsable]: without the root path there is nothing left to press the
     * screen with, so a screen offering this must not offer it before root has answered yes at least once. Off by
     * default. What it buys is absence from AccessibilityManager.getEnabledAccessibilityServiceList; what it costs is
     * the gesture fallback, the global actions and writing text, each of which reports a degradation when asked for.
     */
    val isAccessibilityFreeModeEnabledFlow: Flow<Boolean>
    fun isAccessibilityFreeModeEnabled(): Boolean
    fun toggleAccessibilityFreeMode()

    /**
     * A number drawn once for this installation, giving this copy its own randomization shape.
     *
     * Two people running the same scenario file otherwise randomize identically -- different rolls, the same
     * distribution -- and resembling each other is the thing cross-account bot detection looks for. 0 means it has not
     * been drawn yet and must be read as "use the configured randomization unchanged".
     */
    val installSeedFlow: Flow<Long>
    fun installSeed(): Long

    /** Whether the user asked not to be warned again that a scenario will run degraded. */
    fun isDegradationWarningDismissed(): Boolean
    fun setDegradationWarningDismissed()

    /**
     * How long a scenario may run before the app shuts itself down, in milliseconds.
     * 0 means no timer, and is the default: the app never closes itself unless asked to.
     */
    val autoStopDurationMsFlow: Flow<Long>
    fun autoStopDurationMs(): Long
    fun setAutoStopDurationMs(durationMs: Long)

    /**
     * The stored duration, waiting for the store to answer.
     *
     * [autoStopDurationMs] reads a cache seeded with "no timer" and filled in asynchronously, so anything asking
     * early enough is told there is no timer when there is one.
     */
    suspend fun awaitAutoStopDurationMs(): Long
}
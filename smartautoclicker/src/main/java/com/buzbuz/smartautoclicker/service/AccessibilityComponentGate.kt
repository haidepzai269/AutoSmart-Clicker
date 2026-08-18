/*
 * Copyright (C) 2026 Kevin Buzeau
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
package com.buzbuz.smartautoclicker.service

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log

import com.buzbuz.smartautoclicker.core.base.data.AppComponentsProvider

import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Takes the accessibility service in and out of the system's resolver table.
 *
 * Not enabling the service is what keeps the app out of
 * AccessibilityManager.getEnabledAccessibilityServiceList, and that was the list worth leaving. It is not the only one:
 * getInstalledAccessibilityServiceList reports every *installed* service whether enabled or not, with its capabilities
 * attached -- so a service that merely sits there unenabled still says "this package can perform gestures" to anyone
 * who asks, and asking needs no permission. Measured on the device: the component was still in the resolver table for
 * android.accessibilityservice.AccessibilityService with accessibility fully switched off.
 *
 * A component the package manager has been told is disabled resolves to nothing, so it drops out of both lists.
 *
 * The dangerous direction is the other one. With the component disabled the app disappears from the system's
 * accessibility settings screen entirely, and a user who then wanted to grant that permission would find nothing to
 * grant -- so every path that can turn the mode off puts the component back, and anything unsure puts it back too.
 */
@Singleton
class AccessibilityComponentGate @Inject constructor(
    @ApplicationContext private val context: Context,
    private val appComponentsProvider: AppComponentsProvider,
) {

    /**
     * @param visible true to leave the accessibility service where the system can find it, false to take it out.
     * Callers that are not certain must pass true: being listed is a smaller problem than being ungrantable.
     */
    fun setAccessibilityServiceVisible(visible: Boolean) {
        val newState =
            if (visible) PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
            else PackageManager.COMPONENT_ENABLED_STATE_DISABLED

        /*
         * The package comes from the running context, not from the provider.
         *
         * The provider answers with the application id the build was configured with, which a debug build suffixes and
         * an obfuscated one randomizes -- so its component reads com.autosmart.clicker while the app is installed as
         * com.autosmart.clicker.debug. The settings deep link tolerates that, because it is only a hint for the
         * settings app to scroll to. The package manager does not: it answers "Unknown component" and throws. The class
         * name still has to come from the provider, since that is the half obfuscation rewrites.
         */
        val component = ComponentName(context.packageName, appComponentsProvider.klickrServiceComponentName.className)
        val packageManager = context.packageManager

        // Both calls are inside: reading the state throws on an unknown component just as writing it does, and a throw
        // here reached the user as a crash on the button that starts a scenario.
        try {
            // Nothing to do is worth detecting: the call is a binder round trip, on a path the user is waiting on.
            if (packageManager.getComponentEnabledSetting(component) == newState) return

            packageManager.setComponentEnabledSetting(component, newState, PackageManager.DONT_KILL_APP)
            Log.i(TAG, "Accessibility service component is now ${if (visible) "visible" else "hidden"}")
        } catch (ex: Exception) {
            // Never fatal: failing to hide costs a line in a list, and the caller has no better answer than carrying on.
            Log.w(TAG, "Can't change the accessibility service component state for $component", ex)
        }
    }
}

private const val TAG = "AccessibilityComponentGate"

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
package com.buzbuz.smartautoclicker.settings.diagnostics

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager

import com.buzbuz.smartautoclicker.core.common.actions.AndroidActionExecutor
import com.buzbuz.smartautoclicker.core.common.actions.degradation.DegradationReporter
import com.buzbuz.smartautoclicker.core.common.rootinput.RootInputBackend
import com.buzbuz.smartautoclicker.core.settings.SettingsRepository
import com.buzbuz.smartautoclicker.localservice.LocalServiceProvider

import dagger.hilt.android.qualifiers.ApplicationContext

import javax.inject.Inject
import javax.inject.Singleton


/**
 * Collects a [DeviceProbeReport] from what the app already knows.
 *
 * Every value here is read from state something else has already established. Nothing in this
 * class asks the device a question: in particular it must never call
 * [RootInputBackend.requestRootAccess], which spawns su and can sit on a manager dialog for as
 * long as the user takes to answer it, on a pipe read that answers to neither thread interruption
 * nor coroutine cancellation. That has frozen the app twice. Root availability is read from where
 * the answer was recorded the last time something had a real reason to ask.
 */
@Singleton
class EnvironmentProbe @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val androidActionExecutor: AndroidActionExecutor,
    private val rootInputBackend: RootInputBackend,
    private val degradationReporter: DegradationReporter,
) {

    fun probe(): DeviceProbeReport {
        val daemonStatus = rootInputBackend.status()

        return DeviceProbeReport(
            app = probeApp(),
            os = DeviceProbeReport.Os(
                sdkInt = Build.VERSION.SDK_INT,
                release = Build.VERSION.RELEASE ?: "?",
                manufacturer = Build.MANUFACTURER ?: "?",
                model = Build.MODEL ?: "?",
            ),
            display = probeDisplay(),
            root = DeviceProbeReport.Root(
                settingEnabled = settingsRepository.isRootInputEnabled(),
                lastKnownAvailable = settingsRepository.lastKnownRootAvailability(),
                usable = settingsRepository.isRootInputUsable(),
                backendState = androidActionExecutor.rootBackendState.value,
            ),
            daemon = DeviceProbeReport.Daemon(
                ready = daemonStatus.ready,
                deviceNode = daemonStatus.deviceNode,
                axisMaxX = daemonStatus.axisMaxX,
                axisMaxY = daemonStatus.axisMaxY,
                mappedDisplayWidth = daemonStatus.mappedDisplayWidth,
                mappedDisplayHeight = daemonStatus.mappedDisplayHeight,
                dispatched = daemonStatus.dispatched,
                failed = daemonStatus.failed,
                declinedMultiContact = daemonStatus.declinedMultiContact,
                holding = daemonStatus.holding,
            ),
            accessibilityServiceRunning = LocalServiceProvider.isServiceStarted(),
            degradations = degradationReporter.counts.value,
        )
    }

    private fun probeApp(): DeviceProbeReport.App {
        val packageInfo = try {
            context.packageManager.getPackageInfo(context.packageName, 0)
        } catch (nnfe: PackageManager.NameNotFoundException) {
            null
        }

        return DeviceProbeReport.App(
            packageName = context.packageName,
            versionName = packageInfo?.versionName ?: "?",
            versionCode = packageInfo?.let { info ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
                else @Suppress("DEPRECATION") info.versionCode.toLong()
            } ?: -1L,
            abis = Build.SUPPORTED_ABIS?.toList() ?: emptyList(),
        )
    }

    private fun probeDisplay(): DeviceProbeReport.Display {
        val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        val metrics = DisplayMetrics()

        @Suppress("DEPRECATION")
        val rotation = windowManager?.defaultDisplay?.let { display ->
            // The real metrics, not the app ones: the injection path maps its axis range onto this
            // size, so a report showing the window size instead would not be comparable with it.
            display.getRealMetrics(metrics)
            display.rotation
        } ?: 0

        return DeviceProbeReport.Display(
            widthPx = if (metrics.widthPixels > 0) metrics.widthPixels else context.resources.displayMetrics.widthPixels,
            heightPx = if (metrics.heightPixels > 0) metrics.heightPixels else context.resources.displayMetrics.heightPixels,
            densityDpi = context.resources.displayMetrics.densityDpi,
            smallestWidthDp = context.resources.configuration.smallestScreenWidthDp,
            rotation = rotation,
        )
    }
}

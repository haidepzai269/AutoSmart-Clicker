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

import com.buzbuz.smartautoclicker.core.common.actions.RootBackendState
import com.buzbuz.smartautoclicker.core.common.actions.degradation.DegradationKind


/**
 * Everything about this device that changes how the app behaves on it.
 *
 * It exists because guessing has been the expensive part of every bug so far: a user says "hold
 * does nothing" and answering that has meant several rounds of asking them to run things. One
 * pasted block of this answers it in one.
 *
 * Deliberately only what the app itself does differently. Whether the device looks like an
 * emulator to somebody else is not in here, because nothing in the app acts on it.
 */
data class DeviceProbeReport(
    val app: App,
    val os: Os,
    val display: Display,
    val root: Root,
    val daemon: Daemon,
    val accessibilityServiceRunning: Boolean,
    val degradations: Map<DegradationKind, Int>,
) {

    data class App(
        val packageName: String,
        val versionName: String,
        val versionCode: Long,
        val abis: List<String>,
    )

    data class Os(
        val sdkInt: Int,
        val release: String,
        val manufacturer: String,
        val model: String,
    )

    /**
     * @param smallestWidthDp the resource bucket the layouts come from. The emulators this app
     * targets report far more of it than a phone does - 540dp against a typical 400 - which puts
     * the overlay on tablet layouts and is the first thing to check when it looks wrong.
     */
    data class Display(
        val widthPx: Int,
        val heightPx: Int,
        val densityDpi: Int,
        val smallestWidthDp: Int,
        val rotation: Int,
    )

    /**
     * @param lastKnownAvailable null when the device has never been asked, which is not the same
     * as no root and must not be reported as it.
     * @param backendState what this service instance has managed so far, which reads NOT_STARTED on
     * a rooted device that has not run a scenario yet.
     */
    data class Root(
        val settingEnabled: Boolean,
        val lastKnownAvailable: Boolean?,
        val usable: Boolean?,
        val backendState: RootBackendState,
    )

    data class Daemon(
        val ready: Boolean,
        val deviceNode: String?,
        val axisMaxX: Int,
        val axisMaxY: Int,
        val mappedDisplayWidth: Int,
        val mappedDisplayHeight: Int,
        val dispatched: Long,
        val failed: Long,
        val declinedMultiContact: Long,
        val holding: Boolean,
    )


    /** Flat text, because the whole point is that it can be pasted into a bug report. */
    fun toReportText(): String = buildString {
        appendLine("== AutoSmart Clicker diagnostics ==")
        appendLine()

        appendLine("[app]")
        appendLine("package      = ${app.packageName}")
        appendLine("version      = ${app.versionName} (${app.versionCode})")
        appendLine("abis         = ${app.abis.joinToString()}")
        appendLine()

        appendLine("[os]")
        appendLine("sdk          = ${os.sdkInt} (Android ${os.release})")
        appendLine("device       = ${os.manufacturer} ${os.model}")
        appendLine()

        appendLine("[display]")
        appendLine("size         = ${display.widthPx}x${display.heightPx} px")
        appendLine("density      = ${display.densityDpi} dpi")
        appendLine("smallestW    = ${display.smallestWidthDp} dp")
        appendLine("rotation     = ${display.rotation}")
        appendLine()

        appendLine("[root]")
        appendLine("setting      = ${if (root.settingEnabled) "on" else "off"}")
        appendLine("available    = ${root.lastKnownAvailable?.toString() ?: "unknown (never asked)"}")
        // What the warnings are predicted from, which is availability AND the setting: a rooted
        // device with the switch off behaves exactly like one without root.
        appendLine("usable       = ${root.usable?.toString() ?: "unknown"}")
        appendLine("backend      = ${root.backendState}")
        appendLine()

        appendLine("[daemon]")
        appendLine("ready        = ${daemon.ready}")
        appendLine("node         = ${daemon.deviceNode ?: "-"}")
        appendLine("axis         = ${daemon.axisMaxX}x${daemon.axisMaxY}")
        appendLine("mapped from  = ${daemon.mappedDisplayWidth}x${daemon.mappedDisplayHeight}")
        appendLine("dispatched   = ${daemon.dispatched}")
        appendLine("failed       = ${daemon.failed}")
        appendLine("declinedMulti= ${daemon.declinedMultiContact}")
        appendLine("holding      = ${daemon.holding}")
        appendLine()

        appendLine("[service]")
        appendLine("accessibility= ${if (accessibilityServiceRunning) "running" else "stopped"}")
        appendLine()

        appendLine("[degraded since last scenario start]")
        if (degradations.isEmpty()) {
            appendLine("none")
        } else {
            // Listed from the enum rather than the map so the order is stable between two reports,
            // which is what makes them worth diffing.
            DegradationKind.entries.forEach { kind ->
                degradations[kind]?.let { count -> appendLine("${kind.name} = $count") }
            }
        }
    }
}

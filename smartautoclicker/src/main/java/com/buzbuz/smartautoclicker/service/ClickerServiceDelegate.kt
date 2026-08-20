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

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.Service
import android.content.Intent
import android.util.Log
import android.view.KeyEvent

import com.buzbuz.smartautoclicker.core.base.Dumpable
import com.buzbuz.smartautoclicker.core.base.data.AppComponentsProvider
import com.buzbuz.smartautoclicker.core.base.extensions.requestFilterKeyEvents
import com.buzbuz.smartautoclicker.core.base.extensions.startForegroundMediaProjectionServiceCompat
import com.buzbuz.smartautoclicker.core.base.notifications.NotificationIds
import com.buzbuz.smartautoclicker.core.bitmaps.BitmapRepository
import com.buzbuz.smartautoclicker.core.common.actions.AndroidActionExecutor
import com.buzbuz.smartautoclicker.core.common.actions.utils.InstallProfile
import com.buzbuz.smartautoclicker.core.common.overlays.manager.OverlayManager
import com.buzbuz.smartautoclicker.core.common.quality.domain.QualityMetricsMonitor
import com.buzbuz.smartautoclicker.core.common.quality.domain.QualityRepository
import com.buzbuz.smartautoclicker.core.display.config.DisplayConfigManager
import com.buzbuz.smartautoclicker.core.domain.model.scenario.Scenario
import com.buzbuz.smartautoclicker.core.dumb.domain.model.DumbScenario
import com.buzbuz.smartautoclicker.core.dumb.engine.DumbEngine
import com.buzbuz.smartautoclicker.core.processing.domain.SmartProcessingRepository
import com.buzbuz.smartautoclicker.core.settings.SettingsRepository
import com.buzbuz.smartautoclicker.core.settings.autostop.AutoStopTimer
import com.buzbuz.smartautoclicker.core.smart.debugging.domain.DebuggingRepository
import com.buzbuz.smartautoclicker.feature.qstile.domain.QSTileActionHandler
import com.buzbuz.smartautoclicker.feature.qstile.domain.QSTileRepository
import com.buzbuz.smartautoclicker.feature.revenue.IRevenueRepository
import com.buzbuz.smartautoclicker.feature.review.ReviewRepository
import com.buzbuz.smartautoclicker.localservice.LocalService
import com.buzbuz.smartautoclicker.localservice.LocalServiceProvider

import java.io.PrintWriter
import javax.inject.Inject

/**
 * Everything a service has to wire up to host the app, kept away from what kind of service is doing it.
 *
 * There are two of those, and the difference between them is the point rather than an accident.
 * [com.buzbuz.smartautoclicker.SmartAutoClickerService] is an accessibility service, which is the only way in on a
 * device the app cannot press the screen on by itself. [RootClickerService] is a plain foreground service for a device
 * where the root injection path works, and its whole reason to exist is what it is *not*: a service that is not enabled
 * as an accessibility one is absent from AccessibilityManager.getEnabledAccessibilityServiceList, a list any app reads
 * with no permission at all and in three lines. Renaming the package does not buy that; not being in the list does.
 *
 * The host tells this delegate which one it is by passing [AccessibilityService] or null.
 */
class ClickerServiceDelegate @Inject constructor(
    private val overlayManager: OverlayManager,
    private val displayConfigManager: DisplayConfigManager,
    private val smartProcessingRepository: SmartProcessingRepository,
    private val dumbEngine: DumbEngine,
    private val bitmapManager: BitmapRepository,
    private val qualityRepository: QualityRepository,
    private val qualityMetricsMonitor: QualityMetricsMonitor,
    private val settingsRepository: SettingsRepository,
    private val autoStopTimer: AutoStopTimer,
    private val revenueRepository: IRevenueRepository,
    private val tileRepository: QSTileRepository,
    private val reviewRepository: ReviewRepository,
    private val appComponentsProvider: AppComponentsProvider,
    private val actionExecutor: AndroidActionExecutor,
    private val debuggingRepository: DebuggingRepository,
) {

    private val localServiceProvider = LocalServiceProvider

    private val localService: LocalService?
        get() = localServiceProvider.localServiceInstance as? LocalService

    /** The service currently hosting the app, null between a disconnect and the next connect. */
    private var host: Service? = null

    /** Null when the host is not an accessibility service. Read only for what has no other way. */
    private var accessibilityHost: AccessibilityService? = null

    fun onHostConnected(service: Service, accessibilityService: AccessibilityService?) {
        host = service
        accessibilityHost = accessibilityService

        /*
         * Decided here, before the first overlay exists, because the window type is read when a window is created and
         * never again: an accessibility overlay needs a live accessibility service to hand out its token, so a host
         * without one has to use the ordinary application overlay or its very first addView throws.
         */
        OverlayManager.setUsesAccessibilityWindows(accessibilityService != null)

        // Before any action can be built: the randomization every installation shares is the same in every copy of the
        // app, so two people running the same scenario file would otherwise produce the same distribution of positions
        // and delays. Resembling each other is what cross-account bot detection looks for.
        InstallProfile.applySeed(settingsRepository.installSeed())

        if (reportsAccessibilityQuality) qualityMetricsMonitor.onServiceConnected()
        actionExecutor.init(service, accessibilityService)

        tileRepository.setTileActionHandler(
            object : QSTileActionHandler {
                override fun isRunning(): Boolean = localServiceProvider.isServiceStarted()
                override fun startDumbScenario(dumbScenario: DumbScenario) {
                    localServiceProvider.localServiceInstance?.startDumbScenario(dumbScenario)
                }
                override fun startSmartScenario(resultCode: Int, data: Intent, scenario: Scenario) {
                    localServiceProvider.localServiceInstance?.startSmartScenario(resultCode, data, scenario)
                }
                override fun stop() {
                    localServiceProvider.localServiceInstance?.stop()
                }
            }
        )

        localServiceProvider.setLocalService(
            LocalService(
                context = service,
                overlayManager = overlayManager,
                appComponentsProvider = appComponentsProvider,
                smartProcessingRepository = smartProcessingRepository,
                dumbEngine = dumbEngine,
                revenueRepository = revenueRepository,
                settingsRepository = settingsRepository,
                autoStopTimer = autoStopTimer,
                debuggingRepository = debuggingRepository,
                onStart = ::onLocalServiceStarted,
                onStop = ::onLocalServiceStopped,
            )
        )

        Log.i(TAG, "Host connected, accessibility=${accessibilityService != null}")
    }

    fun onHostDisconnected() {
        localServiceProvider.localServiceInstance?.apply {
            stop()
            release()
        }
        localServiceProvider.setLocalService(null)

        if (reportsAccessibilityQuality) qualityMetricsMonitor.onServiceUnbind()
        actionExecutor.clear()

        host = null
        accessibilityHost = null
    }

    /**
     * Whether the quality monitor should hear about this host coming and going.
     *
     * It counts one thing: the user losing the accessibility permission without meaning to, and past a few of those it
     * raises the troubleshooting dialog. Neither host qualifies once the app is meant to run without that permission --
     * a plain host never had it, and a user who switched the mode on took it away on purpose. Measured on the device
     * before this check existed: switching the mode on reported accessibilityLossCount=2 and quality=Crashed, which
     * would have put a "something went wrong" dialog in front of a run that was working perfectly.
     */
    private val reportsAccessibilityQuality: Boolean
        get() = accessibilityHost != null && !settingsRepository.isAccessibilityFreeModeEnabled()

    private fun onLocalServiceStarted(scenarioId: Long, isSmart: Boolean, serviceNotification: Notification?) {
        val service = host ?: return

        reviewRepository.onUserSessionStarted()
        qualityMetricsMonitor.onServiceForegroundStart()

        serviceNotification?.let {
            service.startForegroundMediaProjectionServiceCompat(NotificationIds.FOREGROUND_SERVICE_NOTIFICATION_ID, it)
        }

        // Only an accessibility service is offered the key stream. A plain host reaches its overlays through the view
        // system instead, so a menu that wants the back key has to take focus for itself.
        accessibilityHost?.requestFilterKeyEvents(true)

        displayConfigManager.startMonitoring(service)
        tileRepository.setTileScenario(scenarioId = scenarioId, isSmart = isSmart)
    }

    private fun onLocalServiceStopped() {
        val service = host ?: return

        qualityMetricsMonitor.onServiceForegroundEnd()
        reviewRepository.onUserSessionStopped()
        actionExecutor.resetState()

        if (reviewRepository.isUserCandidateForReview()) {
            Log.i(TAG, "User is candidate for review")

            reviewRepository.getReviewActivityIntent(service)?.let { intent ->
                intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                service.startActivity(intent)
            }
        }

        accessibilityHost?.requestFilterKeyEvents(false)
        service.stopForeground(Service.STOP_FOREGROUND_REMOVE)

        displayConfigManager.stopMonitoring()
        bitmapManager.clearCache()
    }

    fun onKeyEvent(event: KeyEvent?): Boolean {
        event ?: return false
        return localService?.onKeyEvent(event) ?: false
    }

    fun dump(writer: PrintWriter) {
        writer.append("* ClickerServiceDelegate:").println()
        writer.append(Dumpable.DUMP_DISPLAY_TAB)
            .append("- isStarted=").append("${localService?.isStarted ?: false}; ")
            .append("isAccessibilityHost=").append("${accessibilityHost != null}; ")
            .println()

        displayConfigManager.dump(writer)
        bitmapManager.dump(writer)
        overlayManager.dump(writer)
        smartProcessingRepository.dump(writer)
        dumbEngine.dump(writer)
        actionExecutor.dump(writer)
        qualityRepository.dump(writer)

        revenueRepository.dump(writer)
        reviewRepository.dump(writer)
    }
}

private const val TAG = "ClickerServiceDelegate"

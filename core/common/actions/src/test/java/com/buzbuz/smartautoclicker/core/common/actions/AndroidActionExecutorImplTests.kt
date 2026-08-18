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
package com.buzbuz.smartautoclicker.core.common.actions

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.Service
import android.os.Build

import androidx.test.ext.junit.runners.AndroidJUnit4

import com.buzbuz.smartautoclicker.core.common.actions.degradation.DegradationKind
import com.buzbuz.smartautoclicker.core.common.actions.degradation.DegradationReporter
import com.buzbuz.smartautoclicker.core.common.actions.gesture.GestureExecutor
import com.buzbuz.smartautoclicker.core.common.actions.notification.NotificationRequestExecutor
import com.buzbuz.smartautoclicker.core.common.actions.text.TextExecutor
import com.buzbuz.smartautoclicker.core.common.rootinput.RootInputBackend
import com.buzbuz.smartautoclicker.core.settings.SettingsRepository

import io.mockk.mockk
import io.mockk.verify

import kotlinx.coroutines.test.runTest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Tests for the part of [AndroidActionExecutorImpl] that has to survive having no accessibility service.
 *
 * Running without one is a supported way to run: it is what keeps the app out of
 * AccessibilityManager.getEnabledAccessibilityServiceList, which is the only thing an application has to read to know
 * an auto clicker is installed and enabled. What matters here is that the capabilities lost with it say so, because a
 * silent no-op looks exactly like a detection problem to whoever is trying to work out why nothing was pressed.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.Q])
class AndroidActionExecutorImplTests {

    private lateinit var mockService: Service
    private lateinit var mockAccessibilityService: AccessibilityService
    private lateinit var mockTextExecutor: TextExecutor
    private lateinit var reporter: DegradationReporter

    private lateinit var executor: AndroidActionExecutorImpl

    @Before
    fun setUp() {
        mockService = mockk(relaxed = true)
        mockAccessibilityService = mockk(relaxed = true)
        mockTextExecutor = mockk(relaxed = true)
        reporter = DegradationReporter()

        executor = AndroidActionExecutorImpl(
            gestureExecutor = mockk<GestureExecutor>(relaxed = true),
            notificationRequestExecutor = mockk<NotificationRequestExecutor>(relaxed = true),
            textExecutor = mockTextExecutor,
            rootInputBackend = mockk<RootInputBackend>(relaxed = true),
            settingsRepository = mockk<SettingsRepository>(relaxed = true),
            degradationReporter = reporter,
        )
    }

    @Test
    fun performGlobalAction_withoutAccessibility_reportsDegradation() {
        executor.init(service = mockService, accessibilityService = null)

        executor.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)

        assertEquals(1, reporter.counts.value[DegradationKind.ACCESSIBILITY_ACTION_UNAVAILABLE])
    }

    @Test
    fun performGlobalAction_withAccessibility_goesThroughAndReportsNothing() {
        executor.init(service = mockAccessibilityService, accessibilityService = mockAccessibilityService)

        executor.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)

        verify { mockAccessibilityService.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) }
        assertNull(reporter.counts.value[DegradationKind.ACCESSIBILITY_ACTION_UNAVAILABLE])
    }

    /** Writing text needs the node tree, and only an accessibility service is given one. */
    @Test
    fun writeText_withoutAccessibility_reportsAndDoesNotReachTheTextExecutor() {
        executor.init(service = mockService, accessibilityService = null)

        executor.writeTextOnFocusedItem("hello", validate = true)

        assertEquals(1, reporter.counts.value[DegradationKind.ACCESSIBILITY_ACTION_UNAVAILABLE])
        verify(exactly = 0) { mockTextExecutor.writeText(any(), any(), any()) }
    }

    /**
     * The gesture nobody performed has to say so.
     *
     * With no accessibility service there is no second path, so a gesture the evdev path did not take is simply lost.
     * Silence here is the expensive kind: it looks exactly like a condition that was never detected.
     */
    @Test
    fun dispatchGesture_withoutAccessibilityAndWithoutRoot_reportsDropped() = runTest {
        executor.init(service = mockService, accessibilityService = null)

        executor.dispatchGesture(mockk<GestureDescription>(relaxed = true))

        assertEquals(1, reporter.counts.value[DegradationKind.GESTURE_DROPPED])
    }

    /** With an accessibility service the gesture still has somewhere to go, so nothing is dropped. */
    @Test
    fun dispatchGesture_withAccessibility_doesNotReportDropped() = runTest {
        executor.init(service = mockAccessibilityService, accessibilityService = mockAccessibilityService)

        executor.dispatchGesture(mockk<GestureDescription>(relaxed = true))

        assertNull(reporter.counts.value[DegradationKind.GESTURE_DROPPED])
    }

    /**
     * Clearing must forget the accessibility service too.
     *
     * Both references are weak and cleared together on purpose: an executor left holding a dead accessibility service
     * would keep answering "I can do global actions" for a host that no longer exists, and the caller would get
     * silence instead of the degradation that tells it to pick something else.
     */
    @Test
    fun clear_forgetsBothServices() {
        executor.init(service = mockAccessibilityService, accessibilityService = mockAccessibilityService)
        executor.clear()

        executor.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)

        verify(exactly = 0) { mockAccessibilityService.performGlobalAction(any()) }
    }
}

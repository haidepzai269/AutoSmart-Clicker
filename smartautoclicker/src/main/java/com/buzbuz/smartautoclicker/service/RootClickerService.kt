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

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.util.Log

import dagger.hilt.android.AndroidEntryPoint
import java.io.FileDescriptor
import java.io.PrintWriter
import javax.inject.Inject

/**
 * Hosts the app on a device where the root injection path can press the screen by itself.
 *
 * The interesting thing about this service is what it is not. An accessibility service is listed by
 * AccessibilityManager.getEnabledAccessibilityServiceList, which any application reads with no permission at all, in
 * three lines, and which reports the capability to perform gestures alongside the package name -- so the pressing looks
 * like a person no matter how carefully the events are shaped, while the app announces itself one layer above. Only
 * services the user has actually enabled appear there, so the way out is not to rename anything: it is to run without
 * ever enabling one.
 *
 * The price is everything the accessibility API alone can do, and it is paid rather than hidden -- gestures have no
 * fallback if the daemon dies, the global actions (Back, Home, Recents) do nothing, and text cannot be written on the
 * focused item. Each reports through
 * [com.buzbuz.smartautoclicker.core.common.actions.degradation.DegradationKind.ACCESSIBILITY_ACTION_UNAVAILABLE].
 *
 * Started explicitly by the app, unlike its accessibility sibling which the system binds on its own.
 */
@AndroidEntryPoint
class RootClickerService : Service() {

    companion object {

        /**
         * Start the service, from a context that is currently in the foreground.
         *
         * Deliberately a plain start rather than a foreground one: the foreground notification belongs to a running
         * scenario and does not exist yet, and a service started as foreground that fails to post one within a few
         * seconds is killed by the system. The caller is an activity the user is looking at, which is what makes a
         * plain start legal here.
         */
        fun start(context: Context) {
            context.startService(Intent(context, RootClickerService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, RootClickerService::class.java))
        }
    }

    @Inject lateinit var delegate: ClickerServiceDelegate

    override fun onCreate() {
        super.onCreate()
        delegate.onHostConnected(service = this, accessibilityService = null)
        Log.i(TAG, "Started without an accessibility service")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int =
        START_STICKY

    override fun onDestroy() {
        delegate.onHostDisconnected()
        super.onDestroy()
    }

    /** Nothing binds to this: the app reaches it through LocalServiceProvider, exactly as it does the other host. */
    override fun onBind(intent: Intent?): IBinder? = null

    /** adb shell "dumpsys activity service com.buzbuz.smartautoclicker" */
    override fun dump(fd: FileDescriptor?, writer: PrintWriter?, args: Array<out String>?) {
        if (writer == null) return

        writer.append("* RootClickerService:").println()
        delegate.dump(writer)
    }
}

private const val TAG = "RootClickerService"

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
package com.buzbuz.smartautoclicker.core.common.actions

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.Service
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.util.AndroidRuntimeException
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager

import com.buzbuz.smartautoclicker.core.common.actions.degradation.DegradationKind
import com.buzbuz.smartautoclicker.core.common.actions.degradation.DegradationReporter
import com.buzbuz.smartautoclicker.core.common.actions.gesture.GestureExecutor
import com.buzbuz.smartautoclicker.core.common.actions.model.ActionNotificationRequest
import com.buzbuz.smartautoclicker.core.common.actions.notification.NotificationRequestExecutor
import com.buzbuz.smartautoclicker.core.common.actions.text.TextExecutor
import com.buzbuz.smartautoclicker.core.common.rootinput.InjectionOutcome
import com.buzbuz.smartautoclicker.core.common.rootinput.RootInputBackend
import com.buzbuz.smartautoclicker.core.settings.SettingsRepository

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.PrintWriter
import java.lang.ref.WeakReference
import javax.inject.Inject
import javax.inject.Singleton


@Singleton
internal class AndroidActionExecutorImpl @Inject constructor(
    private val gestureExecutor: GestureExecutor,
    private val notificationRequestExecutor: NotificationRequestExecutor,
    private val textExecutor: TextExecutor,
    private val rootInputBackend: RootInputBackend,
    private val settingsRepository: SettingsRepository,
    private val degradationReporter: DegradationReporter,
) : AndroidActionExecutor {

    /**
     * Where the root backend is in its startup, which callers only ever read.
     *
     * Starting it asks the su manager for permission, and that shows a dialog: the
     * request then sits on a pipe read until the user answers, and a pipe read
     * ignores both thread interruption and coroutine cancellation. Doing that on the
     * dispatch path froze the whole scenario until the dialog was answered, and made
     * stopping impossible, because the processing loop could no longer be cancelled.
     */
    private val _rootBackendState: MutableStateFlow<RootBackendState> =
        MutableStateFlow(RootBackendState.NOT_STARTED)
    override val rootBackendState: StateFlow<RootBackendState> = _rootBackendState.asStateFlow()

    /** Startup runs here so it never shares a lifetime with the caller that triggered it. */
    private val backendScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Keep the services in weak references to avoid potential leak. */
    private var serviceRef: WeakReference<Service>? = null
    private var accessibilityServiceRef: WeakReference<AccessibilityService>? = null

    /** The service hosting this executor, whichever kind it is. Everything needs this one. */
    private val hostService: Service?
        get() {
            val ref = serviceRef ?: let {
                Log.w(TAG, "Can't get the host service, init has not been called")
                return null
            }
            return ref.get() ?: let {
                Log.w(TAG, "Can't get the host service, it has been destroyed")
                null
            }
        }

    /**
     * The host service when it is an accessibility one, null when the app runs without that permission.
     *
     * Null is a way to run, not a failure: the root path does the pressing, and staying out of the enabled
     * accessibility services list is the whole reason to run this way. Only the three things with no root
     * equivalent read this -- the gesture fallback, global actions, and writing text -- and each reports a
     * degradation rather than pretending it worked.
     */
    private val accessibilityService: AccessibilityService?
        get() = accessibilityServiceRef?.get()

    override fun init(service: Service, accessibilityService: AccessibilityService?) {
        serviceRef = WeakReference(service)
        accessibilityServiceRef = accessibilityService?.let(::WeakReference)
        notificationRequestExecutor.init(service)
    }

    override fun resetState() {
        gestureExecutor.clear()
        notificationRequestExecutor.clear()

        // Counts are read as "since this scenario started", which is the only framing that lets a
        // report answer "did the run the user is complaining about degrade".
        degradationReporter.reset()

        // Retried on every scenario rather than once per service: the first attempt
        // can fail for a reason the user then fixes, typically a su prompt they
        // missed, and they should not have to restart the service to get another one.
        if (_rootBackendState.value != RootBackendState.READY) _rootBackendState.value = RootBackendState.NOT_STARTED
    }

    override fun clear() {
        resetState()
        backendScope.coroutineContext.cancelChildren()
        rootInputBackend.stop()
        _rootBackendState.value = RootBackendState.NOT_STARTED
        serviceRef = null
        accessibilityServiceRef = null
    }

    override suspend fun dispatchGesture(gestureDescription: GestureDescription) {
        val host = hostService ?: return

        // Injecting below the input reader keeps control over the event timing, which
        // the accessibility pipeline interpolates on its own. Unavailable without root,
        // and it can die with the daemon, so the accessibility path stays the fallback.
        val outcome =
            if (isRootBackendReady(host)) rootInputBackend.dispatchGesture(gestureDescription)
            else InjectionOutcome.NOT_READY

        if (outcome == InjectionOutcome.DISPATCHED) return

        // Only the path being absent is a degraded injection. A refusal or a daemon that lost the
        // gesture are their own problems, and calling them "no root" sent whoever read the report
        // looking for root on a device that had it.
        if (outcome == InjectionOutcome.NOT_READY) {
            degradationReporter.report(DegradationKind.PRECISE_INJECTION_UNAVAILABLE, "state=${_rootBackendState.value}")
        }

        /*
         * Running without the accessibility permission removes the fallback along with the
         * fingerprint, and there is no third way to press the screen.
         *
         * The gesture is lost either way; what matters is that it is lost out loud. A press that
         * silently never happened is indistinguishable from a condition that was never detected,
         * and that is the wrong place to spend a day looking.
         */
        val service = accessibilityService ?: run {
            Log.w(TAG, "Gesture dropped: injection said $outcome and there is no accessibility service to fall back on")
            degradationReporter.report(DegradationKind.GESTURE_DROPPED, "outcome=$outcome")
            return
        }

        if (!gestureExecutor.dispatchGesture(service, gestureDescription)) {
            Log.w(TAG, "System did not execute the gesture properly, delaying processing to avoid spamming slow system")
            delay(500)
        }
    }

    override fun abortPendingInjection() {
        if (!rootInputBackend.isReady) return

        Log.w(TAG, "Aborting the root injection path, something is waiting on an answer that is not coming")
        rootInputBackend.stop()

        // Back to NOT_STARTED rather than left as it was: the next scenario should get
        // its own attempt at the daemon, exactly like the first one did.
        _rootBackendState.value = RootBackendState.NOT_STARTED
    }

    override val isHolding: Boolean
        get() = rootInputBackend.isHolding

    /**
     * Slots available for a held contact, waiting for the injection path to finish coming up.
     *
     * The wait is the point. [isRootBackendReady] only ever *triggers* the startup and answers straight away, because
     * that startup goes through su and can sit on a manager dialog for as long as the user takes to answer it. Every
     * other caller has an accessibility fallback and is right to take that answer at face value; a hold has none built,
     * and a lane that asked half a second too early was told "no slots" and quietly spent the whole run repeating its
     * gesture instead of holding it. Waiting on the resulting state is a different thing from waiting on su: it is a
     * flow, so it is cancellable, and stopping the scenario ends it at once.
     *
     * "None built" rather than "none possible": see [holdStart]. The accessibility API can hold a contact; this app
     * simply does not use it that way.
     */
    override suspend fun holdSlots(): IntRange {
        val host = hostService ?: return IntRange.EMPTY
        if (isRootBackendReady(host)) return rootInputBackend.holdSlots

        // Nothing to wait for: the path is switched off, or the device has already answered that it cannot do this.
        if (!settingsRepository.isRootInputEnabled() || _rootBackendState.value == RootBackendState.UNAVAILABLE) {
            return IntRange.EMPTY
        }

        val settled = withTimeoutOrNull(ROOT_BACKEND_STARTUP_WAIT_MS) {
            _rootBackendState.first { state ->
                state == RootBackendState.READY || state == RootBackendState.UNAVAILABLE
            }
        }

        if (settled != RootBackendState.READY || !rootInputBackend.isReady) {
            Log.w(TAG, "The root backend did not come up in time, no slot to hold with (state=${_rootBackendState.value})")
            return IntRange.EMPTY
        }

        return rootInputBackend.holdSlots
    }

    override suspend fun holdStart(slot: Int, x: Int, y: Int): Boolean {
        val host = hostService ?: return false

        /*
         * No accessibility fallback, and the reason is narrower than "a gesture always releases".
         *
         * Holding a contact is expressible there: on Android 8 and up StrokeDescription.willContinue
         * with continueStroke chains strokes so the contact never lifts. What cannot be expressed is
         * holding one *while anything else presses the screen*, which is the only reason a hold
         * exists here -- a background lane keeps a contact down and the detection loop goes on
         * tapping. See the note on [dispatchGesture]: dispatching cancels every gesture in progress,
         * from this service, another service, or the user. The lane's contact would be released by
         * the next tap, silently, and the hold would look like a tap that lasted until the following
         * one.
         *
         * So the accessibility path can hold, or it can tap, and never both at once. Refusing and
         * reporting lets the caller pick something else rather than quietly getting a gesture that
         * means something different.
         */
        val held = isRootBackendReady(host) && rootInputBackend.holdStart(slot, x, y)
        if (!held) degradationReporter.report(DegradationKind.HOLD_UNAVAILABLE, "slot=$slot")

        return held
    }

    override suspend fun holdMoveTo(slot: Int, x: Int, y: Int): Boolean =
        rootInputBackend.holdMoveTo(slot, x, y)

    override suspend fun holdKeepAlive(slot: Int): Boolean =
        rootInputBackend.holdKeepAlive(slot)

    override fun nextKeepAliveDelayMs(): Long = rootInputBackend.nextKeepAliveDelayMs()

    override suspend fun holdRelease(slot: Int): Boolean =
        rootInputBackend.holdStop(slot)

    /**
     * Whether the root backend can be used right now, kicking off its startup the
     * first time and never waiting for it.
     *
     * Returning false while it comes up is deliberate: those gestures take the
     * accessibility path, which is the same thing that happens on a device without
     * root. Waiting instead would put a dialog nobody has answered yet between the
     * scenario and every gesture it wants to make.
     */
    private suspend fun isRootBackendReady(service: Service): Boolean {
        // Turning the setting off must release the daemon, and turning it back on
        // must give the backend another chance to start.
        if (!settingsRepository.isRootInputEnabled()) {
            if (rootInputBackend.isReady) rootInputBackend.stop()
            _rootBackendState.value = RootBackendState.NOT_STARTED
            return false
        }

        val displayMetrics = service.realDisplayMetrics()

        /*
         * The daemon can go away without anyone here deciding it should: its own
         * watchdog retires a connection that missed an answer, an abort takes it down
         * to free whoever was waiting on it, and the process can simply die.
         *
         * Left at READY the state then describes nothing that exists -- not ready
         * enough to be used, not reset enough to be started again -- and both branches
         * below decline it. Every later gesture degrades to accessibility and nothing
         * ever brings the backend back, which is worse for the actions with no
         * accessibility path built here: a hold has none, so it simply stops
         * happening.
         */
        if (_rootBackendState.value == RootBackendState.READY && !rootInputBackend.isReady) {
            Log.w(TAG, "The root backend is gone, letting it start again")
            _rootBackendState.value = RootBackendState.NOT_STARTED
        }

        if (_rootBackendState.value == RootBackendState.READY && rootInputBackend.isReady) {
            // Read on every dispatch rather than once at startup: a rotation changes
            // the size gestures are expressed in, and there is no configuration
            // callback reaching this far. The display info is process local, so the
            // read is cheap enough to do per gesture.
            rootInputBackend.updateDisplaySize(displayMetrics.widthPixels, displayMetrics.heightPixels)
            return true
        }

        if (_rootBackendState.value == RootBackendState.NOT_STARTED) {
            _rootBackendState.value = RootBackendState.STARTING
            backendScope.launch {
                val started = rootInputBackend.start(displayMetrics.widthPixels, displayMetrics.heightPixels)
                _rootBackendState.value = if (started) RootBackendState.READY else RootBackendState.UNAVAILABLE

                // The definitive answer to "can this device hold a contact", and the only one that
                // covers the whole path rather than just su: a granted prompt still leaves the
                // daemon able to fail on its own. Recorded so screens can read it without asking
                // the device again, which would raise another su prompt.
                settingsRepository.setLastKnownRootAvailability(started)

                Log.i(TAG, "Root backend startup finished: ${_rootBackendState.value}")
            }
        }

        return false
    }

    private fun Service.realDisplayMetrics(): DisplayMetrics {
        val metrics = DisplayMetrics()

        val windowManager = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            ?: return resources.displayMetrics

        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        return metrics
    }

    override fun performGlobalAction(globalAction: Int) {
        // Back, Home and Recents come from the accessibility API and nowhere else, so this is one of
        // the actions running without that permission cannot do at all.
        val service = accessibilityService ?: run {
            degradationReporter.report(DegradationKind.ACCESSIBILITY_ACTION_UNAVAILABLE, "global=$globalAction")
            return
        }

        try {
            service.performGlobalAction(globalAction)
        } catch (ex: Exception) {
            Log.w(TAG, "Can't execute global action.", ex)
        }
    }

    override fun writeTextOnFocusedItem(text: String, validate: Boolean) {
        // Finding the focused input needs the node tree, which only an accessibility service is given.
        val service = accessibilityService ?: run {
            degradationReporter.report(DegradationKind.ACCESSIBILITY_ACTION_UNAVAILABLE, "text")
            return
        }

        textExecutor.writeText(service, text, validate)
    }

    override fun startActivity(intent: Intent) {
        val service = hostService ?: return

        try {
            service.startActivity(intent)
        } catch (anfe: ActivityNotFoundException) {
            Log.w(TAG, "Can't start activity, it is not found.", anfe)
        } catch (arex: AndroidRuntimeException) {
            Log.w(TAG, "Can't start activity, Intent is invalid: $intent", arex)
        } catch (iaex: IllegalArgumentException) {
            Log.w(TAG, "Can't start activity, Intent contains invalid arguments: $intent", iaex)
        } catch (secEx: SecurityException) {
            Log.w(TAG, "Can't start activity with intent $intent, permission is denied by the system", secEx)
        } catch (npe: NullPointerException) {
            Log.w(TAG, "Can't start activity with intent $intent, intent is invalid", npe)
        }
    }

    override fun sendBroadcast(intent: Intent) {
        val service = hostService ?: return

        try {
            service.sendBroadcast(intent)
        } catch (iaex: IllegalArgumentException) {
            Log.w(TAG, "Can't send broadcast, Intent is invalid: $intent", iaex)
        }
    }

    override fun postNotification(notificationRequest: ActionNotificationRequest) {
        hostService ?: return // No need for service here, but init state is bound to it
        notificationRequestExecutor.postNotification(notificationRequest)
    }

    override fun dump(writer: PrintWriter, prefix: CharSequence) {
        gestureExecutor.dump(writer, prefix)
        rootInputBackend.dump(writer, prefix)
    }
}

private const val US_PER_MS = 1_000L

/**
 * How long a caller with no fallback waits for the injection path to come up.
 *
 * Sized on the startup it waits for, which includes a superuser prompt a person has to read and answer; the backend's
 * own startup gives up before this does. Only reached on the first hold of a run.
 */
private const val ROOT_BACKEND_STARTUP_WAIT_MS = 25_000L

private const val TAG = "ServiceActionExecutor"
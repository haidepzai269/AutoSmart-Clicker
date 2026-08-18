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
import android.app.Service
import android.accessibilityservice.GestureDescription
import android.content.Intent
import com.buzbuz.smartautoclicker.core.base.Dumpable
import com.buzbuz.smartautoclicker.core.common.actions.model.ActionNotificationRequest
import kotlinx.coroutines.flow.StateFlow

/** Where the injection path that can hold a contact is in its startup. */
enum class RootBackendState {
    /** Never tried, or tried and reset for another go. */
    NOT_STARTED,
    /** Startup running: su may be sitting on a manager dialog nobody has answered yet. */
    STARTING,
    /** Up, and gestures take it. */
    READY,
    /** Tried and failed. Everything takes the accessibility path. */
    UNAVAILABLE,
}

interface AndroidActionExecutor: Dumpable {

    /**
     * Where the root injection path is right now, for anything that wants to report it.
     *
     * Read-only and free of side effects, unlike the internal check the dispatch path uses: merely
     * observing this must never start the daemon, because starting it raises a su prompt. A screen
     * asking "can this device hold a contact" wants
     * [com.buzbuz.smartautoclicker.core.settings.SettingsRepository.lastKnownRootAvailabilityFlow]
     * instead; this one only says what the current service instance has managed so far, and reads
     * NOT_STARTED on a perfectly rooted device that has not run a scenario yet.
     */
    val rootBackendState: StateFlow<RootBackendState>

    /**
     * Initialize the executor.
     *
     * No action can be executed until this method is called.
     *
     * @param service the service hosting the executor, used as a context and to read the real display size. Kept as a
     * weak reference to avoid any potential leak, so if actions are not executed after init call, you might need to
     * check if the service is correctly started.
     * @param accessibilityService the same service when it is an accessibility one, null when the app runs without
     * that permission. Null is a supported state, not a broken one: the root injection path covers gestures on its
     * own, and the point of running without an accessibility service is to be absent from
     * AccessibilityManager.getEnabledAccessibilityServiceList. What it costs is everything with no root equivalent --
     * the gesture fallback, the global actions, and writing text on the focused item -- which report a degradation
     * rather than failing silently.
     */
    fun init(service: Service, accessibilityService: AccessibilityService?)

    /** Reset internal state. Actions currently executing will be cancelled. */
    fun resetState()

    /**
     * Release any resources held by the executor.
     * Should be called when the service is destroyed.
     */
    fun clear()

    /**
     * Dispatch a gesture to the touch screen.
     *
     * Any gestures currently in progress, whether from the user, this service, or another service, will be cancelled.
     * Method will return only once the gesture is dispatched.
     *
     * The gesture will be dispatched as if it were performed directly on the screen by a user, so the events may be
     * affected by features such as magnification and explore by touch.
     *
     * <strong>Note:</strong> In order to dispatch gestures, your service must declare the capability by setting the
     * android.R.styleable.AccessibilityService_canPerformGestures property in its meta-data. For more information,
     * see SERVICE_META_DATA.
     *
     * @param gestureDescription The gesture to dispatch
     */
    suspend fun dispatchGesture(gestureDescription: GestureDescription)

    /**
     * Break off whatever injection is in flight, releasing anyone waiting on it.
     *
     * The precise injection path answers over a pipe, and a pipe read ends on neither
     * thread interruption nor coroutine cancellation: cancelling an injecting
     * coroutine does not stop it, and joining that coroutine -- which is what stopping
     * a scenario does -- waits for an answer that may never come. Tearing the path
     * down closes the pipe, and closing the pipe is the only thing the read obeys.
     *
     * A last resort rather than part of a normal stop: it costs the daemon, which has
     * to be started again, prompt included. Not suspending on purpose -- a rescue that
     * can itself block is not one.
     */
    fun abortPendingInjection()

    /** Whether any contact is currently held down by [holdStart]. */
    val isHolding: Boolean

    /**
     * Slots a held contact may take, starting the injection path if it is not up yet.
     * Empty when it cannot hold at all.
     *
     * Suspending, and starting rather than merely reporting, because the path that
     * can hold a contact comes up on first use. A caller that only ever holds never
     * triggers that by itself, so a plain query would answer "no slots" forever and
     * every hold would quietly become a repeat.
     */
    suspend fun holdSlots(): IntRange

    /**
     * Press at [x], [y] on [slot] and keep the contact down until [holdRelease].
     *
     * Unlike [dispatchGesture], which always describes a closed press and release,
     * this leaves the screen touched for as long as the caller wants. It only works
     * on the injection path that owns the contact rather than handing a finished
     * gesture to the system, and returns false when that path is unavailable. A
     * caller that cannot hold must not quietly fall back to a closed gesture: the
     * two mean different things to the application being driven.
     *
     * Each held contact needs a slot of its own, taken from [holdSlots].
     */
    suspend fun holdStart(slot: Int, x: Int, y: Int): Boolean

    /** Travel the contact on [slot] to [x], [y]. False when that slot holds nothing. */
    suspend fun holdMoveTo(slot: Int, x: Int, y: Int): Boolean

    /**
     * Nudge the contact on [slot] by one of the micro movements a hand produces while
     * pressing. A contact left perfectly motionless is both recognizable and, past a
     * timeout, lifted by the daemon as a stuck one.
     *
     * Call it again after [nextKeepAliveDelayMs]. The waiting belongs to the caller,
     * where cancelling the scenario can interrupt it.
     */
    suspend fun holdKeepAlive(slot: Int): Boolean

    /** How long to wait before the next [holdKeepAlive]. */
    fun nextKeepAliveDelayMs(): Long

    /** Lift the contact on [slot]. False when that slot held nothing. */
    suspend fun holdRelease(slot: Int): Boolean

    /**
     * Performs a global action.
     *
     * Such an action can be performed at any moment regardless of the current application or user location in that
     * application. For example going back, going home, opening recents, etc.
     *
     * @param globalAction Perform actions using ids like the id constants referenced below:
     * - @see AccessibilityService.GLOBAL_ACTION_BACK
     * - @see AccessibilityService.GLOBAL_ACTION_HOME
     * - @see AccessibilityService.GLOBAL_ACTION_RECENTS
     */
    fun performGlobalAction(globalAction: Int)

    /**
     * Action that sets the text of the currently focused item on the screen.
     *
     * Performing the action with an empty text will clear the text in the view. This action will also put the
     * cursor at the end of text.
     */
    fun writeTextOnFocusedItem(text: String, validate: Boolean)

    /**
     * Launch a new activity.
     *
     * As the intent is built by the user, nothing ensures it will be correctly dispatched and not cause exceptions from
     * the android framework. This method caught all those use cases and can be safely used with any intent.
     *
     * Please note that nothing ensure the intent is effectively sent if malformed.
     */
    fun startActivity(intent: Intent)

    /**
     * Send an Android broadcast
     *
     * As the intent is built by the user, nothing ensures it will be correctly dispatched and not cause exceptions from
     * the android framework. This method caught all those use cases and can be safely used with any intent.
     *
     * Please note that nothing ensure the intent is effectively sent if malformed.
     */
    fun sendBroadcast(intent: Intent)

    /**
     * Post an Android notification on the device.
     *
     * Notifications are queued and flushed periodically to avoid being flagged as spam by the system. Please note that
     * unlike all other methods from this executor, this one will return before the action is effectively executed (iow,
     * due to the queuing system).
     */
    fun postNotification(notificationRequest: ActionNotificationRequest)
}

/** The maximum supported duration for a gesture. This limitation comes from Android GestureStroke API.  */
const val GESTURE_DURATION_MAX_VALUE = 59_999L
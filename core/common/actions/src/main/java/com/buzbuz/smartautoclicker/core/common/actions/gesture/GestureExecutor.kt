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
package com.buzbuz.smartautoclicker.core.common.actions.gesture

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.GestureResultCallback
import android.accessibilityservice.GestureDescription
import android.util.Log

import com.buzbuz.smartautoclicker.core.base.Dumpable
import com.buzbuz.smartautoclicker.core.base.addDumpTabulationLvl

import java.io.PrintWriter
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume


@Singleton
internal class GestureExecutor @Inject constructor() : Dumpable {

    private var resultCallback: GestureResultCallback? = null
    private var currentContinuation: CancellableContinuation<Boolean>? = null

    private var completedGestures: Long = 0L
    private var cancelledGestures: Long = 0L
    private var errorGestures: Long = 0L


    fun clear() {
        completedGestures = 0L
        cancelledGestures = 0L
        errorGestures = 0L

        resultCallback = null
        currentContinuation = null
    }

    suspend fun dispatchGesture(service: AccessibilityService, gesture: GestureDescription): Boolean {
        // Resume a still pending continuation instead of dropping it: a dropped one is never resumed
        // again, so whoever joins that coroutine (the engine when it stops the detection) deadlocks.
        if (currentContinuation != null) {
            Log.w(TAG, "Previous gesture result is not available yet, resuming it as an error")
            errorGestures++
            resumeExecution(gestureError = true)
        }

        resultCallback = resultCallback ?: newGestureResultCallback()
        // Cancellable: stopping the detection cancels the processing job while a gesture is in
        // flight, and it must not have to wait for the accessibility result to come back.
        return suspendCancellableCoroutine { continuation ->
            currentContinuation = continuation
            continuation.invokeOnCancellation { currentContinuation = null }

            try {
                service.dispatchGesture(gesture, resultCallback, null)
            } catch (rEx: RuntimeException) {
                Log.w(TAG, "System is not responsive, the user might be spamming gesture too quickly", rEx)
                errorGestures++
                resumeExecution(gestureError = true)
            }
        }
    }

    private fun resumeExecution(gestureError: Boolean) {
        currentContinuation?.let { continuation ->
            currentContinuation = null

            // A cancelled continuation is already completed: resuming it is a no-op, not an error.
            if (!continuation.isActive) {
                Log.d(TAG, "Continuation is no longer active, gesture result is dropped")
                return
            }

            try {
                continuation.resume(!gestureError)
            } catch (isEx: IllegalStateException) {
                Log.w(TAG, "Continuation have already been resumed. Did the same event got two results ?", isEx)
            }
        } ?: Log.w(TAG, "Can't resume continuation. Did the same event got two results ?")
    }

    private fun newGestureResultCallback() = object : GestureResultCallback() {
        override fun onCompleted(gestureDescription: GestureDescription?) {
            completedGestures++
            resumeExecution(gestureError = false)
        }

        override fun onCancelled(gestureDescription: GestureDescription?) {
            cancelledGestures++
            resumeExecution(gestureError = false)
        }
    }

    override fun dump(writer: PrintWriter, prefix: CharSequence) {
        val contentPrefix = "${prefix.addDumpTabulationLvl()}- "

        writer.apply {
            append(prefix).println("* GestureExecutor:")
            append(contentPrefix).append("Completed=$completedGestures").println()
            append(contentPrefix).append("Cancelled=$cancelledGestures").println()
            append(contentPrefix).append("Error=$errorGestures").println()
        }
    }
}

private const val TAG = "GestureExecutor"
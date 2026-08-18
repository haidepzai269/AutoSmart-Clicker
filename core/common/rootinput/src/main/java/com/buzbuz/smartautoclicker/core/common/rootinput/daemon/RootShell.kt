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
package com.buzbuz.smartautoclicker.core.common.rootinput.daemon

import android.util.Log

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

import java.io.IOException

internal object RootShell {

    /**
     * Whether a root shell can actually be obtained. Checks the resulting uid
     * rather than the mere presence of an su binary: several emulators ship one
     * that is only a stub until root is enabled in their settings.
     */
    suspend fun isAvailable(): Boolean = coroutineScope {
        /*
         * The timeout has to destroy the process, not cancel the coroutine.
         *
         * Reading an su pipe answers to neither thread interrupt nor cancellation, and structured concurrency makes
         * withTimeoutOrNull wait for the child it just cancelled -- so the deadline could never fire, and the
         * destroy() that would end the read sat in the finally of the block that was stuck. Every unanswered su
         * prompt then parked one Dispatchers.IO thread for the life of the process, and a new one on every run,
         * against a pool of 64 that the detection loop and the whole shutdown path also draw from.
         *
         * Closing the pipe from a coroutine that is not itself waiting on it is the same rescue EvdevDaemon uses.
         */
        var process: Process? = null
        val watchdog = launch(Dispatchers.IO) {
            delay(ROOT_CHECK_TIMEOUT_MS)
            Log.w(TAG, "No answer from su after $ROOT_CHECK_TIMEOUT_MS ms, ending the request")
            process?.destroy()
        }

        try {
            runInterruptible(Dispatchers.IO) {
                try {
                    process = ProcessBuilder(SU_BINARY, "-c", "id")
                        .redirectErrorStream(true)
                        .start()

                    process.inputStream.bufferedReader().use { it.readText() }.contains(ROOT_UID_MARKER)
                } catch (ioEx: IOException) {
                    Log.d(TAG, "No root shell available", ioEx)
                    false
                } catch (secEx: SecurityException) {
                    Log.d(TAG, "Not allowed to request a root shell", secEx)
                    false
                } finally {
                    process?.destroy()
                }
            }
        } finally {
            watchdog.cancel()
        }
    }
}

internal const val SU_BINARY = "su"

private const val ROOT_UID_MARKER = "uid=0"
/**
 * Generous on purpose: the su manager answers this by showing a dialog, and a
 * timeout short enough to expire while the user is still reading it kills the
 * request and takes the dialog down with it.
 */
private const val ROOT_CHECK_TIMEOUT_MS = 30_000L
private const val TAG = "RootShell"

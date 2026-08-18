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

import android.content.Context
import android.os.Build
import android.util.Log

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/**
 * Owns the lifecycle of the native evdev daemon: resolves its binary, spawns it
 * through a root shell and keeps the pipes open for the whole session.
 *
 * The daemon is spawned once and reused. Spawning a process per touch is what
 * makes `su -c input tap` unusable, and the same cost would apply here.
 */
internal class EvdevDaemon(private val context: Context) {

    /** Runs the answer watchdogs, so no caller can cancel its own rescue. */
    private val watchdogScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /*
     * Volatile because [stop] is the way out of a read nothing else can end, so it is
     * called from a thread other than the one waiting -- and has to see, and be seen
     * by, the pipes that thread is holding.
     */
    @Volatile private var process: Process? = null
    @Volatile private var commands: BufferedWriter? = null
    @Volatile private var answers: BufferedReader? = null

    /** Touchscreen node the daemon writes to, as reported at startup. */
    var devicePath: String? = null
        private set
    /** Axis bounds of that node, needed to map display pixels to raw coordinates. */
    var absMaxX: Int = 0
        private set
    var absMaxY: Int = 0
        private set

    val isRunning: Boolean
        get() = process?.isStillAlive() == true

    suspend fun start(): Boolean {
        if (isRunning) return true

        val binary = resolveBinary() ?: run {
            Log.w(TAG, "Can't find the evdevd binary in this package")
            return false
        }

        val daemonProcess = try {
            runInterruptible(Dispatchers.IO) { ProcessBuilder(SU_BINARY).start() }
        } catch (ioEx: IOException) {
            Log.w(TAG, "Can't spawn a root shell", ioEx)
            return false
        }

        /*
         * Spawning su is the one step in this daemon's life that can wait on a human:
         * the su manager may be showing a prompt nobody has answered yet, and until it
         * is the handshake below never arrives. That handshake is a pipe read, which
         * ends on neither interruption nor cancellation, so without a deadline the
         * startup hangs for good -- and takes with it everything that later joins the
         * coroutine sitting on it, the stop button included.
         *
         * On the daemon's own scope, like the one in [execute]: a rescue a caller can
         * cancel is not a rescue.
         */
        val watchdog = watchdogScope.launch {
            delay(STARTUP_TIMEOUT_MS)
            Log.w(TAG, "evdevd did not hand over within $STARTUP_TIMEOUT_MS ms, stopping it")
            daemonProcess.destroy()
        }

        return try {
            runInterruptible(Dispatchers.IO) { handshakeWith(daemonProcess, binary) }
        } finally {
            // A timed out startup left a half spawned process behind, and the fields
            // it may have set describe a daemon that is no longer there.
            if (!watchdog.isActive) release() else watchdog.cancel()
        }
    }

    private fun handshakeWith(daemonProcess: Process, binary: File): Boolean =
        try {
            val daemonCommands = daemonProcess.outputStream.bufferedWriter()
            val daemonAnswers = daemonProcess.inputStream.bufferedReader()

            // exec replaces the shell by the daemon, so its stdin stays our pipe.
            daemonCommands.append("exec ").append(binary.absolutePath).append('\n')
            daemonCommands.flush()

            val handshake = daemonAnswers.readLine()
            if (handshake == null || !handshake.startsWith(HANDSHAKE_OK)) {
                Log.w(TAG, "evdevd refused to start: $handshake")
                daemonProcess.destroy()
                false
            } else {
                handshake.split(' ').let { parts ->
                    devicePath = parts.getOrNull(1)
                    absMaxX = parts.getOrNull(2)?.toIntOrNull() ?: 0
                    absMaxY = parts.getOrNull(3)?.toIntOrNull() ?: 0
                }

                process = daemonProcess
                commands = daemonCommands
                answers = daemonAnswers

                drainDiagnostics(daemonProcess)

                Log.i(TAG, "evdevd started on $devicePath (${absMaxX}x$absMaxY)")
                true
            }
        } catch (ioEx: IOException) {
            Log.w(TAG, "Can't start evdevd", ioEx)
            release()
            false
        }

    /**
     * Run [script] and suspend until the daemon reports completion. The daemon
     * holds the timeline, so this returns once the last event has been injected.
     */
    suspend fun execute(script: List<String>): Boolean {
        val daemonProcess = process ?: return false

        /*
         * The daemon answers only once it has walked the whole timeline, so the wait
         * has to cover that timeline plus a margin. A fixed deadline shorter than the
         * script kills a daemon doing exactly what it was asked: a five second press
         * is a real thing to ask for, and answering it takes five seconds.
         */
        val timeoutMs = script.scriptDurationMs() + ANSWER_GRACE_MS

        /*
         * The answer is read from a pipe, and a pipe read obeys neither thread
         * interruption nor coroutine cancellation. withTimeoutOrNull cannot help:
         * structured concurrency makes it wait for the child it just cancelled, and
         * that child is the read. Closing the pipe is the only thing that ends it,
         * which means destroying the process -- from somewhere that is not itself
         * waiting on the read.
         *
         * Hence a watchdog on the daemon's own scope: independent of whoever called,
         * so cancelling the caller cannot cancel the rescue.
         */
        val watchdog = watchdogScope.launch {
            delay(timeoutMs)
            Log.w(TAG, "evdevd did not answer within $timeoutMs ms, stopping it")
            daemonProcess.destroy()
        }

        return try {
            runInterruptible(Dispatchers.IO) { writeAndAwaitAnswer(script) }
        } finally {
            /*
             * A timed out exchange leaves the pipe out of step: the answer this call
             * gave up on is still coming, and the next caller would read it as its
             * own. The connection is only trustworthy while every request got its own
             * answer, so a missed one retires it.
             */
            if (!watchdog.isActive) release() else watchdog.cancel()
        }
    }

    /**
     * Forward what the daemon writes on its error stream into the log.
     *
     * Not only to read it: nothing else consumes that pipe, and a pipe nobody reads
     * fills and then blocks the writer. A daemon blocked on its own diagnostics
     * looks exactly like a daemon that has stopped answering.
     */
    private fun drainDiagnostics(daemonProcess: Process) {
        watchdogScope.launch {
            runInterruptible(Dispatchers.IO) {
                try {
                    daemonProcess.errorStream.bufferedReader().forEachLine { line ->
                        if (line.isEcho() && !isVerbose()) return@forEachLine
                        Log.d(TAG, line)
                    }
                } catch (ioEx: IOException) {
                    Log.d(TAG, "evdevd diagnostics stream closed", ioEx)
                }
            }
        }
    }

    /**
     * Whether the daemon echoes every command it handles into the log.
     *
     * Off by default, and that is a diagnostic decision rather than a tidiness one: a
     * drag samples at around 122Hz, so the echo alone writes over a hundred lines a
     * second and evicts the whole ring buffer within minutes. The one time the log was
     * needed to explain why a scenario stopped, the answer had already been pushed out
     * of it by this.
     *
     *     adb shell setprop log.tag.EvdevDaemon VERBOSE
     *
     * turns it back on for a session. Anything the daemon says that is not an echo --
     * warnings, watchdog lifts, failures -- is logged either way.
     */
    private fun isVerbose(): Boolean = Log.isLoggable(TAG, Log.VERBOSE)

    /** An echo of a command sent or an answer given, as opposed to something gone wrong. */
    private fun String.isEcho(): Boolean =
        startsWith(ECHO_SENT_PREFIX) || startsWith(ECHO_ANSWER_PREFIX)

    private fun writeAndAwaitAnswer(script: List<String>): Boolean {
        val daemonCommands = commands ?: return false
        val daemonAnswers = answers ?: return false

        return try {
            script.forEach { command -> daemonCommands.append(command).append('\n') }
            daemonCommands.flush()

            daemonAnswers.readLine() == HANDSHAKE_DONE
        } catch (ioEx: IOException) {
            Log.w(TAG, "evdevd is not responding, stopping it", ioEx)
            release()
            false
        }
    }

    /**
     * Shut the daemon down, and with it any exchange still in flight.
     *
     * Also the only way to end a read that is already waiting: closing the pipes and
     * destroying the process is what makes [writeAndAwaitAnswer] return, which is why
     * this is deliberately not suspending and takes no lock. Whoever calls it is by
     * definition not the thread that is stuck.
     *
     * The quit command goes first so a daemon still reading its input lifts its
     * contacts itself. A daemon too busy to read it gets the signal instead, which its
     * handler turns into the same release -- and failing both, its own silence
     * watchdog does it. Three chances, because a contact left down survives the app.
     */
    fun stop() {
        try {
            commands?.append(COMMAND_QUIT)?.append('\n')
            commands?.flush()
        } catch (ioEx: IOException) {
            Log.d(TAG, "Can't send the quit command to evdevd", ioEx)
        }
        release()
    }

    private fun release() {
        try {
            commands?.close()
            answers?.close()
        } catch (ioEx: IOException) {
            Log.d(TAG, "Can't close the evdevd pipes", ioEx)
        }

        process?.destroy()
        process = null
        commands = null
        answers = null
        devicePath = null
        absMaxX = 0
        absMaxY = 0
    }

    /**
     * The binary is packaged as a native library so it is installed with the exec
     * bit set. When the package keeps its libraries compressed there is no such
     * file, and it has to be pulled out of the apk first.
     */
    private fun resolveBinary(): File? {
        val installed = File(context.applicationInfo.nativeLibraryDir, BINARY_NAME)
        if (installed.exists()) return installed

        return extractBinaryFromPackage()
    }

    private fun extractBinaryFromPackage(): File? {
        val target = File(context.filesDir, EXTRACTED_BINARY_NAME)
        val archives = buildList {
            add(context.applicationInfo.sourceDir)
            context.applicationInfo.splitSourceDirs?.let(::addAll)
        }

        archives.forEach { archivePath ->
            try {
                ZipFile(archivePath).use { archive ->
                    val entry = Build.SUPPORTED_ABIS
                        .firstNotNullOfOrNull { abi -> archive.getEntry("lib/$abi/$BINARY_NAME") }
                        ?: return@use

                    if (target.exists() && target.length() == entry.size) return target

                    archive.getInputStream(entry).use { source ->
                        target.outputStream().use(source::copyTo)
                    }
                    target.setExecutable(true, false)
                    return target
                }
            } catch (ioEx: IOException) {
                Log.d(TAG, "Can't read $archivePath", ioEx)
            }
        }

        return null
    }

    /** [Process.isAlive] only exists from API 26. */
    private fun Process.isStillAlive(): Boolean =
        try {
            exitValue()
            false
        } catch (itsEx: IllegalThreadStateException) {
            true
        }
}

private const val BINARY_NAME = "libevdevd.so"
private const val EXTRACTED_BINARY_NAME = "evdevd"
private const val HANDSHAKE_OK = "OK "
private const val HANDSHAKE_DONE = "done"
/**
 * How long the daemon may take beyond the timeline it was handed.
 *
 * Short, because everything past the timeline is process scheduling and a couple of
 * writes; long enough that a busy device does not look wedged.
 */
private const val ANSWER_GRACE_MS = 3_000L

/**
 * How long the su manager may take to hand over a root shell.
 *
 * Generous, because the wait includes a permission dialog a person has to read and
 * answer, and a prompt cut off halfway is worse than a slow one. Bounded all the
 * same: an unanswered dialog must cost this feature, never the ability to stop.
 */
private const val STARTUP_TIMEOUT_MS = 20_000L

/**
 * Total sleep the daemon will do for this script, which is what it has to get
 * through before it can answer.
 *
 * Read back off the wire rather than tracked alongside it: the script is the only
 * thing the daemon actually sees, so it is also the only honest measure of how long
 * the daemon will be busy.
 */
private fun List<String>.scriptDurationMs(): Long =
    sumOf { command ->
        val delayUs = command.substringAfter(' ', "").substringBefore(' ').toLongOrNull() ?: 0L
        delayUs / 1_000L
    }

/** How the daemon prefixes a command it received, and the answer it gave. */
private const val ECHO_SENT_PREFIX = "evdevd: <"
private const val ECHO_ANSWER_PREFIX = "evdevd: >"

private const val COMMAND_QUIT = "q"
private const val TAG = "EvdevDaemon"

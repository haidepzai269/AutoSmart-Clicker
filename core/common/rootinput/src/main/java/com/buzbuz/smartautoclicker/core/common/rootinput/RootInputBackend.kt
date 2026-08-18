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
package com.buzbuz.smartautoclicker.core.common.rootinput

import android.accessibilityservice.GestureDescription
import android.content.Context
import android.util.Log

import com.buzbuz.smartautoclicker.core.base.Dumpable
import com.buzbuz.smartautoclicker.core.base.addDumpTabulationLvl
import com.buzbuz.smartautoclicker.core.common.rootinput.daemon.EvdevDaemon
import com.buzbuz.smartautoclicker.core.common.rootinput.daemon.RootShell
import com.buzbuz.smartautoclicker.core.common.rootinput.script.HumanTouchProfile
import com.buzbuz.smartautoclicker.core.common.rootinput.script.HumanTouchScripter
import com.buzbuz.smartautoclicker.core.common.rootinput.script.NO_PRESSURE
import com.buzbuz.smartautoclicker.core.common.rootinput.script.PathTouchPath
import com.buzbuz.smartautoclicker.core.common.rootinput.script.TouchOp
import com.buzbuz.smartautoclicker.core.common.rootinput.script.TouchPoint
import com.buzbuz.smartautoclicker.core.common.rootinput.script.DaemonChunk
import com.buzbuz.smartautoclicker.core.common.rootinput.script.toDaemonChunks
import com.buzbuz.smartautoclicker.core.common.rootinput.script.toDaemonScript

import dagger.hilt.android.qualifiers.ApplicationContext

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

import java.io.PrintWriter
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

/**
 * Injects gestures by writing to the touchscreen evdev node, below the input
 * reader and therefore below the accessibility pipeline.
 *
 * Requires root, so it is an optional accelerator: callers must fall back to
 * accessibility dispatch whenever [isReady] is false.
 */
@Singleton
class RootInputBackend @Inject constructor(
    @ApplicationContext private val context: Context,
) : Dumpable {

    private val daemon: EvdevDaemon = EvdevDaemon(context)
    private val profile: HumanTouchProfile = HumanTouchProfile.EMULATOR_MOUSE
    private val scripter: HumanTouchScripter =
        HumanTouchScripter(profile, Random(System.nanoTime()))

    /**
     * Where each held contact currently is, in display coordinates, keyed by the
     * slot it occupies.
     *
     * Measured on the device: a held contact and a dispatched batch coexist as
     * distinct pointers as long as their slots do not overlap, which is why held
     * contacts live above [FIRST_HOLD_SLOT] and batches keep the slots below it.
     */
    private val heldPositions: MutableMap<Int, TouchPoint> = ConcurrentHashMap()

    /**
     * Where each held contact is *meant* to be, keyed by slot. The keep alive wobbles around this, never around
     * where the last wobble happened.
     *
     * Jittering from the previous jittered point is a random walk with nothing pulling it back: measured on the
     * device, a contact asked to hold at y=299 was found at y=271 minutes later and still moving. On a control that
     * reads the distance from where the press landed, such as an on screen joystick, that silently changes what the
     * hold means and eventually takes it out of the control altogether -- the app is still holding, and the game
     * has stopped listening.
     */
    private val heldAnchors: MutableMap<Int, TouchPoint> = ConcurrentHashMap()

    /**
     * Serializes both halves of an injection: building the script and sending it.
     *
     * Sending, because the protocol is one request and one answer over a single
     * pipe, so two callers writing at once interleave their commands and then read
     * each other's `done`. Building, because [scripter] carries the hand drift from
     * one gesture to the next and draws from a generator of its own; two lanes
     * interleaving there would braid their drift sequences together and quietly
     * destroy the autocorrelation the profile exists to reproduce. That failure
     * breaks nothing and shows up only as being easier to spot.
     *
     * Background lanes made both reachable: before them a single loop owned the
     * backend. Not reentrant, so anything already holding it calls [submitLocked].
     */
    private val daemonLock: Mutex = Mutex()

    private var displayWidth: Int = 0
    private var displayHeight: Int = 0

    private var dispatchedGestures: Long = 0L
    private var failedGestures: Long = 0L
    private var declinedGestures: Long = 0L

    val isReady: Boolean
        get() = daemon.isRunning

    val isHolding: Boolean
        get() = heldPositions.isNotEmpty()

    /** Slots a held contact may take, above anything a dispatched batch can reach. */
    val holdSlots: IntRange = FIRST_HOLD_SLOT until DRIVER_SLOT_COUNT

    /**
     * Ask the su manager for permission now, and report whether it was granted.
     *
     * Exists so the settings screen can trigger the prompt the moment the user turns
     * the feature on. Asking during a scenario instead means the dialog appears while
     * gestures are being injected, and disappears again when the scenario ends and
     * takes the request down with it -- which reads as the prompt flashing up and
     * vanishing before it can be answered.
     */
    suspend fun requestRootAccess(): Boolean = RootShell.isAvailable()

    /**
     * Start the daemon. [displayWidth] and [displayHeight] are the size the
     * gestures are expressed in, and are mapped onto the raw axis range of the
     * node. They match on emulators, but must not be assumed to.
     */
    suspend fun start(displayWidth: Int, displayHeight: Int): Boolean {
        this.displayWidth = displayWidth
        this.displayHeight = displayHeight

        if (!RootShell.isAvailable()) {
            Log.i(TAG, "No root available, falling back to accessibility dispatch")
            return false
        }

        /*
         * A fresh daemon holds nothing, whatever the previous one was doing.
         *
         * The daemon can go down without this class being told: its own idle watchdog lifts everything and exits, a
         * missed answer has it destroyed, an IO error releases it. The hold records survived all three, and since
         * holdStart refuses a slot that is already recorded, holding became impossible for the rest of the process --
         * silently, because every call still answered as if a contact were there.
         */
        heldPositions.clear()
        heldAnchors.clear()

        return daemon.start()
    }

    /**
     * Update the size gestures are expressed in, after a rotation or a resize.
     *
     * Captured once at startup, it would otherwise keep mapping onto the axis range
     * with dimensions the display no longer has: short gestures hide that, a contact
     * held for minutes does not.
     */
    fun updateDisplaySize(width: Int, height: Int) {
        if (width == displayWidth && height == displayHeight) return

        Log.i(TAG, "Display is now ${width}x$height, remapping injected coordinates")
        displayWidth = width
        displayHeight = height
    }

    /**
     * True when the display and the raw axis range disagree on orientation.
     *
     * The panel does not rotate with the window, so a rotated display needs its axes
     * swapped before they can be mapped, which this backend does not do. Injecting
     * regardless would put every contact somewhere else entirely, so callers are told
     * to fall back rather than handed a wrong position.
     */
    private val isOrientationMismatched: Boolean
        get() {
            if (displayWidth <= 1 || displayHeight <= 1) return false
            if (daemon.absMaxX <= 0 || daemon.absMaxY <= 0) return false

            return (displayWidth >= displayHeight) != (daemon.absMaxX >= daemon.absMaxY)
        }

    fun stop() {
        heldPositions.clear()
        heldAnchors.clear()
        daemon.stop()
    }

    /**
     * Press at [x], [y] and keep the contact down until [holdStop].
     *
     * The daemon answers as soon as the press has been injected rather than when it
     * is released, and its slot state outlives a script, which is what lets a
     * contact span several calls.
     */
    suspend fun holdStart(slot: Int, x: Int, y: Int): Boolean = daemonLock.withLock {
        if (!daemon.isRunning || slot !in holdSlots || heldPositions.containsKey(slot)) return@withLock false
        if (isOrientationMismatched) {
            Log.w(TAG, "Hold refused: display ${displayWidth}x$displayHeight does not match the axis range")
            return@withLock false
        }

        // Measured on the device: a contact carrying no pressure is tracked with
        // isHovering=true and reaches no application. A plain tap gets away with it
        // because a lone contact also raises BTN_TOUCH; a held one does not.
        val press = scripter.holdPress(x, y, slot, pressure = profile.multiTouchPressure)
        if (!submitLocked(listOf(press))) return@withLock false

        heldPositions[slot] = TouchPoint(press.x, press.y)
        heldAnchors[slot] = TouchPoint(press.x, press.y)
        true
    }

    /** Travel the contact held on [slot] to [x], [y], interpolated rather than teleported. */
    suspend fun holdMoveTo(slot: Int, x: Int, y: Int): Boolean = daemonLock.withLock {
        val from = heldPositions[slot] ?: return@withLock false
        val to = TouchPoint(x, y)
        if (from == to) return@withLock true

        if (!submitLocked(scripter.holdTravel(from, to, slot))) return@withLock false

        heldPositions[slot] = to
        heldAnchors[slot] = to
        true
    }

    /**
     * One micro movement, so a contact meant to stay put is never byte identical for
     * its whole life. Also what keeps the daemon watchdog from deciding the writer is
     * gone and lifting the contact itself.
     *
     * The caller paces these with [nextKeepAliveDelayMs] rather than asking for a
     * span: waiting is the caller's job, where it stays cancellable, and never the
     * daemon's, where it does not.
     */
    suspend fun holdKeepAlive(slot: Int): Boolean = daemonLock.withLock {
        // Exactly on the anchor: see [heldAnchors] and HumanTouchScripter.holdKeepAlive.
        val anchor = heldAnchors[slot] ?: heldPositions[slot] ?: return@withLock false

        val keepAlive = scripter.holdKeepAlive(anchor, slot)
        if (!submitLocked(listOf(keepAlive))) return@withLock false

        heldPositions[slot] = TouchPoint(keepAlive.x, keepAlive.y)
        true
    }

    /** How long to wait before the next [holdKeepAlive]. */
    fun nextKeepAliveDelayMs(): Long = scripter.nextHoldKeepAliveDelayUs() / US_PER_MS

    suspend fun holdStop(slot: Int): Boolean = daemonLock.withLock {
        heldPositions.remove(slot) ?: return@withLock false
        heldAnchors.remove(slot)

        submitLocked(listOf(scripter.holdRelease(slot)))
    }

    private suspend fun submitLocked(operations: List<TouchOp>): Boolean {
        if (operations.isEmpty()) return true

        return daemon.execute(operations.map(::toDeviceCoordinates).toDaemonScript())
            .also { injected -> if (injected) dispatchedGestures++ else failedGestures++ }
    }

    /**
     * Inject [gesture] through the evdev node. Each stroke gets its own slot, so
     * concurrent strokes become simultaneous contacts rather than a batched gesture.
     *
     * The outcome says which of three different things happened, because the caller has to tell
     * them apart. A plain false used to mean "not up", "up and refused" and "tried and lost the
     * daemon" all at once, which was survivable only while there was always an accessibility
     * service to hand the gesture to instead. Without one, the difference is the difference between
     * a gesture that took a slower path and a gesture that nobody performed at all.
     */
    suspend fun dispatchGesture(gesture: GestureDescription): InjectionOutcome {
        if (!daemon.isRunning) return InjectionOutcome.NOT_READY

        // Strokes are numbered by stroke index and cannot be told otherwise, so a
        // batch wide enough to reach the hold range would press onto an occupied
        // slot, where touch_down returns early and the stroke vanishes with no
        // trace. Refusing is the honest answer.
        if (isHolding && gesture.strokeCount > FIRST_HOLD_SLOT) {
            Log.w(TAG, "Gesture refused: ${gesture.strokeCount} strokes would reach the held slots")
            declinedGestures++
            return InjectionOutcome.DECLINED
        }

        if (isOrientationMismatched) {
            Log.w(TAG, "Gesture refused: display ${displayWidth}x$displayHeight does not match the axis range")
            declinedGestures++
            return InjectionOutcome.DECLINED
        }

        return daemonLock.withLock {
            // Built inside the lock: the scripter carries drift between gestures.
            val chunks = buildChunks(gesture)
            if (chunks.isEmpty()) return@withLock InjectionOutcome.FAILED

            if (submitChunks(chunks, gesture.strokeCount)) {
                dispatchedGestures++
                InjectionOutcome.DISPATCHED
            } else {
                failedGestures++
                InjectionOutcome.FAILED
            }
        }
    }

    /**
     * Send a chunked gesture, waiting between the chunks rather than letting the
     * daemon sleep through the whole thing.
     *
     * The wait is where cancelling lands, which is the entire point -- and also why
     * the contacts have to be lifted here: a gesture abandoned midway has pressed
     * without releasing, and nothing further down would ever close it. The lift runs
     * uncancellable because it exists precisely for the case where the caller is
     * already gone.
     */
    private suspend fun submitChunks(chunks: List<DaemonChunk>, strokeCount: Int): Boolean {
        var pressed = false

        try {
            chunks.forEach { chunk ->
                if (chunk.waitBeforeUs > 0) delay(chunk.waitBeforeUs / US_PER_MS)
                if (!daemon.execute(chunk.commands)) return false
                pressed = true
            }
            pressed = false
            return true
        } finally {
            if (pressed) withContext(NonCancellable) { releaseStrokeSlots(strokeCount) }
        }
    }

    /** Lift every slot a gesture could have pressed, in the order a hand would. */
    private suspend fun releaseStrokeSlots(strokeCount: Int) {
        Log.w(TAG, "Gesture interrupted, lifting its $strokeCount contact(s)")

        val lifts = (strokeCount - 1 downTo 0).map { index -> TouchOp.Up(0L, slotOf(index)) }
        daemon.execute(lifts.toDaemonScript())
    }

    private fun buildChunks(gesture: GestureDescription): List<DaemonChunk> {
        val operations = ArrayList<TouchOp>()

        // The emulator drives multi contact gestures through its own code path:
        // slower sampling, contacts pressed one after the other, and an
        // ABS_MT_PRESSURE that a plain tap never carries.
        val multiTouch = gesture.strokeCount > 1

        /*
         * A lone contact gets away without a pressure because it also raises
         * BTN_TOUCH, which is enough for the reader to call it a touch, and the
         * recorded human stream carries none. That stops being true the moment
         * anything else is already down: BTN_TOUCH is only raised for the first
         * contact, so a tap landing next to a held one arrives with no pressure at
         * all and the reader files it as hovering -- tracked, drawn, and delivered
         * to nobody.
         */
        val needsPressure = multiTouch || heldPositions.isNotEmpty()
        val contactOffsetsUs = scripter.contactStartOffsetsUs(gesture.strokeCount)

        for (index in 0 until gesture.strokeCount) {
            val stroke = gesture.getStroke(index)
            val path = PathTouchPath(stroke.path)

            val startAtUs = stroke.startTime * US_PER_MS + contactOffsetsUs[index]
            val durationUs = stroke.duration * US_PER_MS
            // Every contact of a multi touch gesture, not just the first: measured on
            // the device, a contact that carries no pressure is tracked by the input
            // reader with isHovering=true, which no application receives as a touch.
            val pressure = if (needsPressure) profile.multiTouchPressure else NO_PRESSURE

            operations += if (path.lengthPx <= TAP_MAX_LENGTH_PX) {
                val point = path.pointAt(0f)
                scripter.tap(point.x, point.y, slotOf(index), startAtUs, durationUs, pressure)
            } else {
                scripter.swipe(path, durationUs, slotOf(index), startAtUs, pressure, multiTouch)
            }
        }

        return operations.map(::toDeviceCoordinates)
            .toDaemonChunks(MAX_BLOCKING_CHUNK_US, CHUNK_PRECISION_TAIL_US)
    }

    /**
     * Slot for the stroke at [index]. Kept below the hold range, which the caller
     * cannot express and the strokes must not wander into.
     */
    private fun slotOf(index: Int): Int = index.coerceAtMost(FIRST_HOLD_SLOT - 1)

    private fun toDeviceCoordinates(operation: TouchOp): TouchOp = when (operation) {
        is TouchOp.Down -> operation.copy(x = scaleX(operation.x), y = scaleY(operation.y))
        is TouchOp.Move -> operation.copy(x = scaleX(operation.x), y = scaleY(operation.y))
        is TouchOp.Up -> operation
    }

    private fun scaleX(x: Int): Int =
        if (displayWidth <= 1 || daemon.absMaxX <= 0) x
        else (x.toLong() * daemon.absMaxX / (displayWidth - 1)).toInt()

    private fun scaleY(y: Int): Int =
        if (displayHeight <= 1 || daemon.absMaxY <= 0) y
        else (y.toLong() * daemon.absMaxY / (displayHeight - 1)).toInt()

    /**
     * What the injection path looks like right now, for anything that has to report it.
     *
     * Reading it neither starts nor touches the daemon, so a diagnostics screen can call it
     * freely. The axis range against the mapped display size is the pair worth looking at: they
     * happen to match on the emulators tested so far, and a report where they do not is the first
     * thing to suspect when injected taps land in the wrong place.
     */
    fun status(): RootInputStatus = RootInputStatus(
        ready = isReady,
        deviceNode = daemon.devicePath,
        axisMaxX = daemon.absMaxX,
        axisMaxY = daemon.absMaxY,
        mappedDisplayWidth = displayWidth,
        mappedDisplayHeight = displayHeight,
        dispatched = dispatchedGestures,
        failed = failedGestures,
        declinedMultiContact = declinedGestures,
        holding = isHolding,
    )

    override fun dump(writer: PrintWriter, prefix: CharSequence) {
        val contentPrefix = "${prefix.addDumpTabulationLvl()}- "
        val status = status()

        writer.apply {
            append(prefix).println("* RootInputBackend:")
            append(contentPrefix).append("Ready=${status.ready}").println()
            append(contentPrefix).append("Device=${status.deviceNode}").println()
            append(contentPrefix).append("AxisRange=${status.axisMaxX}x${status.axisMaxY}").println()
            append(contentPrefix).append("Display=${status.mappedDisplayWidth}x${status.mappedDisplayHeight}").println()
            append(contentPrefix).append("Dispatched=${status.dispatched}").println()
            append(contentPrefix).append("Failed=${status.failed}").println()
            append(contentPrefix).append("DeclinedMultiContact=${status.declinedMultiContact}").println()
            append(contentPrefix).append("Holding=${status.holding}").println()
        }
    }
}

/** Snapshot of the root injection path, see [RootInputBackend.status]. */
data class RootInputStatus(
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

/**
 * First slot a held contact may take, above the range a dispatched gesture can
 * reach, whose strokes are numbered from zero by stroke index.
 */
private const val FIRST_HOLD_SLOT = 10

/** Slots the touchscreen driver exposes, mirroring MAX_SLOTS in evdevd.c. */
private const val DRIVER_SLOT_COUNT = 16

/** Below that length, a stroke is a tap rather than a drag. */
private const val TAP_MAX_LENGTH_PX = 3f
private const val US_PER_MS = 1_000L

/**
 * Longest timeline handed to the daemon in one request.
 *
 * This is the granularity at which a gesture can be stopped, because the answer to
 * a request is read from a pipe and that read ignores cancellation. Measured on the
 * device before this existed: a five second press was one request, so it was also
 * five seconds of a stop button doing nothing.
 *
 * Not smaller, because every split costs a round trip and hands a slice of the
 * timing back to a coroutine delay, which keeps time far less precisely than the
 * daemon does.
 */
private const val MAX_BLOCKING_CHUNK_US = 250_000L

/**
 * Part of a split gap left inside the daemon, where waiting is accurate.
 *
 * The coroutine delay covering the rest only has to be roughly right: it ends early
 * on purpose, and the daemon does the last stretch that actually decides when the
 * event lands.
 */
private const val CHUNK_PRECISION_TAIL_US = 20_000L
private const val TAG = "RootInputBackend"

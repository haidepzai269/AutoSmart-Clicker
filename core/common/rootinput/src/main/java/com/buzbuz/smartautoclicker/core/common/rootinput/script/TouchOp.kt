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
package com.buzbuz.smartautoclicker.core.common.rootinput.script

/** A point in touchscreen coordinates, kept free of any Android type so it can be unit tested. */
internal data class TouchPoint(val x: Int, val y: Int)

/** Geometry of a stroke, sampled by progress rather than by a fixed point list. */
internal fun interface TouchPath {
    /** Position along the path, [progress] going from 0f (start) to 1f (end). */
    fun pointAt(progress: Float): TouchPoint
}

/** Straight segments between [points], used by the tests and for degenerate paths. */
internal class PolylineTouchPath(private val points: List<TouchPoint>) : TouchPath {

    override fun pointAt(progress: Float): TouchPoint {
        if (points.isEmpty()) return TouchPoint(0, 0)
        if (points.size == 1) return points.first()

        val position = progress.coerceIn(0f, 1f) * (points.size - 1)
        val index = position.toInt().coerceAtMost(points.size - 2)
        val ratio = position - index

        val from = points[index]
        val to = points[index + 1]
        return TouchPoint(
            x = from.x + ((to.x - from.x) * ratio).toInt(),
            y = from.y + ((to.y - from.y) * ratio).toInt(),
        )
    }
}

/**
 * One touch operation scheduled at an absolute position on the script timeline.
 * Absolute times make merging several concurrent strokes trivial; they are turned
 * into the deltas the daemon expects only once, at serialization time.
 */
internal sealed interface TouchOp {
    val atUs: Long
    val slot: Int

    /**
     * [pressure] is [NO_PRESSURE] for a plain tap, where the reference stream
     * carries no ABS_MT_PRESSURE at all, and holds a value on the first contact of
     * a multi touch gesture, where it does.
     */
    data class Down(
        override val atUs: Long,
        override val slot: Int,
        val x: Int,
        val y: Int,
        val pressure: Int = NO_PRESSURE,
    ) : TouchOp

    data class Move(override val atUs: Long, override val slot: Int, val x: Int, val y: Int) : TouchOp
    data class Up(override val atUs: Long, override val slot: Int) : TouchOp
}

/** Tells the daemon not to emit an ABS_MT_PRESSURE event at all. */
internal const val NO_PRESSURE: Int = -1

/**
 * Serialize a timeline into the daemon line protocol, converting absolute times
 * into the delay preceding each operation.
 */
internal fun List<TouchOp>.toDaemonScript(): List<String> {
    if (isEmpty()) return emptyList()

    val script = ArrayList<String>(size + 2)
    script.add("b")

    var previousUs = 0L
    sortedBy(TouchOp::atUs).forEach { op ->
        val delayUs = (op.atUs - previousUs).coerceAtLeast(0)
        previousUs = op.atUs
        script.add(op.toCommand(delayUs))
    }

    script.add("s")
    return script
}

/**
 * One request to the daemon, and the wait that precedes it.
 *
 * [waitBeforeUs] is time the caller is expected to spend before sending
 * [commands], rather than time the daemon spends sleeping inside them.
 */
internal data class DaemonChunk(val waitBeforeUs: Long, val commands: List<String>)

/**
 * Serialize a timeline into several requests, so that no single one makes the
 * daemon sleep for longer than [maxChunkUs].
 *
 * The daemon answers a request only once it has walked the whole timeline it was
 * given, and that answer is read from a pipe -- a read that ends on neither thread
 * interruption nor coroutine cancellation. So the timeline handed over in one
 * request is also the window during which nothing can be stopped: a five second
 * press sent whole is five seconds where the stop button does nothing, and where
 * no other event can inject.
 *
 * Splitting moves the bulk of a long gap out of the daemon and into the caller,
 * where waiting is a plain cancellable suspension. What stays inside is [tailUs],
 * because the daemon keeps a timeline to sub-millisecond accuracy and a coroutine
 * delay does not: the part of the wait that decides *when* the event lands is
 * worth keeping where it is measured.
 */
internal fun List<TouchOp>.toDaemonChunks(maxChunkUs: Long, tailUs: Long): List<DaemonChunk> {
    if (isEmpty()) return emptyList()

    val chunks = ArrayList<DaemonChunk>()
    var commands = ArrayList<String>()
    var waitBeforeUs = 0L

    // Absolute time of the last operation written, and the point this chunk's own
    // timeline starts from. They differ only across a split.
    var emittedUs = 0L
    var chunkStartUs = 0L

    sortedBy(TouchOp::atUs).forEach { op ->
        if (commands.isNotEmpty() && op.atUs - chunkStartUs > maxChunkUs) {
            chunks.add(DaemonChunk(waitBeforeUs, commands.wrapped()))
            commands = ArrayList()

            waitBeforeUs = (op.atUs - emittedUs - tailUs).coerceAtLeast(0)
            chunkStartUs = emittedUs + waitBeforeUs
            emittedUs = chunkStartUs
        }

        val delayUs = (op.atUs - emittedUs).coerceAtLeast(0)
        emittedUs = op.atUs
        commands.add(op.toCommand(delayUs))
    }

    chunks.add(DaemonChunk(waitBeforeUs, commands.wrapped()))
    return chunks
}

private fun TouchOp.toCommand(delayUs: Long): String = when (this) {
    is TouchOp.Down -> "d $delayUs $slot $x $y $pressure"
    is TouchOp.Move -> "m $delayUs $slot $x $y"
    is TouchOp.Up -> "u $delayUs $slot"
}

private fun List<String>.wrapped(): List<String> = buildList(size + 2) {
    add("b")
    addAll(this@wrapped)
    add("s")
}

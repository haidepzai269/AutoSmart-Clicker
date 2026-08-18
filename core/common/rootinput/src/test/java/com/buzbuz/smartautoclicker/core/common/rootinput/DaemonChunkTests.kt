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

import com.buzbuz.smartautoclicker.core.common.rootinput.script.DaemonChunk
import com.buzbuz.smartautoclicker.core.common.rootinput.script.TouchOp
import com.buzbuz.smartautoclicker.core.common.rootinput.script.toDaemonChunks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Splitting a timeline into daemon requests.
 *
 * What these lock down is not the shape of the commands but how long the daemon is
 * left sleeping inside one of them: that duration is the granularity at which a
 * gesture can be stopped, because the answer to a request is read from a pipe and a
 * pipe read ignores cancellation. Measured on the device before the split existed, a
 * five second press was a single request -- five seconds during which stopping the
 * scenario did nothing at all.
 */
class DaemonChunkTests {

    /** Total the daemon is asked to sleep through inside a single request. */
    private fun DaemonChunk.blockingUs(): Long =
        commands.sumOf { command ->
            command.substringAfter(' ', "").substringBefore(' ').toLongOrNull() ?: 0L
        }

    /** Wall clock covered by a chunk, whoever does the waiting. */
    private fun DaemonChunk.totalUs(): Long = waitBeforeUs + blockingUs()

    @Test
    fun shortGesture_staysASingleRequest() {
        val chunks = listOf(
            TouchOp.Down(0L, 0, 100, 200),
            TouchOp.Up(80_000L, 0),
        ).toDaemonChunks(MAX_CHUNK_US, TAIL_US)

        assertEquals(1, chunks.size)
        assertEquals(0L, chunks.first().waitBeforeUs)
        assertEquals(listOf("b", "d 0 0 100 200 -1", "u 80000 0", "s"), chunks.first().commands)
    }

    @Test
    fun longPress_neverBlocksTheDaemonForItsWholeDuration() {
        // The exact press measured on LDPlayer, which used to be one request.
        val chunks = listOf(
            TouchOp.Down(0L, 0, 775, 478, 2),
            TouchOp.Up(5_261_523L, 0),
        ).toDaemonChunks(MAX_CHUNK_US, TAIL_US)

        chunks.forEach { chunk ->
            assertTrue(
                "A request makes the daemon sleep ${chunk.blockingUs()}us, past the ${MAX_CHUNK_US}us cap",
                chunk.blockingUs() <= MAX_CHUNK_US,
            )
        }
    }

    @Test
    fun longPress_keepsItsTotalDuration() {
        val pressUs = 5_261_523L
        val chunks = listOf(
            TouchOp.Down(0L, 0, 775, 478, 2),
            TouchOp.Up(pressUs, 0),
        ).toDaemonChunks(MAX_CHUNK_US, TAIL_US)

        assertEquals(pressUs, chunks.sumOf { chunk -> chunk.totalUs() })
    }

    @Test
    fun longPress_leavesTheTailToTheDaemon() {
        val chunks = listOf(
            TouchOp.Down(0L, 0, 775, 478, 2),
            TouchOp.Up(5_261_523L, 0),
        ).toDaemonChunks(MAX_CHUNK_US, TAIL_US)

        // The delay a coroutine covers ends early on purpose: the stretch that decides
        // when the release actually lands stays where time is kept accurately.
        assertEquals(TAIL_US, chunks.last().blockingUs())
    }

    @Test
    fun everyOperation_survivesTheSplit() {
        val operations = buildList {
            add(TouchOp.Down(0L, 0, 100, 100, 2))
            repeat(40) { index -> add(TouchOp.Move(50_000L * (index + 1), 0, 100 + index, 100 + index)) }
            add(TouchOp.Up(2_500_000L, 0))
        }

        val chunks = operations.toDaemonChunks(MAX_CHUNK_US, TAIL_US)
        val emitted = chunks.flatMap { chunk -> chunk.commands }.filter { it != "b" && it != "s" }

        assertEquals(operations.size, emitted.size)
        assertTrue("The gesture should have been split", chunks.size > 1)
    }

    @Test
    fun denseGesture_isNotSplitPerOperation() {
        // A drag samples at ~122Hz, so a second of it is ~120 operations that together
        // fit well inside the cap. Splitting those would be round trips for nothing.
        val operations = buildList {
            add(TouchOp.Down(0L, 0, 100, 100))
            repeat(20) { index -> add(TouchOp.Move(8_200L * (index + 1), 0, 100 + index, 100)) }
        }

        val chunks = operations.toDaemonChunks(MAX_CHUNK_US, TAIL_US)

        assertEquals(1, chunks.size)
    }

    @Test
    fun emptyTimeline_producesNothing() {
        assertEquals(emptyList<DaemonChunk>(), emptyList<TouchOp>().toDaemonChunks(MAX_CHUNK_US, TAIL_US))
    }
}

private const val MAX_CHUNK_US = 250_000L
private const val TAIL_US = 20_000L

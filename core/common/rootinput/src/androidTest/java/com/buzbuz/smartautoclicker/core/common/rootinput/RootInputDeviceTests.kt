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

import android.os.ParcelFileDescriptor

import androidx.test.platform.app.InstrumentationRegistry

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * Drives the real daemon on the device and reads back what the input reader made
 * of it, through `dumpsys input`.
 *
 * These answer the questions unit tests structurally cannot: whether a contact the
 * daemon opened is one an application would receive, whether a held contact and a
 * dispatched gesture can be down at the same time, and whether anything is left
 * touching the screen afterwards. Every one of those was first found by hand, and
 * every one of them was a bug that no unit test noticed.
 *
 * Skipped rather than failed without root, since that is a property of the device
 * and not of the code under test.
 */
class RootInputDeviceTests {

    private lateinit var backend: RootInputBackend

    private val displayWidth: Int
        get() = InstrumentationRegistry.getInstrumentation().targetContext.resources
            .displayMetrics.widthPixels

    private val displayHeight: Int
        get() = InstrumentationRegistry.getInstrumentation().targetContext.resources
            .displayMetrics.heightPixels

    @Before
    fun setUp() = runBlocking {
        backend = RootInputBackend(InstrumentationRegistry.getInstrumentation().targetContext)

        // Bounded: without root this sits on a superuser dialog nobody is there to
        // answer, and an unattended run must skip rather than hang the whole suite.
        val started = withTimeoutOrNull(START_TIMEOUT_MS) {
            backend.start(displayWidth, displayHeight)
        } ?: false

        assumeTrue("No root on this device, skipping the device level checks", started)
    }

    @After
    fun tearDown() {
        backend.stop()
    }

    @Test
    fun hold_isReceivedAsATouchRatherThanAHover() = runBlocking {
        val slot = backend.holdSlots.first
        assertTrue(backend.holdStart(slot, CENTRE_X, CENTRE_Y))

        try {
            val pointers = readPointers()
            assertEquals("expected exactly one contact, got $pointers", 1, pointers.size)

            // The distinction that matters: a hovering contact is tracked by the
            // reader, drawn by the overlay, and delivered to no application at all.
            assertFalse("the held contact is hovering: $pointers", pointers.single().hovering)
        } finally {
            backend.holdStop(slot)
        }
    }

    @Test
    fun hold_releasesTheContactWhenStopped() = runBlocking {
        val slot = backend.holdSlots.first
        backend.holdStart(slot, CENTRE_X, CENTRE_Y)
        backend.holdStop(slot)

        assertTrue("a contact is still down: ${readPointers()}", readPointers().isEmpty())
    }

    @Test
    fun hold_survivesSeveralKeepAlives() = runBlocking {
        val slot = backend.holdSlots.first
        assertTrue(backend.holdStart(slot, CENTRE_X, CENTRE_Y))

        try {
            val positions = mutableSetOf<Pair<Int, Int>>()
            repeat(4) {
                assertTrue(backend.holdKeepAlive(slot))
                readPointers().singleOrNull()?.let { pointer -> positions.add(pointer.x to pointer.y) }
            }

            assertEquals("the contact was dropped during upkeep", 1, readPointers().size)
            // A contact that never moves is not one a hand produced.
            assertTrue("the held contact never moved: $positions", positions.size > 1)
        } finally {
            backend.holdStop(slot)
        }
    }

    @Test
    fun stoppingTheBackendLeavesNothingTouchingTheScreen() = runBlocking {
        val slot = backend.holdSlots.first
        backend.holdStart(slot, CENTRE_X, CENTRE_Y)

        backend.stop()

        assertTrue("a contact outlived the backend: ${readPointers()}", readPointers().isEmpty())
    }

    private fun readPointers(): List<Pointer> {
        val descriptor = InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand("dumpsys input")

        val dump = ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { stream ->
            stream.bufferedReader().readText()
        }

        return parsePointers(dump)
    }

    private data class Pointer(val x: Int, val y: Int, val hovering: Boolean)

    /**
     * Reads the touchscreen's pointer list out of a `dumpsys input` report.
     *
     * Only the raw section of the touchscreen device is read: the virtual device
     * reports a permanent zero, and the cooked section repeats the same pointers
     * in display coordinates.
     */
    private fun parsePointers(dump: String): List<Pointer> {
        var inTouchscreen = false
        var inRawTouch = false
        val pointers = mutableListOf<Pointer>()

        dump.lineSequence().forEach { line ->
            when {
                DEVICE_HEADER.matches(line) -> {
                    inTouchscreen = line.endsWith(TOUCHSCREEN_DEVICE_NAME)
                    inRawTouch = false
                }
                !inTouchscreen -> Unit
                line.contains(RAW_TOUCH_MARKER) -> inRawTouch = true
                inRawTouch && POINTER_LINE.containsMatchIn(line) -> {
                    val x = FIELD_X.find(line)?.groupValues?.get(1)?.toIntOrNull()
                    val y = FIELD_Y.find(line)?.groupValues?.get(1)?.toIntOrNull()
                    if (x != null && y != null) {
                        pointers.add(Pointer(x, y, line.contains(HOVERING_MARKER)))
                    }
                }
                inRawTouch -> inRawTouch = false
            }
        }

        return pointers
    }
}

private const val CENTRE_X = 480
private const val CENTRE_Y = 270
private const val START_TIMEOUT_MS = 20_000L

private const val TOUCHSCREEN_DEVICE_NAME = "input"
private const val RAW_TOUCH_MARKER = "Last Raw Touch: pointerCount="
private const val HOVERING_MARKER = "isHovering=true"

private val DEVICE_HEADER = Regex("""^ {2}Device \d+: .*""")
private val POINTER_LINE = Regex("""^\s+\[\d+]: id=""")
private val FIELD_X = Regex("""\bx=(-?\d+)""")
private val FIELD_Y = Regex("""\by=(-?\d+)""")

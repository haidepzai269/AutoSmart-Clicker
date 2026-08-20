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
package com.buzbuz.smartautoclicker.core.common.actions.gesture

import android.graphics.Path
import android.graphics.Point
import android.graphics.RectF
import android.os.Build

import androidx.test.ext.junit.runners.AndroidJUnit4

import com.buzbuz.smartautoclicker.core.common.actions.utils.InstallProfile

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

import org.robolectric.annotation.Config

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

/**
 * Tests for the point sink of the gesture path helpers.
 *
 * The pixel a gesture presses is decided inside these helpers and then disappears into a [Path], where nothing can read
 * it back. Two properties matter and neither is visible from anywhere else: the sink must report exactly what the path
 * was built from, and adding it must not disturb the sequence of values drawn from the jitter generator -- which would
 * silently change every gesture the app injects.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.Q])
class GestureHelpersTests {

    private companion object {
        val FROM = Point(100, 100)
        val TO = Point(500, 500)
        const val SEED = 42
    }

    /** The jitter bound is a process-wide value another test in this module may have scaled. */
    @Before
    fun setUp() {
        InstallProfile.applySeed(0L)
    }

    @After
    fun tearDown() {
        InstallProfile.applySeed(0L)
    }

    // ---- Click: fixed position ----

    /** "Fixed click, randomize off": the configured pixel, verbatim. */
    @Test
    fun moveTo_noRandom_reportsTheConfiguredPoint() {
        val sink = mutableListOf<Point>()

        Path().moveTo(Point(100, 200), random = null, sink = sink)

        assertEquals(listOf(Point(100, 200)), sink)
    }

    /** "Fixed click, randomize on": each axis inside the installation's jitter bound. */
    @Test
    fun moveTo_withRandom_reportsAPointInsideTheJitterBounds() {
        val offset = InstallProfile.positionOffsetPx()
        val configured = Point(100, 200)

        repeat(50) { iteration ->
            val sink = mutableListOf<Point>()
            Path().moveTo(configured, random = Random(iteration), sink = sink)

            assertEquals(1, sink.size)
            assertTrue(
                "x=${sink[0].x} outside ${configured.x}±$offset",
                abs(sink[0].x - configured.x) <= offset,
            )
            assertTrue(
                "y=${sink[0].y} outside ${configured.y}±$offset",
                abs(sink[0].y - configured.y) <= offset,
            )
        }
    }

    /**
     * "Click in random zone": the sampled point is reported verbatim.
     *
     * A zone already disables the path jitter upstream, by handing these helpers a null generator -- so double
     * randomizing a point the user asked to be sampled would be the bug, and this is what pins it.
     */
    @Test
    fun moveTo_zoneSampledPoint_isReportedUntouched() {
        val sampled = Point(317, 942)
        val sink = mutableListOf<Point>()

        Path().moveTo(sampled, random = null, sink = sink)

        assertEquals(listOf(sampled), sink)
    }

    /**
     * A click near the left or top edge must not report a pixel outside the screen.
     *
     * The jitter reaches `value - offset`, and the path clamps that back to zero. Reporting the raw draw would name a
     * negative pixel that was never pressed and put its marker off-canvas.
     */
    @Test
    fun moveTo_nearTheScreenEdge_reportsTheClampedPixel() {
        val atTheCorner = Point(0, 0)
        var clampedAtLeastOnce = false

        repeat(50) { iteration ->
            val sink = mutableListOf<Point>()
            Path().moveTo(atTheCorner, random = Random(iteration), sink = sink)

            assertTrue("reported x=${sink[0].x}, which is off screen", sink[0].x >= 0)
            assertTrue("reported y=${sink[0].y}, which is off screen", sink[0].y >= 0)
            if (sink[0].x == 0 || sink[0].y == 0) clampedAtLeastOnce = true
        }

        // Otherwise the assertions above would hold even with no clamping at all, and prove nothing.
        assertTrue("no draw ever went below zero, so the clamp was never exercised", clampedAtLeastOnce)
    }

    /** The same clamp applies to a swipe's ends, which go through lineTo rather than moveTo. */
    @Test
    fun line_nearTheScreenEdge_reportsClampedPixels() {
        val sink = mutableListOf<Point>()

        Path().line(Point(-40, -80), Point(-10, 300), null, sink)

        assertEquals(listOf(Point(0, 0), Point(0, 300)), sink)
    }

    // ---- Swipe: per type ----

    /** "Swipe LINEAR": two points, both jittered. */
    @Test
    fun line_withRandom_reportsBothEndsJittered() {
        val offset = InstallProfile.positionOffsetPx()
        val sink = mutableListOf<Point>()

        Path().line(FROM, TO, Random(SEED), sink)

        assertEquals(2, sink.size)
        assertTrue(abs(sink.first().x - FROM.x) <= offset && abs(sink.first().y - FROM.y) <= offset)
        assertTrue(abs(sink.last().x - TO.x) <= offset && abs(sink.last().y - TO.y) <= offset)
    }

    @Test
    fun line_noRandom_reportsExactlyFromAndTo() {
        val sink = mutableListOf<Point>()

        Path().line(FROM, TO, null, sink)

        assertEquals(listOf(FROM, TO), sink)
    }

    /**
     * "Swipe CURVE": the end is the *unjittered* destination.
     *
     * Not an oversight to be fixed here: quadTo is handed the raw destination, so that is the pixel the stroke really
     * ends on, and reporting a jittered one would be reporting a press that did not happen.
     */
    @Test
    fun curve_withRandom_reportsUnjitteredEnd() {
        val sink = mutableListOf<Point>()

        Path().curve(FROM, TO, Random(SEED), sink)

        assertEquals(2, sink.size)
        assertEquals(TO, sink.last())
    }

    /** The start of a curve still goes through moveTo, so it is jittered like any other. */
    @Test
    fun curve_withRandom_reportsJitteredStart() {
        val offset = InstallProfile.positionOffsetPx()
        val sink = mutableListOf<Point>()

        Path().curve(FROM, TO, Random(SEED), sink)

        assertTrue(abs(sink.first().x - FROM.x) <= offset && abs(sink.first().y - FROM.y) <= offset)
    }

    /** "Swipe ZIGZAG": the last vertex sits about 50px perpendicular off the destination, by existing design. */
    @Test
    fun zigzag_noRandom_lastPointIsTheOffsetVertex() {
        val sink = mutableListOf<Point>()

        Path().zigzag(FROM, TO, null, sink)

        assertEquals("zigzag draws a move and six vertices", 7, sink.size)
        assertEquals(FROM, sink.first())
        assertNotEquals(TO, sink.last())

        val distanceToDestination = hypot(
            (sink.last().x - TO.x).toFloat(),
            (sink.last().y - TO.y).toFloat(),
        )
        assertTrue(
            "last zigzag vertex is ${distanceToDestination}px from the destination, expected ~50",
            distanceToDestination in 48f..52f,
        )
    }

    /** "Swipe BOUNCE": the overshoot is a vertex in between, so first and last are the real ends. */
    @Test
    fun bounce_noRandom_firstAndLastAreFromAndTo() {
        val sink = mutableListOf<Point>()

        Path().bounce(FROM, TO, null, sink)

        assertEquals("bounce draws a move, an overshoot and the destination", 3, sink.size)
        assertEquals(FROM, sink.first())
        assertEquals(TO, sink.last())
    }

    @Test
    fun nullEndpoints_reportNothing() {
        val sink = mutableListOf<Point>()

        Path().line(null, TO, null, sink)
        Path().curve(FROM, null, null, sink)
        Path().zigzag(null, null, null, sink)
        Path().bounce(FROM, null, null, sink)

        assertTrue(sink.isEmpty())
    }

    // ---- The sink must not change what gets injected ----

    /**
     * The acceptance criterion of the whole feature: same seed, same injected coordinates, sink or no sink.
     *
     * Bounds rather than the points themselves, because the path with no sink has no points to compare -- which is
     * exactly the situation this has to hold in.
     */
    @Test
    fun sink_doesNotChangeThePathsBuilt() {
        val builders: Map<String, (Path, Random?, GesturePointSink?) -> Unit> = mapOf(
            "line" to { path, random, sink -> path.line(FROM, TO, random, sink) },
            "curve" to { path, random, sink -> path.curve(FROM, TO, random, sink) },
            "zigzag" to { path, random, sink -> path.zigzag(FROM, TO, random, sink) },
            "bounce" to { path, random, sink -> path.bounce(FROM, TO, random, sink) },
        )

        builders.forEach { (name, build) ->
            val withoutSink = RectF()
            val withSink = RectF()

            Path().also { path -> build(path, Random(SEED), null) }.computeBounds(withoutSink, true)
            Path().also { path -> build(path, Random(SEED), mutableListOf()) }.computeBounds(withSink, true)

            assertEquals("$name path changed once a sink was attached", withoutSink, withSink)
        }
    }

    /**
     * The stroke duration is drawn from the same generator, right after the path.
     *
     * If the sink ever added or reordered a draw, the coordinates might still look plausible while every duration in
     * the app shifted -- so the value drawn next is the real detector.
     */
    @Test
    fun sink_doesNotConsumeExtraRandomDraws() {
        val withoutSink = Random(SEED).let { random ->
            Path().zigzag(FROM, TO, random, null)
            getActualStrokeDuration(500L, random)
        }
        val withSink = Random(SEED).let { random ->
            Path().zigzag(FROM, TO, random, mutableListOf())
            getActualStrokeDuration(500L, random)
        }

        assertEquals(withoutSink, withSink)
    }
}

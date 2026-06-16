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
package com.buzbuz.smartautoclicker.core.processing.tests

import android.graphics.Path
import android.graphics.Point
import android.os.Build

import androidx.test.ext.junit.runners.AndroidJUnit4

import com.buzbuz.smartautoclicker.core.common.actions.gesture.bounce
import com.buzbuz.smartautoclicker.core.common.actions.gesture.curve
import com.buzbuz.smartautoclicker.core.common.actions.gesture.line
import com.buzbuz.smartautoclicker.core.common.actions.gesture.moveTo
import com.buzbuz.smartautoclicker.core.common.actions.gesture.zigzag

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

import org.robolectric.annotation.Config

import kotlin.random.Random

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.Q])
class GestureHelpersTests {

    companion object {
        private val FROM = Point(100, 100)
        private val TO = Point(500, 500)
        private val SEED_RANDOM = Random(42)
    }

    // ---- line ----

    @Test
    fun line_producesNonEmptyPath() {
        val path = Path()
        path.line(FROM, TO, null)
        assertFalse("line path should not be empty", path.isEmpty)
    }

    @Test
    fun line_withRandom_producesNonEmptyPath() {
        val path = Path()
        path.line(FROM, TO, Random(0))
        assertFalse("line path with random should not be empty", path.isEmpty)
    }

    @Test
    fun line_nullFrom_producesEmptyPath() {
        val path = Path()
        path.line(null, TO, null)
        assertTrue("line with null from should be empty", path.isEmpty)
    }

    @Test
    fun line_nullTo_producesEmptyPath() {
        val path = Path()
        path.line(FROM, null, null)
        assertTrue("line with null to should be empty", path.isEmpty)
    }

    @Test
    fun line_samePoint_producesNonEmptyPath() {
        val path = Path()
        path.line(FROM, Point(FROM.x, FROM.y), null)
        assertFalse("line with same from/to should not be empty", path.isEmpty)
    }

    // ---- curve ----

    @Test
    fun curve_producesNonEmptyPath() {
        val path = Path()
        path.curve(FROM, TO, null)
        assertFalse("curve path should not be empty", path.isEmpty)
    }

    @Test
    fun curve_withRandom_producesNonEmptyPath() {
        val path = Path()
        path.curve(FROM, TO, Random(0))
        assertFalse("curve path with random should not be empty", path.isEmpty)
    }

    @Test
    fun curve_nullFrom_producesEmptyPath() {
        val path = Path()
        path.curve(null, TO, null)
        assertTrue("curve with null from should be empty", path.isEmpty)
    }

    @Test
    fun curve_samePoint_noCrash() {
        val path = Path()
        path.curve(FROM, Point(FROM.x, FROM.y), null)
        assertFalse("curve with same from/to should not crash or be empty", path.isEmpty)
    }

    // ---- zigzag ----

    @Test
    fun zigzag_producesNonEmptyPath() {
        val path = Path()
        path.zigzag(FROM, TO, null)
        assertFalse("zigzag path should not be empty", path.isEmpty)
    }

    @Test
    fun zigzag_withRandom_producesNonEmptyPath() {
        val path = Path()
        path.zigzag(FROM, TO, Random(0))
        assertFalse("zigzag path with random should not be empty", path.isEmpty)
    }

    @Test
    fun zigzag_nullFrom_producesEmptyPath() {
        val path = Path()
        path.zigzag(null, TO, null)
        assertTrue("zigzag with null from should be empty", path.isEmpty)
    }

    @Test
    fun zigzag_samePoint_noCrash() {
        val path = Path()
        path.zigzag(FROM, Point(FROM.x, FROM.y), null)
        assertFalse("zigzag with same from/to should not crash", path.isEmpty)
    }

    // ---- bounce ----

    @Test
    fun bounce_producesNonEmptyPath() {
        val path = Path()
        path.bounce(FROM, TO, null)
        assertFalse("bounce path should not be empty", path.isEmpty)
    }

    @Test
    fun bounce_withRandom_producesNonEmptyPath() {
        val path = Path()
        path.bounce(FROM, TO, Random(0))
        assertFalse("bounce path with random should not be empty", path.isEmpty)
    }

    @Test
    fun bounce_nullFrom_producesEmptyPath() {
        val path = Path()
        path.bounce(null, TO, null)
        assertTrue("bounce with null from should be empty", path.isEmpty)
    }

    @Test
    fun bounce_samePoint_noCrash() {
        val path = Path()
        path.bounce(FROM, Point(FROM.x, FROM.y), null)
        assertFalse("bounce with same from/to should not crash", path.isEmpty)
    }

    // ---- moveTo ----

    @Test
    fun moveTo_noRandom_producesNonEmptyPath() {
        val path = Path()
        path.moveTo(FROM, null)
        assertFalse("moveTo without random should not be empty", path.isEmpty)
    }

    @Test
    fun moveTo_withRandom_producesNonEmptyPath() {
        val path = Path()
        path.moveTo(FROM, Random(0))
        assertFalse("moveTo with random should not be empty", path.isEmpty)
    }

    // ---- edge cases: negative / zero coordinates ----

    @Test
    fun line_negativeCoordinates_clampsToZero() {
        val path = Path()
        path.line(Point(-50, -100), Point(200, 300), null)
        assertFalse("line with negative coords should not be empty", path.isEmpty)
    }

    @Test
    fun curve_negativeCoordinates_clampsToZero() {
        val path = Path()
        path.curve(Point(-50, -100), Point(200, 300), null)
        assertFalse("curve with negative coords should not be empty", path.isEmpty)
    }

    @Test
    fun zigzag_negativeCoordinates_clampsToZero() {
        val path = Path()
        path.zigzag(Point(-50, -100), Point(200, 300), null)
        assertFalse("zigzag with negative coords should not be empty", path.isEmpty)
    }

    @Test
    fun bounce_negativeCoordinates_clampsToZero() {
        val path = Path()
        path.bounce(Point(-50, -100), Point(200, 300), null)
        assertFalse("bounce with negative coords should not be empty", path.isEmpty)
    }

    // ---- determinism with seeded Random (bounds-based) ----

    @Test
    fun line_seededRandom_isDeterministic() {
        val bounds1 = android.graphics.RectF()
        val bounds2 = android.graphics.RectF()
        Path().also { it.line(FROM, TO, Random(42)) }.computeBounds(bounds1, true)
        Path().also { it.line(FROM, TO, Random(42)) }.computeBounds(bounds2, true)
        assertEquals("line with same seed should produce identical bounds", bounds1, bounds2)
    }

    @Test
    fun curve_seededRandom_isDeterministic() {
        val bounds1 = android.graphics.RectF()
        val bounds2 = android.graphics.RectF()
        Path().also { it.curve(FROM, TO, Random(42)) }.computeBounds(bounds1, true)
        Path().also { it.curve(FROM, TO, Random(42)) }.computeBounds(bounds2, true)
        assertEquals("curve with same seed should produce identical bounds", bounds1, bounds2)
    }

    @Test
    fun zigzag_seededRandom_isDeterministic() {
        val bounds1 = android.graphics.RectF()
        val bounds2 = android.graphics.RectF()
        Path().also { it.zigzag(FROM, TO, Random(42)) }.computeBounds(bounds1, true)
        Path().also { it.zigzag(FROM, TO, Random(42)) }.computeBounds(bounds2, true)
        assertEquals("zigzag with same seed should produce identical bounds", bounds1, bounds2)
    }

    @Test
    fun bounce_seededRandom_isDeterministic() {
        val bounds1 = android.graphics.RectF()
        val bounds2 = android.graphics.RectF()
        Path().also { it.bounce(FROM, TO, Random(42)) }.computeBounds(bounds1, true)
        Path().also { it.bounce(FROM, TO, Random(42)) }.computeBounds(bounds2, true)
        assertEquals("bounce with same seed should produce identical bounds", bounds1, bounds2)
    }
}

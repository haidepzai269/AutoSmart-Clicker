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
package com.buzbuz.smartautoclicker.core.domain.model.action

import android.graphics.Point
import android.graphics.Rect
import android.os.Build

import androidx.test.ext.junit.runners.AndroidJUnit4

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

import org.robolectric.annotation.Config

import kotlin.random.Random

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.Q])
class RandomZoneTests {

    companion object {
        private const val SAMPLE_COUNT = 10_000
        private const val DISTRIBUTION_TOLERANCE = 0.08
    }

    // ---- Rectangle ----

    @Test
    fun rectangle_allPointsInsideBounds() {
        val bounds = Rect(100, 200, 300, 400)
        val zone = RandomZone.Rectangle(bounds)
        val random = Random(42)

        repeat(SAMPLE_COUNT) {
            val p = zone.randomPoint(random)
            assertTrue("Point (${ p.x }, ${ p.y }) outside rect $bounds",
                p.x in bounds.left..bounds.right && p.y in bounds.top..bounds.bottom)
        }
    }

    @Test
    fun rectangle_distributionRoughlyUniform() {
        val bounds = Rect(0, 0, 100, 100)
        val zone = RandomZone.Rectangle(bounds)
        val random = Random(42)
        val quadrants = IntArray(4)

        repeat(SAMPLE_COUNT) {
            val p = zone.randomPoint(random)
            val qi = (if (p.x >= 50) 1 else 0) + (if (p.y >= 50) 2 else 0)
            quadrants[qi]++
        }

        quadrants.forEach { count ->
            val ratio = count.toDouble() / SAMPLE_COUNT
            assertTrue("Quadrant ratio $ratio outside tolerance", ratio in (0.25 - DISTRIBUTION_TOLERANCE)..(0.25 + DISTRIBUTION_TOLERANCE))
        }
    }

    // ---- Ellipse ----

    @Test
    fun ellipse_allPointsInsideEllipse() {
        val bounds = Rect(100, 100, 500, 300)
        val zone = RandomZone.Ellipse(bounds)
        val random = Random(42)
        val cx = bounds.exactCenterX()
        val cy = bounds.exactCenterY()
        val rx = bounds.width() / 2.0
        val ry = bounds.height() / 2.0

        repeat(SAMPLE_COUNT) {
            val p = zone.randomPoint(random)
            val dx = (p.x - cx) / rx
            val dy = (p.y - cy) / ry
            val dist = dx * dx + dy * dy
            assertTrue("Point (${ p.x }, ${ p.y }) outside ellipse, dist=$dist", dist <= 1.05)
        }
    }

    @Test
    fun ellipse_distributionNotClusteredAtCenter() {
        val bounds = Rect(0, 0, 200, 200)
        val zone = RandomZone.Ellipse(bounds)
        val random = Random(42)
        var innerCount = 0
        val cx = 100.0
        val cy = 100.0

        repeat(SAMPLE_COUNT) {
            val p = zone.randomPoint(random)
            val dx = (p.x - cx) / 100.0
            val dy = (p.y - cy) / 100.0
            if (dx * dx + dy * dy <= 0.25) innerCount++
        }

        val innerRatio = innerCount.toDouble() / SAMPLE_COUNT
        assertTrue("Inner 50% radius has $innerRatio of points, expected ~0.25",
            innerRatio in 0.15..0.35)
    }

    // ---- Freeform ----

    @Test
    fun freeform_simpleSquare_allPointsInside() {
        val vertices = listOf(Point(0, 0), Point(100, 0), Point(100, 100), Point(0, 100))
        val bounds = Rect(0, 0, 100, 100)
        val zone = RandomZone.Freeform(vertices, bounds)
        val random = Random(42)

        repeat(SAMPLE_COUNT) {
            val p = zone.randomPoint(random)
            assertTrue("Point (${ p.x }, ${ p.y }) outside square",
                p.x in 0..100 && p.y in 0..100)
        }
    }

    @Test
    fun freeform_lShape_allPointsInsidePolygon() {
        val vertices = listOf(
            Point(0, 0), Point(100, 0), Point(100, 50),
            Point(50, 50), Point(50, 100), Point(0, 100),
        )
        val bounds = RandomZone.computeBounds(vertices)
        val zone = RandomZone.Freeform(vertices, bounds)
        val random = Random(42)

        repeat(SAMPLE_COUNT) {
            val p = zone.randomPoint(random)
            assertTrue("Point (${ p.x }, ${ p.y }) outside L-shape",
                isInsidePolygon(p, vertices))
        }
    }

    @Test
    fun freeform_thinTriangle_fallbackIsInsideBounds() {
        val vertices = listOf(Point(0, 0), Point(1000, 0), Point(500, 1))
        val bounds = RandomZone.computeBounds(vertices)
        val zone = RandomZone.Freeform(vertices, bounds)
        val random = Random(42)

        repeat(100) {
            val p = zone.randomPoint(random)
            assertTrue("Fallback point (${ p.x }, ${ p.y }) outside bounds",
                p.x in bounds.left..bounds.right && p.y in bounds.top..bounds.bottom)
        }
    }

    // ---- Serialization ----

    @Test
    fun serializeDeserialize_roundTrip() {
        val vertices = listOf(Point(10, 20), Point(30, 40), Point(50, 60))
        val serialized = RandomZone.serializeVertices(vertices)
        val deserialized = RandomZone.deserializeVertices(serialized)
        assertEquals(vertices, deserialized)
    }

    @Test
    fun deserialize_emptyString() {
        assertEquals(emptyList<Point>(), RandomZone.deserializeVertices(""))
    }

    @Test
    fun deserialize_blankString() {
        assertEquals(emptyList<Point>(), RandomZone.deserializeVertices("   "))
    }

    @Test
    fun computeBounds_matchesVertices() {
        val vertices = listOf(Point(10, 5), Point(50, 80), Point(30, 20))
        val bounds = RandomZone.computeBounds(vertices)
        assertEquals(Rect(10, 5, 50, 80), bounds)
    }

    @Test
    fun computeBounds_empty() {
        assertEquals(Rect(), RandomZone.computeBounds(emptyList()))
    }

    // ---- Helper ----

    private fun isInsidePolygon(point: Point, vertices: List<Point>): Boolean {
        var inside = false
        var j = vertices.size - 1
        for (i in vertices.indices) {
            val vi = vertices[i]
            val vj = vertices[j]
            if ((vi.y > point.y) != (vj.y > point.y) &&
                point.x < (vj.x - vi.x) * (point.y - vi.y) / (vj.y - vi.y) + vi.x
            ) {
                inside = !inside
            }
            j = i
        }
        return inside
    }
}

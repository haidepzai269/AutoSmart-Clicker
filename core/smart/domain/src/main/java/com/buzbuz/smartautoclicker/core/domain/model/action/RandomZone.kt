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
import android.util.Log
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

sealed class RandomZone {

    abstract val bounds: Rect

    abstract fun randomPoint(random: Random): Point

    data class Rectangle(override val bounds: Rect) : RandomZone() {
        override fun randomPoint(random: Random): Point = Point(
            random.nextInt(bounds.left, bounds.right + 1),
            random.nextInt(bounds.top, bounds.bottom + 1),
        )
    }

    data class Ellipse(override val bounds: Rect) : RandomZone() {
        override fun randomPoint(random: Random): Point {
            val cx = bounds.exactCenterX()
            val cy = bounds.exactCenterY()
            val rx = bounds.width() / 2f
            val ry = bounds.height() / 2f
            val angle = random.nextFloat() * 2f * Math.PI.toFloat()
            val r = sqrt(random.nextFloat())
            return Point(
                (cx + rx * r * cos(angle)).toInt(),
                (cy + ry * r * sin(angle)).toInt(),
            )
        }
    }

    data class Freeform(val vertices: List<Point>, override val bounds: Rect) : RandomZone() {

        private val centroid: Point by lazy { computeCentroid() }

        override fun randomPoint(random: Random): Point {
            repeat(MAX_REJECTION_ATTEMPTS) {
                val p = Point(
                    random.nextInt(bounds.left, bounds.right + 1),
                    random.nextInt(bounds.top, bounds.bottom + 1),
                )
                if (isInsidePolygon(p)) return p
            }
            Log.w(TAG, "Freeform rejection sampling exhausted ($MAX_REJECTION_ATTEMPTS attempts), using centroid fallback")
            return centroid
        }

        private fun computeCentroid(): Point {
            if (vertices.size < 3) return Point(bounds.centerX(), bounds.centerY())

            var cx = 0.0
            var cy = 0.0
            var totalArea = 0.0
            val v0 = vertices[0]
            for (i in 1 until vertices.size - 1) {
                val v1 = vertices[i]
                val v2 = vertices[i + 1]
                val area = abs(
                    (v1.x - v0.x).toDouble() * (v2.y - v0.y) -
                    (v2.x - v0.x).toDouble() * (v1.y - v0.y)
                ) / 2.0
                cx += area * (v0.x + v1.x + v2.x) / 3.0
                cy += area * (v0.y + v1.y + v2.y) / 3.0
                totalArea += area
            }

            return if (totalArea > 0) {
                val centroidPoint = Point((cx / totalArea).toInt(), (cy / totalArea).toInt())
                if (isInsidePolygon(centroidPoint)) centroidPoint
                else Point(bounds.centerX(), bounds.centerY())
            } else {
                Point(bounds.centerX(), bounds.centerY())
            }
        }

        internal fun isInsidePolygon(point: Point): Boolean {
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

    companion object {
        private const val TAG = "RandomZone"
        private const val MAX_REJECTION_ATTEMPTS = 1000

        fun serializeVertices(vertices: List<Point>): String =
            vertices.joinToString(";") { "${it.x},${it.y}" }

        fun deserializeVertices(data: String): List<Point> =
            if (data.isBlank()) emptyList()
            else data.split(";").mapNotNull { pair ->
                val parts = pair.split(",")
                if (parts.size == 2) {
                    val x = parts[0].toIntOrNull()
                    val y = parts[1].toIntOrNull()
                    if (x != null && y != null) Point(x, y) else null
                } else null
            }

        fun computeBounds(vertices: List<Point>): Rect {
            if (vertices.isEmpty()) return Rect()
            var left = Int.MAX_VALUE
            var top = Int.MAX_VALUE
            var right = Int.MIN_VALUE
            var bottom = Int.MIN_VALUE
            for (v in vertices) {
                if (v.x < left) left = v.x
                if (v.y < top) top = v.y
                if (v.x > right) right = v.x
                if (v.y > bottom) bottom = v.y
            }
            return Rect(left, top, right, bottom)
        }
    }
}

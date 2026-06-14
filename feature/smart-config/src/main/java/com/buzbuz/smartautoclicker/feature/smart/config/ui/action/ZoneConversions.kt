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
package com.buzbuz.smartautoclicker.feature.smart.config.ui.action

import android.content.Context
import com.buzbuz.smartautoclicker.core.domain.model.action.RandomZone
import com.buzbuz.smartautoclicker.core.ui.views.zoneselector.ZoneDrawingMode
import com.buzbuz.smartautoclicker.core.ui.views.zoneselector.ZoneResult
import com.buzbuz.smartautoclicker.feature.smart.config.R

fun ZoneResult.toRandomZone(): RandomZone = when (mode) {
    ZoneDrawingMode.RECTANGLE -> RandomZone.Rectangle(bounds)
    ZoneDrawingMode.ELLIPSE -> RandomZone.Ellipse(bounds)
    ZoneDrawingMode.FREEFORM -> RandomZone.Freeform(vertices, bounds)
}

fun RandomZone.toZoneResult(): ZoneResult = when (this) {
    is RandomZone.Rectangle -> ZoneResult(ZoneDrawingMode.RECTANGLE, bounds, emptyList())
    is RandomZone.Ellipse -> ZoneResult(ZoneDrawingMode.ELLIPSE, bounds, emptyList())
    is RandomZone.Freeform -> ZoneResult(ZoneDrawingMode.FREEFORM, bounds, vertices)
}

fun Context.getZoneDescription(zone: RandomZone?): String = when (zone) {
    is RandomZone.Rectangle -> getString(R.string.field_zone_desc_rect, zone.bounds.width(), zone.bounds.height())
    is RandomZone.Ellipse -> getString(R.string.field_zone_desc_ellipse, zone.bounds.width(), zone.bounds.height())
    is RandomZone.Freeform -> getString(R.string.field_zone_desc_freeform, zone.vertices.size)
    null -> getString(R.string.field_zone_desc_none)
}

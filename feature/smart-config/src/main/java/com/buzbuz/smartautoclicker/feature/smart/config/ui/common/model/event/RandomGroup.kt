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
package com.buzbuz.smartautoclicker.feature.smart.config.ui.common.model.event

import com.buzbuz.smartautoclicker.core.domain.model.NO_RANDOM_GROUP

/**
 * The letter shown for a random group.
 *
 * Stored as a number because that is what it is, shown as a letter because a group named "1" reads as a count or a
 * priority next to the other numbers on the same row, and it is neither.
 */
fun Int.toRandomGroupName(): String =
    if (this == NO_RANDOM_GROUP) "" else ('A' + (this - 1)).toString()

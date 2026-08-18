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
package com.buzbuz.smartautoclicker.core.domain.model

/**
 * Random groups, shared by Events and Actions.
 *
 * Members of the same non zero group are interchangeable ways of doing one thing, and exactly one of them runs. The
 * two levels answer two different shapes of the same question: a group of Events is two ways of answering the same
 * screen, a group of Actions is two ways of performing one step of a sequence whose other steps are shared.
 */

/** Value of a member that is not an alternative to anything, which is every member by default. */
const val NO_RANDOM_GROUP = 0
/** How many groups the user can sort their alternatives into, at each level. */
const val RANDOM_GROUP_COUNT = 4

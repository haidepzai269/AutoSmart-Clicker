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
package com.buzbuz.smartautoclicker.feature.smart.config.ui.mainmenu.debugging

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup

import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView

import com.buzbuz.smartautoclicker.feature.smart.config.databinding.ItemLiveDebuggingEventBinding
import com.buzbuz.smartautoclicker.core.base.extensions.setLeftCompoundDrawable

/**
 * The Events that matched most recently, newest first.
 *
 * A list rather than a single line, because a scenario can have several Events
 * matching at once -- a background Event and an ordered one, typically -- and
 * showing only the last of them reads as the others not running.
 */
class LiveDebuggingEventsAdapter :
    ListAdapter<LiveDebuggingUiState, LiveEventViewHolder>(LiveEventDiffUtilCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LiveEventViewHolder =
        LiveEventViewHolder(
            ItemLiveDebuggingEventBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        )

    override fun onBindViewHolder(holder: LiveEventViewHolder, position: Int) {
        holder.onBind(getItem(position), isLast = position == itemCount - 1)
    }
}

object LiveEventDiffUtilCallback : DiffUtil.ItemCallback<LiveDebuggingUiState>() {
    override fun areItemsTheSame(oldItem: LiveDebuggingUiState, newItem: LiveDebuggingUiState): Boolean =
        oldItem.eventId == newItem.eventId

    override fun areContentsTheSame(oldItem: LiveDebuggingUiState, newItem: LiveDebuggingUiState): Boolean =
        oldItem == newItem
}

class LiveEventViewHolder(
    private val viewBinding: ItemLiveDebuggingEventBinding,
) : RecyclerView.ViewHolder(viewBinding.root) {

    private val actionsAdapter = LiveDebuggingActionsAdapter()

    init {
        viewBinding.actionList.adapter = actionsAdapter
    }

    fun onBind(item: LiveDebuggingUiState, isLast: Boolean) {
        viewBinding.apply {
            debugEventName.apply {
                text = item.eventName
                setLeftCompoundDrawable(item.eventIcon)
            }
            debugEventFulfilledCount.text = item.eventFulfilledCount
            debugEventConditionComputeTime.text = item.eventDuration

            // Hidden rather than blank until this Event injects a gesture: an empty coordinates line reads as a
            // gesture that ran and landed nowhere.
            debugActionCoordinates.apply {
                text = item.actionCoordinates
                contentDescription = item.actionCoordinatesDescription
                visibility = if (item.actionCoordinates.isEmpty()) View.GONE else View.VISIBLE
            }

            // The panel already ends where the last row does, so a rule under it
            // would read as a row that failed to load.
            rowSeparator.visibility = if (isLast) View.GONE else View.VISIBLE
        }

        actionsAdapter.submitList(item.actions)
    }
}

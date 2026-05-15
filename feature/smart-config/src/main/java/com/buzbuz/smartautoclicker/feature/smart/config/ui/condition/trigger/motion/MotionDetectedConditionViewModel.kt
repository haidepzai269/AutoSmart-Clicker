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
package com.buzbuz.smartautoclicker.feature.smart.config.ui.condition.trigger.motion

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope

import com.buzbuz.smartautoclicker.core.domain.model.condition.TriggerCondition
import com.buzbuz.smartautoclicker.core.ui.bindings.dropdown.DropdownItem
import com.buzbuz.smartautoclicker.feature.smart.config.R
import com.buzbuz.smartautoclicker.feature.smart.config.domain.EditionRepository

import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.take
import javax.inject.Inject

private data object AccelerometerItem : DropdownItem(
    title = R.string.dropdown_motion_sensor_type_accelerometer,
    helperText = R.string.dropdown_motion_sensor_type_accelerometer_desc,
    icon = R.drawable.ic_hint_move,
)

private data object GyroscopeItem : DropdownItem(
    title = R.string.dropdown_motion_sensor_type_gyroscope,
    helperText = R.string.dropdown_motion_sensor_type_gyroscope_desc,
    icon = R.drawable.ic_hint_move,
)

@OptIn(FlowPreview::class)
class MotionDetectedConditionViewModel @Inject constructor(
    private val editionRepository: EditionRepository,
) : ViewModel() {

    private val configuredCondition: Flow<TriggerCondition.OnMotionDetected> =
        editionRepository.editionState.editedTriggerConditionState
            .mapNotNull { it.value }
            .filterIsInstance<TriggerCondition.OnMotionDetected>()

    private val editedConditionHasChanged: StateFlow<Boolean> =
        editionRepository.editionState.editedTriggerConditionState
            .map { it.hasChanged }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val isEditingCondition: Flow<Boolean> = editionRepository.isEditingCondition
        .distinctUntilChanged()
        .debounce(1000)

    val name: Flow<String?> = configuredCondition.map { it.name }.take(1)
    val nameError: Flow<Boolean> = configuredCondition.map { it.name.isEmpty() }

    val sensorItems: List<DropdownItem> = listOf(AccelerometerItem, GyroscopeItem)
    val selectedSensorItem: Flow<DropdownItem> = configuredCondition
        .map { condition ->
            when (condition.sensorType) {
                TriggerCondition.OnMotionDetected.SensorType.ACCELEROMETER -> AccelerometerItem
                TriggerCondition.OnMotionDetected.SensorType.GYROSCOPE -> GyroscopeItem
            }
        }

    val threshold: Flow<String?> = configuredCondition
        .map { it.threshold.toString() }
        .take(1)

    val thresholdError: Flow<Boolean> = configuredCondition.map { it.threshold <= 0f }

    val conditionCanBeSaved: Flow<Boolean> = editionRepository.editionState.editedTriggerConditionState
        .map { condition -> condition.canBeSaved }

    fun hasUnsavedModifications(): Boolean =
        editedConditionHasChanged.value

    fun setName(name: String) {
        updateEditedCondition { it.copy(name = name) }
    }

    fun setSensor(item: DropdownItem) {
        updateEditedCondition { oldValue ->
            oldValue.copy(
                sensorType = when (item) {
                    AccelerometerItem -> TriggerCondition.OnMotionDetected.SensorType.ACCELEROMETER
                    GyroscopeItem -> TriggerCondition.OnMotionDetected.SensorType.GYROSCOPE
                    else -> return@updateEditedCondition null
                }
            )
        }
    }

    fun setThreshold(thresholdText: String?) {
        val newThreshold = thresholdText?.toFloatOrNull() ?: -1f
        updateEditedCondition { oldValue ->
            if (oldValue.threshold == newThreshold) null
            else oldValue.copy(threshold = newThreshold)
        }
    }

    private fun updateEditedCondition(
        closure: (oldValue: TriggerCondition.OnMotionDetected) -> TriggerCondition.OnMotionDetected?,
    ) {
        editionRepository.editionState.getEditedCondition<TriggerCondition.OnMotionDetected>()?.let { condition ->
            closure(condition)?.let { newValue ->
                editionRepository.updateEditedCondition(newValue)
            }
        }
    }
}

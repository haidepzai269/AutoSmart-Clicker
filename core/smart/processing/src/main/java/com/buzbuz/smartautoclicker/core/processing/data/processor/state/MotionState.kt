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
package com.buzbuz.smartautoclicker.core.processing.data.processor.state

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.core.content.getSystemService
import com.buzbuz.smartautoclicker.core.domain.model.condition.TriggerCondition
import com.buzbuz.smartautoclicker.core.domain.model.event.TriggerEvent
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.sqrt

interface IMotionState {
    fun isMotionDetected(condition: TriggerCondition.OnMotionDetected): Boolean
}

internal class MotionState(
    triggerEvents: List<TriggerEvent>,
) : IMotionState {

    private val motionConditions: Map<Long, TriggerCondition.OnMotionDetected> =
        buildMap {
            triggerEvents.forEach { triggerEvent ->
                triggerEvent.conditions.forEach { triggerCondition ->
                    if (triggerCondition is TriggerCondition.OnMotionDetected) {
                        put(triggerCondition.getValidId(), triggerCondition)
                    }
                }
            }
        }

    private val detectedMotionByConditionId: ConcurrentHashMap<Long, Boolean> =
        ConcurrentHashMap<Long, Boolean>().apply {
            motionConditions.keys.forEach { put(it, false) }
        }

    private val lastSensorValues: MutableMap<TriggerCondition.OnMotionDetected.SensorType, FloatArray> = mutableMapOf()

    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val sensorType = event.sensor.type.toDomainSensorType() ?: return
            onMotionValuesChanged(sensorType, event.values.copyOf())
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private var sensorManager: SensorManager? = null

    fun onProcessingStarted(context: Context) {
        if (motionConditions.isEmpty()) return

        val manager = context.getSystemService<SensorManager>() ?: return
        sensorManager = manager

        motionConditions.values
            .map { it.sensorType }
            .distinct()
            .forEach { sensorType ->
                manager.getDefaultSensor(sensorType.toAndroidSensorType())?.let { sensor ->
                    manager.registerListener(sensorListener, sensor, SensorManager.SENSOR_DELAY_GAME)
                }
            }
    }

    fun onProcessingStopped() {
        sensorManager?.unregisterListener(sensorListener)
        sensorManager = null
        lastSensorValues.clear()
        clearDetectedMotion()
    }

    override fun isMotionDetected(condition: TriggerCondition.OnMotionDetected): Boolean =
        detectedMotionByConditionId[condition.getValidId()] ?: false

    fun clearDetectedMotion() {
        detectedMotionByConditionId.keys.forEach { conditionId ->
            detectedMotionByConditionId[conditionId] = false
        }
    }

    internal fun onMotionValuesChanged(
        sensorType: TriggerCondition.OnMotionDetected.SensorType,
        values: FloatArray,
    ) {
        val previousValues = lastSensorValues.put(sensorType, values)
        if (previousValues == null || previousValues.size < 3 || values.size < 3) return

        val deltaMagnitude = calculateDeltaMagnitude(previousValues, values)

        motionConditions.values.forEach { condition ->
            if (condition.sensorType == sensorType && deltaMagnitude >= condition.threshold) {
                detectedMotionByConditionId[condition.getValidId()] = true
            }
        }
    }

    private fun calculateDeltaMagnitude(previous: FloatArray, current: FloatArray): Float =
        sqrt(
            ((current[0] - previous[0]) * (current[0] - previous[0]) +
                (current[1] - previous[1]) * (current[1] - previous[1]) +
                (current[2] - previous[2]) * (current[2] - previous[2])).toDouble()
        ).toFloat()
}

private fun TriggerCondition.OnMotionDetected.SensorType.toAndroidSensorType(): Int =
    when (this) {
        TriggerCondition.OnMotionDetected.SensorType.ACCELEROMETER -> Sensor.TYPE_ACCELEROMETER
        TriggerCondition.OnMotionDetected.SensorType.GYROSCOPE -> Sensor.TYPE_GYROSCOPE
    }

private fun Int.toDomainSensorType(): TriggerCondition.OnMotionDetected.SensorType? =
    when (this) {
        Sensor.TYPE_ACCELEROMETER -> TriggerCondition.OnMotionDetected.SensorType.ACCELEROMETER
        Sensor.TYPE_GYROSCOPE -> TriggerCondition.OnMotionDetected.SensorType.GYROSCOPE
        else -> null
    }

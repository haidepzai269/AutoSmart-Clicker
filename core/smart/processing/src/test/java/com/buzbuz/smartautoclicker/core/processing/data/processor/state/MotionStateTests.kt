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

import com.buzbuz.smartautoclicker.core.domain.model.condition.TriggerCondition
import com.buzbuz.smartautoclicker.core.processing.tests.processor.ProcessingTestData
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionStateTests {

    @Test
    fun detectedMotion_isFulfilledWhenThresholdExceeded() {
        ProcessingTestData.reset()
        val scenarioId = ProcessingTestData.newScenarioId()
        val eventId = ProcessingTestData.newEventId()
        val condition = TriggerCondition.OnMotionDetected(
            id = ProcessingTestData.newTestTriggerEvent(
                eventId = eventId,
                scenarioId = scenarioId,
                conditions = emptyList(),
                actions = emptyList(),
            ).id,
            eventId = eventId,
            name = "Motion",
            sensorType = TriggerCondition.OnMotionDetected.SensorType.ACCELEROMETER,
            threshold = 2f,
        )
        val triggerEvent = ProcessingTestData.newTestTriggerEvent(
            eventId = eventId,
            scenarioId = scenarioId,
            conditions = listOf(condition),
            actions = emptyList(),
        )
        val motionState = MotionState(listOf(triggerEvent))

        motionState.onMotionValuesChanged(condition.sensorType, floatArrayOf(0f, 0f, 0f))
        motionState.onMotionValuesChanged(condition.sensorType, floatArrayOf(3f, 0f, 0f))

        assertTrue(motionState.isMotionDetected(condition))
    }

    @Test
    fun clearDetectedMotion_resetsFulfilledState() {
        ProcessingTestData.reset()
        val scenarioId = ProcessingTestData.newScenarioId()
        val eventId = ProcessingTestData.newEventId()
        val condition = TriggerCondition.OnMotionDetected(
            id = com.buzbuz.smartautoclicker.core.base.identifier.Identifier(databaseId = 1),
            eventId = eventId,
            name = "Motion",
            sensorType = TriggerCondition.OnMotionDetected.SensorType.GYROSCOPE,
            threshold = 1f,
        )
        val triggerEvent = ProcessingTestData.newTestTriggerEvent(
            eventId = eventId,
            scenarioId = scenarioId,
            conditions = listOf(condition),
            actions = emptyList(),
        )
        val motionState = MotionState(listOf(triggerEvent))

        motionState.onMotionValuesChanged(condition.sensorType, floatArrayOf(0f, 0f, 0f))
        motionState.onMotionValuesChanged(condition.sensorType, floatArrayOf(2f, 0f, 0f))
        assertTrue(motionState.isMotionDetected(condition))

        motionState.clearDetectedMotion()

        assertFalse(motionState.isMotionDetected(condition))
    }
}

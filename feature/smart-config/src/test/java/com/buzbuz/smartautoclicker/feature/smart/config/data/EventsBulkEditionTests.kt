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
package com.buzbuz.smartautoclicker.feature.smart.config.data

import com.buzbuz.smartautoclicker.core.base.identifier.Identifier
import com.buzbuz.smartautoclicker.core.domain.model.AND
import com.buzbuz.smartautoclicker.core.domain.model.action.ToggleEvent
import com.buzbuz.smartautoclicker.core.domain.model.action.toggleevent.EventToggle
import com.buzbuz.smartautoclicker.core.domain.model.event.ImageEvent
import com.buzbuz.smartautoclicker.core.domain.model.event.TriggerEvent
import com.buzbuz.smartautoclicker.core.domain.model.scenario.Scenario

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Tests for the batch operations backing the event list multi selection.
 *
 * They run on [ScenarioEditor] rather than on the editors directly, because deleting an event is not only removing it
 * from its own list: it also has to strip every toggle event action pointing at it, in both event lists. That wiring
 * only exists once the two editors are assembled together.
 */
class EventsBulkEditionTests {

    private lateinit var editor: ScenarioEditor

    @Before
    fun setUp() {
        editor = ScenarioEditor()
    }

    @Test
    fun deleteImageEvents_removesEveryRequestedEvent() {
        startEditionWithImageEvents(imageEvent(1), imageEvent(2), imageEvent(3), imageEvent(4))

        editor.deleteImageEvents(listOf(eventWithId(1), eventWithId(3)))

        assertEquals(listOf(2L, 4L), editor.getEditedImageEvents().map { it.id.databaseId })
    }

    @Test
    fun deleteImageEvents_leavesTheOthersAlone() {
        startEditionWithImageEvents(imageEvent(1), imageEvent(2))

        editor.deleteImageEvents(listOf(eventWithId(1)))

        assertEquals(1, editor.getEditedImageEvents().size)
        assertEquals("Event 2", editor.getEditedImageEvents().first().name)
    }

    /**
     * The reason this is a batch operation on [ScenarioEditor] and not a loop in the view model: a surviving event may
     * hold a toggle action targeting a deleted one, and leaving that dangling reference behind produces a scenario that
     * cannot be saved.
     */
    @Test
    fun deleteImageEvents_stripsToggleReferencesToTheDeletedEvents() {
        val survivor = imageEvent(3).copy(
            actions = listOf(
                toggleEventAction(actionId = 30, targets = listOf(Identifier(databaseId = 1L), Identifier(databaseId = 2L))),
            ),
        )
        startEditionWithImageEvents(imageEvent(1), imageEvent(2), survivor)

        editor.deleteImageEvents(listOf(eventWithId(1)))

        val remainingToggles = editor.getEditedImageEvents()
            .first { it.id.databaseId == 3L }
            .actions.filterIsInstance<ToggleEvent>()
            .flatMap { it.eventToggles }

        assertEquals(listOf(2L), remainingToggles.map { it.targetEventId?.databaseId })
    }

    @Test
    fun deleteImageEvents_stripsToggleReferencesHeldByTriggerEvents() {
        val triggerHoldingToggle = triggerEvent(10).copy(
            actions = listOf(toggleEventAction(actionId = 100, targets = listOf(Identifier(databaseId = 1L)))),
        )
        editor.startEdition(
            scenario = SCENARIO,
            imageEvents = listOf(imageEvent(1), imageEvent(2)),
            triggerEvents = listOf(triggerHoldingToggle),
        )

        editor.deleteImageEvents(listOf(eventWithId(1)))

        val remainingToggles = editor.getEditedTriggerEvents()
            .first().actions.filterIsInstance<ToggleEvent>()
            .flatMap { it.eventToggles }

        assertTrue("Toggle referencing the deleted event survived", remainingToggles.isEmpty())
    }

    @Test
    fun deleteImageEvents_withEmptySelection_changesNothing() {
        startEditionWithImageEvents(imageEvent(1), imageEvent(2))
        val before = editor.getEditedImageEvents()

        editor.deleteImageEvents(emptyList())

        assertEquals(before, editor.getEditedImageEvents())
    }

    @Test
    fun deleteImageEvents_normalizesThePrioritiesOfTheSurvivors() {
        startEditionWithImageEvents(imageEvent(1), imageEvent(2), imageEvent(3))

        editor.deleteImageEvents(listOf(eventWithId(1)))

        assertEquals(listOf(0, 1), editor.getEditedImageEvents().map { it.priority })
    }

    @Test
    fun setImageEventsEnabledOnStart_updatesOnlyTheSelectedEvents() {
        startEditionWithImageEvents(
            imageEvent(1).copy(enabledOnStart = true),
            imageEvent(2).copy(enabledOnStart = true),
            imageEvent(3).copy(enabledOnStart = true),
        )

        editor.setImageEventsEnabledOnStart(listOf(eventWithId(1), eventWithId(3)), enabledOnStart = false)

        assertEquals(
            mapOf(1L to false, 2L to true, 3L to false),
            editor.getEditedImageEvents().associate { it.id.databaseId to it.enabledOnStart },
        )
    }

    @Test
    fun setImageEventsEnabledOnStart_canEnableBackADisabledEvent() {
        startEditionWithImageEvents(imageEvent(1).copy(enabledOnStart = false))

        editor.setImageEventsEnabledOnStart(listOf(eventWithId(1)), enabledOnStart = true)

        assertTrue(editor.getEditedImageEvents().first().enabledOnStart)
    }

    /** An event already in the requested state must come out untouched, not rebuilt into an equal copy. */
    @Test
    fun setImageEventsEnabledOnStart_leavesAlreadyMatchingEventsUntouched() {
        val alreadyEnabled = imageEvent(1).copy(enabledOnStart = true)
        startEditionWithImageEvents(alreadyEnabled)
        val beforeInstance = editor.getEditedImageEvents().first()

        editor.setImageEventsEnabledOnStart(listOf(eventWithId(1)), enabledOnStart = true)

        assertSame(beforeInstance, editor.getEditedImageEvents().first())
    }

    @Test
    fun setImageEventsEnabledOnStart_ignoresEventsNotInTheList() {
        startEditionWithImageEvents(imageEvent(1).copy(enabledOnStart = true))

        editor.setImageEventsEnabledOnStart(listOf(eventWithId(42)), enabledOnStart = false)

        assertTrue(editor.getEditedImageEvents().first().enabledOnStart)
    }

    @Test
    fun setImageEventsEnabledOnStart_withEmptySelection_changesNothing() {
        startEditionWithImageEvents(imageEvent(1).copy(enabledOnStart = true))

        editor.setImageEventsEnabledOnStart(emptyList(), enabledOnStart = false)

        assertTrue(editor.getEditedImageEvents().first().enabledOnStart)
    }

    @Test
    fun deleteTriggerEvents_removesEveryRequestedEvent() {
        editor.startEdition(
            scenario = SCENARIO,
            imageEvents = emptyList(),
            triggerEvents = listOf(triggerEvent(10), triggerEvent(11), triggerEvent(12)),
        )

        editor.deleteTriggerEvents(listOf(triggerWithId(10), triggerWithId(12)))

        assertEquals(listOf(11L), editor.getEditedTriggerEvents().map { it.id.databaseId })
    }

    @Test
    fun setTriggerEventsEnabledOnStart_updatesOnlyTheSelectedEvents() {
        editor.startEdition(
            scenario = SCENARIO,
            imageEvents = emptyList(),
            triggerEvents = listOf(
                triggerEvent(10).copy(enabledOnStart = true),
                triggerEvent(11).copy(enabledOnStart = true),
            ),
        )

        editor.setTriggerEventsEnabledOnStart(listOf(triggerWithId(10)), enabledOnStart = false)

        assertEquals(
            mapOf(10L to false, 11L to true),
            editor.getEditedTriggerEvents().associate { it.id.databaseId to it.enabledOnStart },
        )
    }

    /** Nothing is written to the database here: dropping the edition must bring every deleted event back. */
    @Test
    fun deleteImageEvents_isOnlyBufferedInTheEdition() {
        startEditionWithImageEvents(imageEvent(1), imageEvent(2))
        editor.deleteImageEvents(listOf(eventWithId(1), eventWithId(2)))
        assertTrue(editor.getEditedImageEvents().isEmpty())

        editor.stopEdition()
        assertNull(editor.editedScenario.value)

        editor.startEdition(SCENARIO, listOf(imageEvent(1), imageEvent(2)), emptyList())
        assertEquals(2, editor.getEditedImageEvents().size)
    }

    private fun startEditionWithImageEvents(vararg events: ImageEvent) {
        editor.startEdition(
            scenario = SCENARIO,
            imageEvents = events.toList(),
            triggerEvents = emptyList(),
        )
    }

    private fun imageEvent(id: Long): ImageEvent = ImageEvent(
        id = Identifier(databaseId = id),
        scenarioId = SCENARIO_ID,
        name = "Event $id",
        conditionOperator = AND,
        priority = (id - 1).toInt(),
        keepDetecting = false,
    )

    private fun triggerEvent(id: Long): TriggerEvent = TriggerEvent(
        id = Identifier(databaseId = id),
        scenarioId = SCENARIO_ID,
        name = "Trigger $id",
        conditionOperator = AND,
    )

    private fun toggleEventAction(actionId: Long, targets: List<Identifier>): ToggleEvent = ToggleEvent(
        id = Identifier(databaseId = actionId),
        eventId = Identifier(databaseId = actionId * 10),
        name = "Toggle $actionId",
        priority = 0,
        eventToggles = targets.mapIndexed { index, target ->
            EventToggle(
                id = Identifier(databaseId = actionId * 100 + index),
                actionId = Identifier(databaseId = actionId),
                targetEventId = target,
                toggleType = ToggleEvent.ToggleType.ENABLE,
            )
        },
    )

    /** Only the id matters for the batch operations, exactly like the selection only carries ids. */
    private fun eventWithId(id: Long): ImageEvent = imageEvent(id)
    private fun triggerWithId(id: Long): TriggerEvent = triggerEvent(id)

    private companion object {
        private val SCENARIO_ID = Identifier(databaseId = 1L)
        private val SCENARIO = Scenario(id = SCENARIO_ID, name = "Scenario", detectionQuality = 1200)
    }
}

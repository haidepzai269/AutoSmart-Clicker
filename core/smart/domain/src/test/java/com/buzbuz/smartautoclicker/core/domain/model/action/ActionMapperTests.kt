/*
 * Copyright (C) 2024 Kevin Buzeau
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

import android.os.Build

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.buzbuz.smartautoclicker.core.database.entity.CompleteActionEntity
import com.buzbuz.smartautoclicker.core.domain.model.NO_RANDOM_GROUP
import com.buzbuz.smartautoclicker.core.domain.model.action.mapper.toDomain
import com.buzbuz.smartautoclicker.core.domain.model.action.mapper.toEntity

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.Q])
class ActionMapperTests {

    @Test
    fun click_toEntity() {
        assertEquals(
            ActionTestsData.getNewClickEntity(eventId = ActionTestsData.ACTION_EVENT_ID).action,
            ActionTestsData.getNewClick(eventId = ActionTestsData.ACTION_EVENT_ID).toEntity(),
        )
    }

    @Test
    fun click_toDomain() {
        assertEquals(
            ActionTestsData.getNewClick(eventId = ActionTestsData.ACTION_EVENT_ID),
            ActionTestsData.getNewClickEntity(eventId = ActionTestsData.ACTION_EVENT_ID).toDomain(),
        )
    }

    @Test
    fun swipe_toEntity() {
        assertEquals(
            ActionTestsData.getNewSwipeEntity(eventId = ActionTestsData.ACTION_EVENT_ID).action,
            ActionTestsData.getNewSwipe(eventId = ActionTestsData.ACTION_EVENT_ID).toEntity(),
        )
    }

    @Test
    fun swipe_toDomain() {
        assertEquals(
            ActionTestsData.getNewSwipe(eventId = ActionTestsData.ACTION_EVENT_ID),
            ActionTestsData.getNewSwipeEntity(eventId = ActionTestsData.ACTION_EVENT_ID).toDomain(),
        )
    }

    @Test
    fun pause_toEntity() {
        assertEquals(
            ActionTestsData.getNewPauseEntity(eventId = ActionTestsData.ACTION_EVENT_ID).action,
            ActionTestsData.getNewPause(eventId = ActionTestsData.ACTION_EVENT_ID).toEntity(),
        )
    }

    @Test
    fun pause_toDomain() {
        assertEquals(
            ActionTestsData.getNewPause(eventId = ActionTestsData.ACTION_EVENT_ID),
            ActionTestsData.getNewPauseEntity(eventId = ActionTestsData.ACTION_EVENT_ID).toDomain(),
        )
    }

    @Test
    fun intent_toEntity() {
        assertEquals(
            ActionTestsData.getNewIntentEntity(eventId = ActionTestsData.ACTION_EVENT_ID).action,
            ActionTestsData.getNewIntent(eventId = ActionTestsData.ACTION_EVENT_ID).toEntity()
        )
    }

    @Test
    fun intent_toDomain() {
        assertEquals(
            ActionTestsData.getNewIntent(eventId = ActionTestsData.ACTION_EVENT_ID),
            ActionTestsData.getNewIntentEntity(eventId = ActionTestsData.ACTION_EVENT_ID).toDomain(),
        )
    }

    @Test
    fun toggleEvent_toEntity() {
        assertEquals(
            ActionTestsData.getNewToggleEventEntity(eventId = ActionTestsData.ACTION_EVENT_ID).action,
            ActionTestsData.getNewToggleEvent(eventId = ActionTestsData.ACTION_EVENT_ID).toEntity()
        )
    }

    @Test
    fun toggleEvent_toDomain() {
        assertEquals(
            ActionTestsData.getNewToggleEvent(eventId = ActionTestsData.ACTION_EVENT_ID),
            ActionTestsData.getNewToggleEventEntity(eventId = ActionTestsData.ACTION_EVENT_ID).toDomain(),
        )
    }

    /**
     * The group has to survive the round trip, for each of the three types that can carry one.
     *
     * A group lost on the way to the database is the worst failure this feature has: the alternatives stop being
     * alternatives and every one of them runs, so the event taps two or three times where it should tap once, and
     * nothing anywhere reports it. Checked per type because each type has its own hand written mapper pair, so
     * getting it right in one says nothing about the others.
     */
    @Test
    fun randomGroup_survivesTheRoundTrip() {
        val click = ActionTestsData.getNewClick(eventId = ActionTestsData.ACTION_EVENT_ID).copy(randomGroup = 2)
        val swipe = ActionTestsData.getNewSwipe(eventId = ActionTestsData.ACTION_EVENT_ID).copy(randomGroup = 3)
        val pause = ActionTestsData.getNewPause(eventId = ActionTestsData.ACTION_EVENT_ID).copy(randomGroup = 4)

        assertEquals(2, click.toEntity().randomGroup)
        assertEquals(3, swipe.toEntity().randomGroup)
        assertEquals(4, pause.toEntity().randomGroup)

        assertEquals(click, CompleteActionEntity(click.toEntity(), emptyList(), emptyList()).toDomain())
        assertEquals(swipe, CompleteActionEntity(swipe.toEntity(), emptyList(), emptyList()).toDomain())
        assertEquals(pause, CompleteActionEntity(pause.toEntity(), emptyList(), emptyList()).toDomain())
    }

    /** The default has to be "not an alternative", or every existing action silently joins group zero's lottery. */
    @Test
    fun randomGroup_defaultsToNoGroup() {
        assertEquals(NO_RANDOM_GROUP, ActionTestsData.getNewClick(eventId = ActionTestsData.ACTION_EVENT_ID).randomGroup)
        assertEquals(NO_RANDOM_GROUP, ActionTestsData.getNewSwipe(eventId = ActionTestsData.ACTION_EVENT_ID).randomGroup)
        assertEquals(NO_RANDOM_GROUP, ActionTestsData.getNewPause(eventId = ActionTestsData.ACTION_EVENT_ID).randomGroup)
    }
}

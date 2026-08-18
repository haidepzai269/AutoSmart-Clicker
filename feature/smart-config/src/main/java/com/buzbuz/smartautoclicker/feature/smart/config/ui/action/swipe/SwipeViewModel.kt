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
package com.buzbuz.smartautoclicker.feature.smart.config.ui.action.swipe

import com.buzbuz.smartautoclicker.core.domain.model.NO_RANDOM_GROUP
import com.buzbuz.smartautoclicker.core.domain.model.action.Action
import com.buzbuz.smartautoclicker.feature.smart.config.ui.common.dialogs.getRandomGroupDescription
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Point

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope

import com.buzbuz.smartautoclicker.core.bitmaps.BitmapRepository
import com.buzbuz.smartautoclicker.core.domain.ext.getConditionBitmap
import com.buzbuz.smartautoclicker.core.domain.model.AND
import com.buzbuz.smartautoclicker.core.domain.model.OR
import com.buzbuz.smartautoclicker.core.domain.model.action.Swipe
import com.buzbuz.smartautoclicker.core.domain.model.condition.ImageCondition
import com.buzbuz.smartautoclicker.core.domain.model.event.ImageEvent
import com.buzbuz.smartautoclicker.core.domain.model.event.TriggerEvent
import com.buzbuz.smartautoclicker.feature.smart.config.R
import com.buzbuz.smartautoclicker.feature.smart.config.domain.EditionRepository
import com.buzbuz.smartautoclicker.feature.smart.config.ui.action.ActionTrackDropdownItem
import com.buzbuz.smartautoclicker.feature.smart.config.ui.action.GestureModeDropdownItem
import com.buzbuz.smartautoclicker.feature.smart.config.ui.common.model.condition.UiImageCondition
import com.buzbuz.smartautoclicker.feature.smart.config.ui.common.model.condition.toUiImageCondition
import com.buzbuz.smartautoclicker.feature.smart.config.utils.getEventConfigPreferences
import com.buzbuz.smartautoclicker.feature.smart.config.utils.getImageConditionBitmap
import com.buzbuz.smartautoclicker.feature.smart.config.utils.putSwipeDurationConfig

import com.buzbuz.smartautoclicker.core.domain.model.action.RandomZone
import com.buzbuz.smartautoclicker.feature.smart.config.ui.action.getZoneDescription

import dagger.hilt.android.qualifiers.ApplicationContext

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.FlowPreview
import com.buzbuz.smartautoclicker.core.settings.SettingsRepository
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@OptIn(FlowPreview::class)
class SwipeViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val bitmapRepository: BitmapRepository,
    private val editionRepository: EditionRepository,
    settingsRepository: SettingsRepository,
) : ViewModel() {

    /** The action being configured by the user. */
    private val configuredSwipe = editionRepository.editionState.editedActionState
        .mapNotNull { action -> action.value }
        .filterIsInstance<Swipe>()

    private val _isFromZoneMode = MutableStateFlow(false)
    private val _isToZoneMode = MutableStateFlow(false)

    init {
        viewModelScope.launch {
            configuredSwipe.take(1).collect { swipe ->
                _isFromZoneMode.value = swipe.fromZone != null
                _isToZoneMode.value = swipe.toZone != null
            }
        }
    }

    private val editedActionHasChanged: StateFlow<Boolean> =
        editionRepository.editionState.editedActionState
            .map { it.hasChanged }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Event configuration shared preferences. */
    private val sharedPreferences: SharedPreferences = context.getEventConfigPreferences()

    /** Tells if the user is currently editing an action. If that's not the case, dialog should be closed. */
    val isEditingAction: Flow<Boolean> = editionRepository.isEditingAction
        .distinctUntilChanged()
        .debounce(1000)

    /** The name of the swipe. */
    val name: Flow<String?> = configuredSwipe
        .map { it.name }
        .take(1)
    /** Tells if the action name is valid or not. */
    val nameError: Flow<Boolean> = configuredSwipe.map { it.name?.isEmpty() ?: true }

    /** The duration between the start and end of the swipe in milliseconds. */
    val swipeDuration: Flow<String?> = configuredSwipe
        .map { it.swipeDuration?.toString() }
        .take(1)
    /** Tells if the swipe duration value is valid or not. */
    val swipeDurationError: Flow<Boolean> = configuredSwipe.map { (it.swipeDuration ?: -1) <= 0 }

    val trackItem: Flow<ActionTrackDropdownItem> = configuredSwipe
        .map { ActionTrackDropdownItem.fromTrackIndex(it.trackIndex) }

    /** See the equivalent in ClickViewModel: predicted from the last known root answer. */
    val gestureModeItem: Flow<GestureModeDropdownItem> = combine(
        configuredSwipe,
        settingsRepository.isRootInputUsableFlow,
    ) { swipe, rootAvailable ->
        GestureModeDropdownItem.fromMode(swipe.gestureMode, rootAvailable)
    }

    /** Only the single press mode asks the user for a duration. */
    val isDurationVisible: Flow<Boolean> = configuredSwipe
        .map { it.gestureMode.needsDuration }

    val swipeTypeItem: Flow<SwipeTypeDropdownItem> = configuredSwipe
        .map { SwipeTypeDropdownItem.fromSwipeType(it.swipeType) }

    val availableConditions: StateFlow<List<UiImageCondition>> =
        editionRepository.editionState.editedEventImageConditionsState
            .map { state ->
                state.value?.filter { it.shouldBeDetected }?.map {
                    it.toUiImageCondition(context = context, shortThreshold = true, inError = !it.isComplete())
                } ?: emptyList()
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val toPositionStateUi: Flow<SwipeToPositionUiState?> =
        combine(editionRepository.editionState.editedEventState, configuredSwipe) { event, swipe ->
            val evt = event.value ?: return@combine null
            when {
                evt is TriggerEvent ->
                    SwipeToPositionUiState(
                        positionType = Swipe.PositionType.USER_SELECTED,
                        isTypeFieldVisible = false,
                        isSelectorVisible = false,
                        isSelectorEnabled = false,
                        selectorTitle = "",
                        selectorDescription = null,
                    )
                evt is ImageEvent && swipe.toPositionType == Swipe.PositionType.USER_SELECTED ->
                    SwipeToPositionUiState(
                        positionType = Swipe.PositionType.USER_SELECTED,
                        isTypeFieldVisible = true,
                        isSelectorVisible = false,
                        isSelectorEnabled = false,
                        selectorTitle = "",
                        selectorDescription = null,
                    )
                evt is ImageEvent && swipe.toPositionType == Swipe.PositionType.ON_DETECTED_CONDITION && evt.conditionOperator == OR ->
                    SwipeToPositionUiState(
                        positionType = Swipe.PositionType.ON_DETECTED_CONDITION,
                        isTypeFieldVisible = true,
                        isSelectorVisible = true,
                        isSelectorEnabled = false,
                        selectorTitle = context.getString(R.string.field_swipe_to_condition_title_or),
                        selectorDescription = context.getString(R.string.field_swipe_to_condition_desc_or),
                    )
                evt is ImageEvent && swipe.toPositionType == Swipe.PositionType.ON_DETECTED_CONDITION && evt.conditionOperator == AND -> {
                    val condition = evt.conditions.find { it.id == swipe.toConditionId }
                    val bitmap = condition?.let { bitmapRepository.getConditionBitmap(it) }
                    SwipeToPositionUiState(
                        positionType = Swipe.PositionType.ON_DETECTED_CONDITION,
                        isTypeFieldVisible = true,
                        isSelectorVisible = true,
                        isSelectorEnabled = availableConditions.value.isNotEmpty(),
                        selectorTitle = context.getString(R.string.field_swipe_to_condition_title_and),
                        selectorDescription = if (condition == null)
                            context.getString(R.string.field_swipe_to_condition_desc_not_found)
                        else context.getString(R.string.field_swipe_to_condition_desc, condition.name),
                        selectorBitmap = bitmap,
                    )
                }
                else -> null
            }
        }.flowOn(Dispatchers.IO).distinctUntilChanged()

    val fromPositionUi: Flow<SwipeFromPositionUiState> =
        combine(configuredSwipe, _isFromZoneMode, _isToZoneMode) { swipe, isFromZone, isToZone ->
            SwipeFromPositionUiState(
                isFromZoneMode = isFromZone,
                fromSelectorTitle = if (isFromZone) context.getString(R.string.field_swipe_from_zone_title)
                                    else context.getString(R.string.field_swipe_positions_title),
                fromSelectorDescription = if (isFromZone) {
                    context.getZoneDescription(swipe.fromZone)
                } else {
                    val from = swipe.from
                    val to = swipe.to
                    if (from != null && to != null) context.getString(R.string.field_swipe_positions_desc, from.x, from.y, to.x, to.y)
                    else context.getString(R.string.generic_select_the_position)
                },
                isToModeVisible = isFromZone && swipe.toPositionType == Swipe.PositionType.USER_SELECTED,
                isToZoneMode = isToZone,
                isToSelectorVisible = isFromZone && swipe.toPositionType == Swipe.PositionType.USER_SELECTED,
                toSelectorTitle = if (isToZone) context.getString(R.string.field_swipe_to_zone_title)
                                  else context.getString(R.string.field_swipe_to_position_title),
                toSelectorDescription = if (isToZone) {
                    context.getZoneDescription(swipe.toZone)
                } else {
                    val to = swipe.to
                    if (to != null) context.getString(R.string.field_swipe_to_position_desc, to.x, to.y)
                    else context.getString(R.string.generic_select_the_position)
                },
            )
        }.flowOn(Dispatchers.IO).distinctUntilChanged()

    /** The start and end positions of the swipe. */
    val positions: Flow<Pair<Point, Point>?> = configuredSwipe
        .map { swipe ->
            val from = swipe.from
            val to = swipe.to
            if (from != null && to != null) from to to
            else null
        }

    /** Tells if the configured swipe is valid and can be saved. */
    val isValidAction: Flow<Boolean> =  editionRepository.editionState.editedActionState
        .map { it.canBeSaved }

    fun getEditedSwipe(): Swipe? =
        editionRepository.editionState.getEditedAction()

    fun hasUnsavedModifications(): Boolean =
        editedActionHasChanged.value

    /**
     * Set the name of the swipe.
     * @param name the new name.
     */
        /**
     * Which alternatives this Action is drawn against, and who the others are.
     *
     * Named rather than lettered only: "Group A" alone would make the user open every other Action of the Event to
     * find out what it is an alternative to.
     */
    val randomGroupDescription: Flow<String> = configuredSwipe
        .map { action ->
            context.getRandomGroupDescription(
                group = action.randomGroup,
                otherMemberNames = (editionRepository.editionState.getEditedEventActions<Action>() ?: emptyList())
                    .filter { other -> other.randomGroup == action.randomGroup && other.id != action.id }
                    .map { other -> other.name ?: "" },
                noneRes = R.string.field_action_random_group_none,
            )
        }

    fun getRandomGroup(): Int =
        editionRepository.editionState.getEditedAction<Swipe>()?.randomGroup ?: NO_RANDOM_GROUP

    fun setRandomGroup(group: Int) {
        editionRepository.editionState.getEditedAction<Swipe>()?.let { action ->
            editionRepository.updateEditedAction(action.copy(randomGroup = group))
        }
    }

    fun setName(name: String) {
        editionRepository.editionState.getEditedAction<Swipe>()?.let { swipe ->
            editionRepository.updateEditedAction(swipe.copy(name = "" + name))
        }
    }

    /**
     * Set the start and end positions of the swipe.
     * @param from the new start position.
     * @param to the new end position.
     */
    fun setPositions(from: Point, to: Point) {
        editionRepository.editionState.getEditedAction<Swipe>()?.let { swipe ->
            editionRepository.updateEditedAction(swipe.copy(from = from, to = to))
        }
    }

    /**
     * Set the duration of the swipe.
     * @param durationMs the new duration in milliseconds.
     */
    fun setSwipeDuration(durationMs: Long?) {
        editionRepository.editionState.getEditedAction<Swipe>()?.let { swipe ->
            editionRepository.updateEditedAction(swipe.copy(swipeDuration = durationMs))
        }
    }

    fun setGestureMode(modeItem: GestureModeDropdownItem) {
        editionRepository.editionState.getEditedAction<Swipe>()?.let { action ->
            editionRepository.updateEditedAction(action.copy(gestureMode = modeItem.mode))
        }
    }

    fun setTrack(trackItem: ActionTrackDropdownItem) {
        editionRepository.editionState.getEditedAction<Swipe>()?.let { swipe ->
            editionRepository.updateEditedAction(swipe.copy(trackIndex = trackItem.trackIndex))
        }
    }

    fun setSwipeType(item: SwipeTypeDropdownItem) {
        editionRepository.editionState.getEditedAction<Swipe>()?.let { swipe ->
            editionRepository.updateEditedAction(swipe.copy(swipeType = item.swipeType))
        }
    }

    fun setToPositionType(type: Swipe.PositionType) {
        editionRepository.editionState.getEditedAction<Swipe>()?.let { swipe ->
            editionRepository.updateEditedAction(swipe.copy(toPositionType = type))
        }
    }

    fun setFromPositionMode(isZone: Boolean) {
        _isFromZoneMode.value = isZone
        editionRepository.editionState.getEditedAction<Swipe>()?.let { swipe ->
            if (isZone) {
                editionRepository.updateEditedAction(swipe.copy(from = null))
            } else {
                editionRepository.updateEditedAction(swipe.copy(fromZone = null))
            }
        }
    }

    fun setToPositionMode(isZone: Boolean) {
        _isToZoneMode.value = isZone
        editionRepository.editionState.getEditedAction<Swipe>()?.let { swipe ->
            if (isZone) {
                editionRepository.updateEditedAction(swipe.copy(to = null))
            } else {
                editionRepository.updateEditedAction(swipe.copy(toZone = null))
            }
        }
    }

    fun setFromZone(zone: RandomZone) {
        editionRepository.editionState.getEditedAction<Swipe>()?.let { swipe ->
            editionRepository.updateEditedAction(swipe.copy(fromZone = zone, from = null))
        }
    }

    fun setToZone(zone: RandomZone) {
        editionRepository.editionState.getEditedAction<Swipe>()?.let { swipe ->
            editionRepository.updateEditedAction(swipe.copy(toZone = zone, to = null))
        }
    }

    fun setToPosition(position: Point) {
        editionRepository.editionState.getEditedAction<Swipe>()?.let { swipe ->
            editionRepository.updateEditedAction(swipe.copy(to = position))
        }
    }

    fun setConditionToSwipeTo(condition: ImageCondition) {
        editionRepository.editionState.getEditedAction<Swipe>()?.let { swipe ->
            editionRepository.updateEditedAction(swipe.copy(toConditionId = condition.id))
        }
    }

    fun getConditionBitmap(condition: ImageCondition, onBitmapLoaded: (Bitmap?) -> Unit): Job =
        getImageConditionBitmap(bitmapRepository, condition, onBitmapLoaded)

    fun saveLastConfig() {
        editionRepository.editionState.getEditedAction<Swipe>()?.let { swipe ->
            sharedPreferences.edit().putSwipeDurationConfig(swipe.swipeDuration ?: 0).apply()
        }
    }
}

data class SwipeToPositionUiState(
    val positionType: Swipe.PositionType,
    val isTypeFieldVisible: Boolean,
    val isSelectorVisible: Boolean,
    val isSelectorEnabled: Boolean,
    val selectorTitle: String,
    val selectorDescription: String?,
    val selectorBitmap: Bitmap? = null,
)

data class SwipeFromPositionUiState(
    val isFromZoneMode: Boolean,
    val fromSelectorTitle: String,
    val fromSelectorDescription: String?,
    val isToModeVisible: Boolean,
    val isToZoneMode: Boolean,
    val isToSelectorVisible: Boolean,
    val toSelectorTitle: String,
    val toSelectorDescription: String?,
)

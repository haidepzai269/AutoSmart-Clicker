package com.buzbuz.smartautoclicker.feature.smart.config.ui.event.wizard

import android.content.Context

import androidx.lifecycle.ViewModel

import com.buzbuz.smartautoclicker.core.domain.model.event.ImageEvent
import com.buzbuz.smartautoclicker.feature.smart.config.domain.EditionRepository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

import javax.inject.Inject

class MultiTrackWizardViewModel @Inject constructor(
    private val editionRepository: EditionRepository,
) : ViewModel() {

    private val _namePrefix = MutableStateFlow("")
    val namePrefix: StateFlow<String> = _namePrefix

    private val _trackCount = MutableStateFlow(2)

    private val _trackTypes = List(4) { MutableStateFlow(true) }

    val trackCountItem: Flow<TrackCountDropdownItem> =
        _trackCount.map { TrackCountDropdownItem.fromCount(it) }

    val trackCount: StateFlow<Int> = _trackCount

    fun getTrackTypeItem(index: Int): Flow<WizardActionTypeDropdownItem> =
        _trackTypes[index].map { WizardActionTypeDropdownItem.fromIsClick(it) }

    val isValid: Flow<Boolean> = combine(_namePrefix, _trackCount) { name, _ ->
        name.isNotBlank()
    }

    fun setNamePrefix(name: String) {
        _namePrefix.value = name
    }

    fun setTrackCount(item: TrackCountDropdownItem) {
        _trackCount.value = item.count
    }

    fun setTrackType(index: Int, item: WizardActionTypeDropdownItem) {
        _trackTypes[index].value = item.isClick
    }

    /**
     * Build a single image event containing one gesture action per track.
     *
     * All actions live in the SAME event on purpose: [ActionExecutor] batches the gestures of one
     * event into a single GestureDescription, one stroke per track index, so they are dispatched in
     * parallel. Actions spread over several events would be executed sequentially by the
     * ScenarioProcessor event loop instead.
     *
     * The returned event is NOT saved: it is a draft handed to the event config dialog so the user
     * can add the image condition and the gesture positions required to make it complete.
     */
    fun createMultiTrackEvent(context: Context): ImageEvent {
        val prefix = _namePrefix.value
        val count = _trackCount.value

        val event = editionRepository.editedItemsBuilder.createNewImageEvent(context)
            .copy(name = prefix)

        // Actions are built against the edited event so they get its id. This edition is temporary:
        // it is stopped without any upsert, so nothing is persisted here.
        editionRepository.startEventEdition(event)
        val actions = try {
            (1..count).map { trackIndex ->
                if (_trackTypes[trackIndex - 1].value) {
                    editionRepository.editedItemsBuilder.createNewClick(context)
                        .copy(
                            name = "$prefix Click $trackIndex",
                            trackIndex = trackIndex,
                            priority = trackIndex - 1,
                        )
                } else {
                    editionRepository.editedItemsBuilder.createNewSwipe(context)
                        .copy(
                            name = "$prefix Swipe $trackIndex",
                            trackIndex = trackIndex,
                            priority = trackIndex - 1,
                        )
                }
            }
        } finally {
            editionRepository.stopEventEdition()
        }

        return event.copy(actions = actions)
    }
}

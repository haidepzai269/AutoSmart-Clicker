package com.buzbuz.smartautoclicker.feature.smart.config.ui.event.wizard

import android.content.Context

import androidx.lifecycle.ViewModel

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

    fun createMultiTrackEvents(context: Context) {
        val prefix = _namePrefix.value
        val count = _trackCount.value

        for (i in 1..count) {
            val event = editionRepository.editedItemsBuilder.createNewImageEvent(context)
                .copy(name = "$prefix - Track $i")

            editionRepository.startEventEdition(event)

            val isClick = _trackTypes[i - 1].value
            val action = if (isClick) {
                editionRepository.editedItemsBuilder.createNewClick(context)
                    .copy(trackIndex = i, name = "$prefix Click $i")
            } else {
                editionRepository.editedItemsBuilder.createNewSwipe(context)
                    .copy(trackIndex = i, name = "$prefix Swipe $i")
            }

            editionRepository.startActionEdition(action)
            editionRepository.upsertEditedAction()
            editionRepository.stopActionEdition()

            editionRepository.upsertEditedEvent()
            editionRepository.stopEventEdition()
        }
    }
}

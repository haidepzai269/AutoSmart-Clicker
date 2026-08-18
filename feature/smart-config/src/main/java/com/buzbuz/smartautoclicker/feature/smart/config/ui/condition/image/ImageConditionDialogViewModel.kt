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
package com.buzbuz.smartautoclicker.feature.smart.config.ui.condition.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.view.View

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.buzbuz.smartautoclicker.core.bitmaps.BitmapRepository

import com.buzbuz.smartautoclicker.core.domain.ext.getConditionBitmap
import com.buzbuz.smartautoclicker.core.domain.model.DetectionType
import com.buzbuz.smartautoclicker.core.domain.model.IN_AREA
import com.buzbuz.smartautoclicker.core.domain.model.condition.ImageCondition
import com.buzbuz.smartautoclicker.core.ui.monitoring.MonitoredViewType
import com.buzbuz.smartautoclicker.core.ui.monitoring.MonitoredViewsManager
import com.buzbuz.smartautoclicker.feature.smart.config.R
import com.buzbuz.smartautoclicker.feature.smart.config.domain.EditionRepository
import dagger.hilt.android.qualifiers.ApplicationContext

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.take
import javax.inject.Inject
import kotlin.math.max

@OptIn(FlowPreview::class)
class ImageConditionViewModel @Inject constructor(
    @ApplicationContext context: Context,
    private val bitmapRepository: BitmapRepository,
    private val editionRepository: EditionRepository,
    private val monitoredViewsManager: MonitoredViewsManager,
) : ViewModel() {

    /** The condition being configured by the user. */
    private val configuredCondition = editionRepository.editionState.editedImageConditionState
        .mapNotNull { it.value }

    private val editedConditionHasChanged: StateFlow<Boolean> =
        editionRepository.editionState.editedImageConditionState
            .map { it.hasChanged }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Tells if the user is currently editing a condition. If that's not the case, dialog should be closed. */
    val isEditingCondition: Flow<Boolean> = editionRepository.isEditingCondition
        .distinctUntilChanged()
        .debounce(1000)

    /** The type of detection currently selected by the user. */
    val name: Flow<String?> = configuredCondition.map { it.name }.take(1)
    /** Tells if the condition name is valid or not. */
    val nameError: Flow<Boolean> = configuredCondition.map { it.name.isEmpty() }

    /** Tells if the condition should be present or not on the screen. */
    val shouldBeDetected: Flow<Boolean> = configuredCondition
        .map { condition -> condition.shouldBeDetected }

    /** The type of detection currently selected by the user. */
    val detectionType: Flow<DetectionTypeState> = configuredCondition
        .map { condition ->
            context.getDetectionTypeState(condition.detectionType, condition.detectionArea ?: condition.area)
        }
        .filterNotNull()

    /** The condition threshold value currently edited by the user. */
    val threshold: Flow<Int> = configuredCondition.mapNotNull { it.threshold }
    /** The bitmap for the configured condition. */
    val conditionBitmap: Flow<Bitmap?> = configuredCondition.map { condition ->
        bitmapRepository.getConditionBitmap(condition)
    }.flowOn(Dispatchers.IO)

    /** Whether the colours are part of what this condition asks. Off means only its shape is. */
    val isColorGateEnabled: Flow<Boolean> = configuredCondition
        .map { condition -> condition.colorTolerance != null }
        .distinctUntilChanged()

    /**
     * The colour gap currently allowed, or the value the slider starts on once the gate is turned on.
     *
     * The gate being off is carried by [isColorGateEnabled], not by this: a slider showing nothing has nowhere to
     * start from the moment the user flips the switch.
     */
    val colorTolerance: Flow<Int> = configuredCondition
        .map { condition -> condition.colorTolerance ?: DEFAULT_COLOR_TOLERANCE }

    /**
     * The colour the gate holds candidates to, for display only.
     *
     * Worked out here a second time rather than read back from the detector, which computes it natively on the
     * scaled condition and is not reachable from a config dialog. The two can land a level or two apart; what
     * matters is that the user sees which colour their crop actually captured, not the exact number the matcher
     * uses. Nothing is ever saved from this -- the image stays the only source of truth for the colour, so a
     * recaptured condition cannot end up matched against the colour of the one it replaced.
     */
    val conditionColor: Flow<Int?> = conditionBitmap
        .map { bitmap -> bitmap?.averageOpaqueColor() }
        .flowOn(Dispatchers.Default)
    /** Tells if the configured condition is valid and can be saved. */
    val conditionCanBeSaved: Flow<Boolean> = editionRepository.editionState.editedImageConditionState.map { condition ->
        condition.canBeSaved
    }

    fun hasUnsavedModifications(): Boolean =
        editedConditionHasChanged.value

    /**
     * Set the configured condition name.
     * @param name the new condition name.
     */
    fun setName(name: String) {
        updateEditedCondition { it.copy(name = name) }
    }

    /** Set the shouldBeDetected value of the condition. */
    fun toggleShouldBeDetected() {
        updateEditedCondition { oldCondition ->
            oldCondition.copy(shouldBeDetected = !oldCondition.shouldBeDetected)
        }
    }

    /** Set the detection type. */
    fun setDetectionType(newType: Int) {
        updateEditedCondition { oldCondition ->
            val detectionArea =
                if (oldCondition.detectionArea == null && newType == IN_AREA) oldCondition.area
                else oldCondition.detectionArea

            oldCondition.copy(detectionType = newType, detectionArea = detectionArea)
        }
    }

    /** Set the area to detect in. */
    fun setDetectionArea(area: Rect) {
        updateEditedCondition { oldCondition ->
            oldCondition.copy(detectionArea = sanitizeAreaForCondition(area, oldCondition.area))
        }
    }

    /**
     * Set the threshold of the configured condition.
     * @param value the new threshold value.
     */
    fun setThreshold(value: Int) {
        updateEditedCondition { oldCondition ->
            oldCondition.copy(threshold = value)
        }
    }

    /** Turn the colour check on or off for the configured condition. */
    fun toggleColorGate() {
        updateEditedCondition { oldCondition ->
            oldCondition.copy(
                colorTolerance =
                    if (oldCondition.colorTolerance != null) null
                    else DEFAULT_COLOR_TOLERANCE,
            )
        }
    }

    /**
     * Set how far the colours may sit apart, in levels.
     * Ignored while the gate is off: there is no value to change until the user turns it on.
     */
    fun setColorTolerance(value: Int) {
        updateEditedCondition { oldCondition ->
            if (oldCondition.colorTolerance == null) null
            else oldCondition.copy(colorTolerance = value.coerceIn(MIN_COLOR_TOLERANCE, MAX_COLOR_TOLERANCE.toInt()))
        }
    }

    fun isConditionRelatedToClick(): Boolean =
        editionRepository.editionState.isEditedConditionReferencedByClick()


    fun monitorSaveButtonView(view: View) {
        monitoredViewsManager.attach(MonitoredViewType.CONDITION_DIALOG_BUTTON_SAVE, view)
    }

    fun monitorDetectionTypeItemWholeScreenView(view: View) {
        monitoredViewsManager.attach(MonitoredViewType.CONDITION_DIALOG_FIELD_TYPE_ITEM_WHOLE_SCREEN, view)
    }

    fun stopViewMonitoring() {
        monitoredViewsManager.detach(MonitoredViewType.CONDITION_DIALOG_BUTTON_SAVE)
        monitoredViewsManager.detach(MonitoredViewType.CONDITION_DIALOG_FIELD_TYPE_ITEM_WHOLE_SCREEN)
    }

    private fun sanitizeAreaForCondition(area: Rect, conditionArea: Rect): Rect {
        val left = max(area.left, 0)
        val top = max(area.top, 0)
        val width = max(area.right - left, conditionArea.width())
        val height = max(area.bottom - top, conditionArea.height())

        return Rect(
            left,
            top,
            left + width,
            top + height,
        )
    }

    private fun updateEditedCondition(closure: (oldValue: ImageCondition) -> ImageCondition?) {
        editionRepository.editionState.getEditedCondition<ImageCondition>()?.let { condition ->
            closure(condition)?.let { newValue ->
                editionRepository.updateEditedCondition(newValue)
            }
        }
    }

    private fun Context.getDetectionTypeState(@DetectionType type: Int, area: Rect) = DetectionTypeState(
        type = type,
        areaText = getString(R.string.field_select_detection_area_desc, area.left, area.top, area.right, area.bottom)
    )
}

/**
 * Average colour of the pixels that belong to this image, ARGB, alpha forced opaque.
 *
 * Mirrors what the detector does natively: pixels the image declares transparent are the ones behind the shape
 * rather than part of it, so they are left out -- unless so few pixels are left that the average would be noise,
 * in which case the whole rectangle is used, exactly as the matcher's own mask does.
 */
private fun Bitmap.averageOpaqueColor(): Int? {
    if (width <= 0 || height <= 0) return null

    val pixels = IntArray(width * height)
    getPixels(pixels, 0, width, 0, 0, width, height)

    var redSum = 0L
    var greenSum = 0L
    var blueSum = 0L
    var opaqueCount = 0

    pixels.forEach { pixel ->
        if (Color.alpha(pixel) < OPAQUE_ALPHA_THRESHOLD) return@forEach

        redSum += Color.red(pixel)
        greenSum += Color.green(pixel)
        blueSum += Color.blue(pixel)
        opaqueCount++
    }

    if (opaqueCount < MIN_OPAQUE_PIXELS) {
        // Nothing substantial declared itself part of the shape. Averaging a handful of pixels says
        // nothing, so fall back to the whole rectangle rather than show a colour read off noise.
        opaqueCount = pixels.size
        redSum = 0L; greenSum = 0L; blueSum = 0L
        pixels.forEach { pixel ->
            redSum += Color.red(pixel)
            greenSum += Color.green(pixel)
            blueSum += Color.blue(pixel)
        }
    }

    if (opaqueCount == 0) return null

    return Color.rgb(
        (redSum / opaqueCount).toInt(),
        (greenSum / opaqueCount).toInt(),
        (blueSum / opaqueCount).toInt(),
    )
}

data class DetectionTypeState(
    @param:DetectionType val type: Int,
    val areaText: String,
)

/** The maximum threshold value selectable by the user. */
const val MAX_THRESHOLD = 20f

/**
 * Colour gap the gate starts on, in levels.
 *
 * Sits just above the gap the matcher already refuses on a flat channel, so a condition that turns the gate on
 * without touching the slider is held to something at least as strict as what it was getting before.
 */
const val DEFAULT_COLOR_TOLERANCE = 24
/** Tightest gap worth offering. Below this, screen compression and anti-aliasing alone can fail a real match. */
const val MIN_COLOR_TOLERANCE = 4
/** Loosest gap worth offering. Past this the gate stops separating anything a user would call two colours. */
const val MAX_COLOR_TOLERANCE = 96f

/** Alpha at and above which a pixel counts as part of the condition. Same cut the native mask uses. */
private const val OPAQUE_ALPHA_THRESHOLD = 127
/** Fewer opaque pixels than this describe no shape, and the native side drops the mask too. */
private const val MIN_OPAQUE_PIXELS = 16
/*
 * Copyright (C) 2025 Kevin Buzeau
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
package com.buzbuz.smartautoclicker.core.common.overlays.menu.implementation

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup

import com.buzbuz.smartautoclicker.core.common.overlays.R
import com.buzbuz.smartautoclicker.core.common.overlays.databinding.OverlayZoneSelectionMenuBinding
import com.buzbuz.smartautoclicker.core.common.overlays.databinding.OverlayZoneSelectionViewBinding
import com.buzbuz.smartautoclicker.core.common.overlays.menu.OverlayMenu
import com.buzbuz.smartautoclicker.core.ui.utils.AutoHideAnimationController
import com.buzbuz.smartautoclicker.core.ui.views.zoneselector.ZoneDrawingMode
import com.buzbuz.smartautoclicker.core.ui.views.zoneselector.ZoneResult
import com.buzbuz.smartautoclicker.core.ui.views.zoneselector.ZoneSelectorView

class ZoneSelectorMenu(
    private val initialZone: ZoneResult? = null,
    private val onConfirm: (ZoneResult) -> Unit,
    private val onDismiss: (() -> Unit)? = null,
) : OverlayMenu() {

    private lateinit var menuBinding: OverlayZoneSelectionMenuBinding
    private lateinit var viewBinding: OverlayZoneSelectionViewBinding
    private lateinit var zoneSelectorView: ZoneSelectorView
    private lateinit var instructionsAnimationController: AutoHideAnimationController

    private var currentMode: ZoneDrawingMode = initialZone?.mode ?: ZoneDrawingMode.RECTANGLE
    private var currentResult: ZoneResult? = initialZone

    override fun onCreateMenu(layoutInflater: LayoutInflater): ViewGroup {
        menuBinding = OverlayZoneSelectionMenuBinding.inflate(layoutInflater)
        viewBinding = OverlayZoneSelectionViewBinding.inflate(layoutInflater)

        instructionsAnimationController = AutoHideAnimationController().apply {
            attachToView(
                viewBinding.layoutInstructions,
                AutoHideAnimationController.ScreenSide.TOP,
            )
        }

        return menuBinding.root
    }

    override fun onCreateOverlayView(): View {
        zoneSelectorView = ZoneSelectorView(context).apply {
            mode = currentMode
            onZoneChanged = { result ->
                currentResult = result
                updateConfirmState()
            }
        }

        viewBinding.zoneSelectorContainer.addView(
            zoneSelectorView,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        return viewBinding.root
    }

    override fun onStart() {
        super.onStart()

        initialZone?.let { zone ->
            zoneSelectorView.setExistingZone(zone)
            currentResult = zone
        }

        updateModeButtons()
        updateConfirmState()
        updateInstructionText()
        instructionsAnimationController.showOrResetTimer()
    }

    override fun onScreenOverlayVisibilityChanged(isVisible: Boolean) {
        if (isVisible) instructionsAnimationController.showOrResetTimer()
    }

    override fun onMenuItemClicked(viewId: Int) {
        when (viewId) {
            R.id.btn_mode_rect -> switchMode(ZoneDrawingMode.RECTANGLE)
            R.id.btn_mode_ellipse -> switchMode(ZoneDrawingMode.ELLIPSE)
            R.id.btn_mode_freeform -> switchMode(ZoneDrawingMode.FREEFORM)
            R.id.btn_clear -> {
                zoneSelectorView.resetDrawing()
                currentResult = null
                updateConfirmState()
            }
            R.id.btn_confirm -> {
                currentResult?.let { result ->
                    back()
                    onConfirm(result)
                }
            }
            R.id.btn_cancel -> {
                back()
                onDismiss?.invoke()
            }
        }
    }

    private fun switchMode(mode: ZoneDrawingMode) {
        currentMode = mode
        zoneSelectorView.mode = mode
        currentResult = null
        updateModeButtons()
        updateConfirmState()
        updateInstructionText()
        instructionsAnimationController.showOrResetTimer()
    }

    private fun updateModeButtons() {
        setMenuItemViewEnabled(menuBinding.btnModeRect, enabled = currentMode == ZoneDrawingMode.RECTANGLE, clickable = true)
        setMenuItemViewEnabled(menuBinding.btnModeEllipse, enabled = currentMode == ZoneDrawingMode.ELLIPSE, clickable = true)
        setMenuItemViewEnabled(menuBinding.btnModeFreeform, enabled = currentMode == ZoneDrawingMode.FREEFORM, clickable = true)
    }

    private fun updateConfirmState() {
        setMenuItemViewEnabled(
            menuBinding.btnConfirm,
            enabled = currentResult != null,
            clickable = currentResult != null,
        )
    }

    private fun updateInstructionText() {
        val textRes = when (currentMode) {
            ZoneDrawingMode.RECTANGLE -> R.string.toast_configure_zone_rect
            ZoneDrawingMode.ELLIPSE -> R.string.toast_configure_zone_ellipse
            ZoneDrawingMode.FREEFORM -> R.string.toast_configure_zone_freeform
        }
        viewBinding.textInstructions.setText(textRes)
    }
}

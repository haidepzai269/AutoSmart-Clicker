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
package com.buzbuz.smartautoclicker.core.processing.data

import android.content.Context
import android.content.Intent
import android.media.Image
import android.media.projection.MediaProjectionManager
import android.util.Log

import com.buzbuz.smartautoclicker.core.base.data.AppComponentsProvider
import com.buzbuz.smartautoclicker.core.base.di.Dispatcher
import com.buzbuz.smartautoclicker.core.base.di.HiltCoroutineDispatchers.IO
import com.buzbuz.smartautoclicker.core.bitmaps.BitmapRepository
import com.buzbuz.smartautoclicker.core.common.actions.AndroidActionExecutor
import com.buzbuz.smartautoclicker.core.common.actions.degradation.DegradationReporter
import com.buzbuz.smartautoclicker.core.display.recorder.DisplayRecorder
import com.buzbuz.smartautoclicker.core.detection.ImageDetector
import com.buzbuz.smartautoclicker.core.detection.NativeDetector
import com.buzbuz.smartautoclicker.core.display.config.DisplayConfigManager
import com.buzbuz.smartautoclicker.core.domain.model.event.ImageEvent
import com.buzbuz.smartautoclicker.core.domain.model.event.TriggerEvent
import com.buzbuz.smartautoclicker.core.domain.model.scenario.Scenario
import com.buzbuz.smartautoclicker.core.processing.data.processor.ScenarioProcessor
import com.buzbuz.smartautoclicker.core.processing.data.scaling.ScalingManager
import com.buzbuz.smartautoclicker.core.settings.SettingsRepository
import com.buzbuz.smartautoclicker.core.processing.domain.SmartProcessingListener

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.system.measureNanoTime

/**
 * Detects [ImageEvent] conditions on a display and execute its actions.
 *
 * In order to detect, you must start recording the screen to get images to detect on, this can be done by calling
 * [startScreenRecord]. Or, you can start the detection of a list of [ImageEvent] by using [startDetection].
 * The states of the recording and the detection are available in [state].
 * Once you no longer needs to capture or detect, call [stopDetection] or [stopScreenRecord] to release all processing resources.
 */
@Singleton
class DetectorEngine @Inject constructor(
    @param:Dispatcher(IO) private val ioDispatcher: CoroutineDispatcher,
    private val displayConfigManager: DisplayConfigManager,
    private val bitmapRepository: BitmapRepository,
    private val scalingManager: ScalingManager,
    private val displayRecorder: DisplayRecorder,
    private val actionExecutor: AndroidActionExecutor,
    private val settingsRepository: SettingsRepository,
    private val degradationReporter: DegradationReporter,
    private val appComponentsProvider: AppComponentsProvider,
    private val debuggingListener: SmartProcessingListener,
) {

    /** Process the events conditions to detect them on the screen. */
    private var scenarioProcessor: ScenarioProcessor? = null
    /** Detect the condition images on the screen image. */
    private var imageDetector: ImageDetector? = null

    /** Coroutine scope for the image processing. */
    private var processingScope: CoroutineScope? = null
    /** Coroutine job for the image currently processed. */
    private var processingJob: Job? = null
    /** Coroutine job for the cleaning of the detection once stopped. */
    private var processingShutdownJob: Job? = null

    private val screenOrientationListener: (Context) -> Unit = { onScreenOrientationChanged() }

    /** Backing property for [state].*/
    private val _state = MutableStateFlow(DetectorState.CREATED)
    /** Current state of the detector. */
    internal val state: StateFlow<DetectorState> = _state

    /**
     * Start the screen detection.
     *
     * This requires the media projection permission code and its data intent, they both can be retrieved using the
     * results of the activity intent provided by [MediaProjectionManager.createScreenCaptureIntent] (this Intent shows
     * the dialog warning about screen recording privacy). Any attempt to call this method without the correct screen
     * capture intent result will lead to a crash.
     *
     * Once started, you can use [startDetection]. Once you are done, call [stopScreenRecord].
     *
     * @param resultCode the result code provided by the screen capture intent activity result callback
     * [android.app.Activity.onActivityResult]
     * @param data the data intent provided by the screen capture intent activity result callback
     * [android.app.Activity.onActivityResult]
     * @param onRecordingStopped called when the screen recording is no longer running and a new request for media
     * projection should be done.
     */
    internal fun startScreenRecord(
        resultCode: Int,
        data: Intent,
        onRecordingStopped: (() -> Unit)?,
    ) {
        if (_state.value != DetectorState.CREATED) {
            Log.w(TAG, "startScreenRecord: Screen record is already started")
            return
        }

        val displaySize = displayConfigManager.displayConfig.sizePx
        if (displaySize.x <= 0 || displaySize.y <= 0) {
            Log.w(TAG, "startScreenRecord: Invalid display size $displaySize")
            return
        }

        _state.value = DetectorState.TRANSITIONING

        Log.i(TAG, "startScreenRecord")

        processingScope = CoroutineScope(ioDispatcher)

        displayConfigManager.addOrientationListener(screenOrientationListener)

        processingScope?.launch {
            displayRecorder.apply {
                startProjection(resultCode, data) {
                    Log.w(TAG, "projection lost")
                    this@DetectorEngine.stopScreenRecord()
                    onRecordingStopped?.invoke()
                }
                startScreenRecord(displaySize)
            }

            _state.emit(DetectorState.RECORDING)
        }
    }

    /**
     * Start the screen detection.
     *
     * After calling this method, all [Image] displayed on the screen will be checked for the provided clicks conditions
     * fulfillment. For each image, the first event in the list that is detected will be notified through the provided
     * callback.
     * [state] should be RECORDING to capture. Detection can be stopped with [stopDetection] or [stopScreenRecord].
     */
    internal fun startDetection(
        context: Context,
        scenario: Scenario,
        imageEvents: List<ImageEvent>,
        triggerEvents: List<TriggerEvent>,
        liveDebugging: Boolean,
        generateReport: Boolean,
    ) {
        if (_state.value != DetectorState.RECORDING) {
            Log.w(TAG, "startDetection: Screen record is not started.")
            return
        }

        val detector = NativeDetector.newInstance()
        if (detector == null) {
            Log.e(TAG, "startDetection: native library not found.")
            _state.value = DetectorState.ERROR_NATIVE_DETECTOR_LIB_NOT_FOUND
            return
        }

        /*
         * Owned before the job starts. Creating it here but adopting it inside the
         * coroutine leaves a window over two suspending calls where a cancellation
         * drops the only reference to a native allocation nothing will ever free --
         * and cancelling a start that has not got that far is exactly what launching
         * a new job does.
         */
        imageDetector = detector

        val scope = processingScope
        if (scope == null) {
            Log.e(TAG, "startDetection: no processing scope")
            imageDetector = null
            detector.close()
            return
        }

        _state.value = DetectorState.TRANSITIONING

        Log.i(TAG, "startDetection")

        scope.launchProcessingJob {
            // Clear image cache and compute scaling info for detection
            bitmapRepository.clearCache()


            // Set the display projection to the scaled size
            displayRecorder.resizeDisplay(
                displaySize = scalingManager.startScaling(
                    quality = scenario.detectionQuality.toDouble(),
                    screenEvents = imageEvents,
                )
            )

            // Setup native detector
            detector.init()

            // Setup listeners if needed
            if (liveDebugging || generateReport) {
                debuggingListener.onSessionStarted(
                    scenario = scenario,
                    imageEvents = imageEvents,
                    triggerEvents = triggerEvents,
                    generateLiveEvents = liveDebugging,
                )
            }

            // Instantiate the processor and initialize its detection state.
            scenarioProcessor = ScenarioProcessor(
                processingTag = appComponentsProvider.originalAppId,
                imageDetector = detector,
                scalingManager = scalingManager,
                randomize = scenario.randomize,
                imageEvents = imageEvents,
                triggerEvents = triggerEvents,
                bitmapSupplier = bitmapRepository::getImageConditionBitmap,
                androidExecutor = actionExecutor,
                unblockWorkaroundEnabled = settingsRepository.isInputBlockWorkaroundEnabled(),
                degradationReporter = degradationReporter,
                onStopRequested = { stopDetection() },
                progressListener  = if (liveDebugging || generateReport) debuggingListener else null,
                generateLiveEvents = liveDebugging,
            )
            scenarioProcessor?.onScenarioStart(context)

            processScreenImages()
        }
    }

    /**
     * Called when the orientation of the screen changes.
     * As we now have different screen metrics, we need to stop and start the virtual display with the correct one.
     */
    private fun onScreenOrientationChanged() {
        if (_state.value != DetectorState.DETECTING && _state.value != DetectorState.RECORDING) return

        Log.d(TAG, "onOrientationChanged")

        processingScope?.launch {
            if (_state.value == DetectorState.DETECTING) {
                processingJob?.cancelAndJoin()
                debuggingListener.onEventsProcessingCancelled()
            }


            displayRecorder.resizeDisplay(
                displaySize = scalingManager.refreshScaling(),
            )

            if (_state.value == DetectorState.DETECTING) {
                processingScope?.launchProcessingJob {
                    processScreenImages()
                }
            }
        }
    }

    /**
     * Stop the screen detection started with [startDetection].
     *
     * After a call to this method, the events provided in the start method will no longer be checked on the current
     * image. Note that this will not stop the screen recording, you should still call [stopScreenRecord] to completely
     * release the [DetectorEngine] resources.
     */
    internal fun stopDetection() {
        if (_state.value != DetectorState.DETECTING) {
            Log.w(TAG, "stopDetection: detection is not started.")
            return
        }
        _state.value = DetectorState.TRANSITIONING

        processingShutdownJob = processingScope?.launch {
            Log.i(TAG, "stopDetection")

            /*
             * Both waits below join coroutines that may be injecting, and an injection
             * can be parked on a pipe read that ignores the cancellation they were just
             * handed. Joining one of those never returns, and the state stays
             * TRANSITIONING for good: the user presses stop and nothing happens.
             *
             * So each join gets a deadline, and missing it escalates. Aborting the
             * injection path closes the pipe, which is what actually ends the read, and
             * the join that follows then completes. Costly enough to be a last resort
             * -- the daemon has to be started again -- and still far cheaper than a
             * scenario nobody can stop.
             */
            joinOrAbort("the processing loop") { processingJob?.cancelAndJoin() }
            processingJob = null

            // Before closing the detector, not after: cancelling the processing job
            // stops the ordered loop but not the background lanes, which live in a
            // scope of their own and keep injecting until told otherwise.
            joinOrAbort("the background lanes") { scenarioProcessor?.onScenarioEnd() }
            scenarioProcessor = null

            imageDetector?.close()
            imageDetector = null
            debuggingListener.onSessionEnded()

            scalingManager.stopScaling()
            displayRecorder.resizeDisplay(displayConfigManager.displayConfig.sizePx)

            _state.emit(DetectorState.RECORDING)
            processingShutdownJob = null
        }
    }

    /**
     * Run one step of the shutdown, and if it does not finish in time, take away the
     * thing it is most likely waiting on and run it again.
     *
     * The timeout is what makes this work: [withTimeoutOrNull] cannot end the
     * injection itself, but it can end *this* coroutine's wait on it, which is enough
     * to reach the abort. The second attempt then joins a coroutine whose pipe has
     * been closed underneath it, so it returns.
     */
    private suspend fun joinOrAbort(what: String, step: suspend () -> Unit) {
        if (withTimeoutOrNull(SHUTDOWN_STEP_TIMEOUT_MS) { step() } != null) return

        Log.w(TAG, "Stopping $what took more than $SHUTDOWN_STEP_TIMEOUT_MS ms, aborting the injection path")
        actionExecutor.abortPendingInjection()

        if (withTimeoutOrNull(SHUTDOWN_STEP_TIMEOUT_MS) { step() } == null) {
            // Nothing else to take away: carrying on leaks whatever is stuck, while
            // stopping here would leave the user with a scenario that never ends.
            Log.e(TAG, "Stopping $what did not finish even after the abort, moving on without it")
        }
    }

    /**
     * Stop the screen recording and the detection, if any.
     *
     * First, calls [stopDetection] if the detection was active. Then, stop the screen recording and release any related
     * resources.
     */
    internal fun stopScreenRecord() {
        when (_state.value) {
            DetectorState.DETECTING -> {
                stopDetection()
                stopRecording()
            }

            DetectorState.RECORDING -> stopRecording()

            /*
             * A stop landing mid start used to match neither branch and do nothing at all.
             *
             * Starting is not instant: the state sits here while the bitmap cache is cleared, the scaling is set up,
             * the display is resized and the native detector is built, which on a large scenario is hundreds of
             * milliseconds. A user pressing Play then Stop inside that window had the stop discarded -- and since
             * the caller had already closed the overlays and dropped the notification, the scenario then started
             * clicking with no menu, no notification, and no way left to reach it.
             */
            DetectorState.TRANSITIONING -> {
                Log.w(TAG, "Stop requested while starting up, tearing down what is already running")
                stopDetection()
                stopRecording()
            }

            else -> Unit
        }
    }

    private fun stopRecording() {
        Log.i(TAG, "stopScreenRecord")
        _state.value = DetectorState.TRANSITIONING

        processingScope?.launch {
            processingShutdownJob?.join()

            displayConfigManager.removeOrientationListener(screenOrientationListener)
            displayRecorder.stopProjection()

            /*
             * A last resort, because stopDetection returns early unless the state is
             * DETECTING: a start interrupted while still transitioning leaves a
             * detector nothing else will ever close, and each one holds the scaled
             * screen and every condition it had loaded.
             */
            imageDetector?.let { detector ->
                Log.w(TAG, "Releasing a detector left behind by an interrupted start")
                detector.close()
                imageDetector = null
            }
            _state.emit(DetectorState.CREATED)

            processingScope?.cancel()
            processingScope = null
        }
    }

    /** Clear this engine. It can't be used after this call. */
    internal fun clear() {
        if (_state.value != DetectorState.CREATED) {
            Log.w(TAG, "Clearing the detector but it was still started.")
            stopScreenRecord()
        }

        Log.i(TAG, "clear")

        _state.value != DetectorState.DESTROYED
    }

    /** Process the latest images provided by the [DisplayRecorder]. */
    private suspend fun processScreenImages() {
        _state.emit(DetectorState.DETECTING)

        var processingDurationNs: Long

        // This coroutine's own state, not the shared field: a loop that reads the
        // field sees whichever job started last, so an orphaned one would find the
        // new job active and never stop.
        ProcessingMetrics.reset()

        while (currentCoroutineContext().isActive) {
            displayRecorder.acquireLatestBitmap()?.let { screenFrame ->
                val frameWasFresh = displayRecorder.lastBitmapWasFresh
                ProcessingMetrics.onFrameAcquired(System.nanoTime())
                processingDurationNs = measureNanoTime {
                    scenarioProcessor?.process(screenFrame)
                }
                ProcessingMetrics.onPass(frameWasFresh, processingDurationNs)

                // Avoid looping infinitely to quickly for nothing.
                if (processingDurationNs < MIN_PROCESSING_DURATION_NS) {
                    delay(max(1, (MIN_PROCESSING_DURATION_NS - processingDurationNs) / 1000000))
                }

            } ?: delay(NO_IMAGE_DELAY_MS)
        }
    }

    /**
     * Creates a new job executing the provided job automatically once the job is effectively created.
     * This allows to check the job state correctly within the [block], even quickly after its start, as the [launch]
     * method with the [CoroutineStart.DEFAULT] starts the coroutine execution before returning the resulting [Job].
     *
     * The job will be affected to the [processingJob] variable.
     *
     * @param block the coroutine code which will be invoked in the context of the provided scope.
     */
    private fun CoroutineScope.launchProcessingJob(block: suspend CoroutineScope.() -> Unit) {
        /*
         * Cancelled before being replaced. Overwriting the field on its own orphans
         * the previous loop: nothing holds a reference to cancel it any more, and it
         * keeps running against the detector the next stop is about to close, which
         * then reports an empty screen for every condition. Two loops also mean twice
         * the screen matching, which on a shared device is enough to take whatever
         * else is running down with it.
         */
        processingJob?.cancel()

        processingJob = launch(
            start = CoroutineStart.LAZY,
            block = block,
        )
        processingJob?.start()
    }
}

/** The different states of the [DetectorEngine]. */
internal enum class DetectorState {
    /** The engine is created and ready to be used. */
    CREATED,
    /**
     * The engine is transitioning between two states.
     * During this state, all call to the engine will be ignored.
     */
    TRANSITIONING,
    /** The screen is being recorded. */
    RECORDING,
    /** The screen is being recorded and the detection is running. */
    DETECTING,
    /** The engine is destroyed and can no longer be used. */
    DESTROYED,
    /** The native lib can't be loaded and the detection can't be used. */
    ERROR_NATIVE_DETECTOR_LIB_NOT_FOUND,
}

/**
 * Waiting delay after getting a null image.
 * This is to avoid spamming when there is no image.
 */
private const val NO_IMAGE_DELAY_MS = 20L

private const val MIN_PROCESSING_DURATION_NS = 1000000L

/**
 * How long one step of the shutdown may take before its wait is given up on.
 *
 * Longer than the gesture the loop can legitimately be finishing, so a normal stop
 * never pays the price of the escalation; short enough that a stop button which is
 * not working still feels like a stop button that is slow.
 */
private const val SHUTDOWN_STEP_TIMEOUT_MS = 4_000L

/** Tag for logs. */
private const val TAG = "DetectorEngine"
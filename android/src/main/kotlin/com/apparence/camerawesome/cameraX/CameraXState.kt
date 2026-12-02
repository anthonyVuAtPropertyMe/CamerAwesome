package com.apparence.camerawesome.cameraX

import android.annotation.SuppressLint
import android.app.Activity
import android.hardware.camera2.CameraCharacteristics
import android.os.Build
import android.util.Log
import android.util.Rational
import android.util.Size
import android.view.Surface
import androidx.camera.camera2.internal.compat.CameraCharacteristicsCompat
import androidx.camera.camera2.internal.compat.quirk.CamcorderProfileResolutionQuirk
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.core.*
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.*
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.apparence.camerawesome.CamerawesomePlugin
import com.apparence.camerawesome.models.FlashMode
import com.apparence.camerawesome.sensors.SensorOrientation
import com.apparence.camerawesome.utils.isMultiCamSupported
import io.flutter.plugin.common.EventChannel
import io.flutter.view.TextureRegistry
import java.util.concurrent.Executor

/// Hold the settings of the camera and use cases in this class and
/// call updateLifecycle() to refresh the state
data class CameraXState(
    private var cameraProvider: ProcessCameraProvider,
    val textureEntries: Map<String, TextureRegistry.SurfaceTextureEntry>,
//    var cameraSelector: CameraSelector,
    var sensors: List<PigeonSensor>,
    var imageCaptures: MutableList<ImageCapture> = mutableListOf(),
    var videoCaptures: MutableMap<PigeonSensor, VideoCapture<Recorder>> = mutableMapOf(),
    var previews: MutableList<Preview>? = null,
    var concurrentCamera: ConcurrentCamera? = null,
    var previewCamera: Camera? = null,
    private var currentCaptureMode: CaptureModes,
    var enableAudioRecording: Boolean = true,
    var recordings: MutableList<Recording>? = null,
    var enableImageStream: Boolean = false,
    var photoSize: Size? = null,
    var previewSize: Size? = null,
    var aspectRatio: Int? = null,
    // Rational is used only in ratio 1:1
    var rational: Rational = Rational(3, 4),
    var flashMode: FlashMode = FlashMode.NONE,
    val onStreamReady: (state: CameraXState) -> Unit,
    var mirrorFrontCamera: Boolean = false,
    val videoRecordingQuality: VideoRecordingQuality?,
    val videoOptions: AndroidVideoOptions?,
) : EventChannel.StreamHandler, SensorOrientation {

    var imageAnalysisBuilder: ImageAnalysisBuilder? = null
    private var imageAnalysis: ImageAnalysis? = null

    // Photo capture options, CameraX's own defaults until setPhotoCaptureOptions is called.
    private var photoCaptureMode: Int = ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
    private var jpegQuality: Int? = null
    private var photoMaxSize: Size? = null

    private val mainCameraInfos: CameraInfo
        @SuppressLint("RestrictedApi") get() {
            if (previewCamera == null && concurrentCamera == null) {
                throw Exception("Trying to access main camera infos before setting the preview")
            }
            return previewCamera?.cameraInfo ?: concurrentCamera?.cameras?.first()?.cameraInfo!!
        }

    private val mainCameraControl: CameraControl
        @SuppressLint("RestrictedApi") get() {
            if (previewCamera == null && concurrentCamera == null) {
                throw Exception("Trying to access main camera control before setting the preview")
            }
            return previewCamera?.cameraControl
                ?: concurrentCamera?.cameras?.first()?.cameraControl!!
        }

    val maxZoomRatio: Double
        @SuppressLint("RestrictedApi") get() = mainCameraInfos.zoomState.value!!.maxZoomRatio.toDouble()


    val minZoomRatio: Double
        get() = mainCameraInfos.zoomState.value!!.minZoomRatio.toDouble()


    val portrait: Boolean
        get() = mainCameraInfos.sensorRotationDegrees % 180 == 0

    fun executor(activity: Activity): Executor {
        return ContextCompat.getMainExecutor(activity)
    }

    @SuppressLint("RestrictedApi", "UnsafeOptInUsageError")
    fun updateLifecycle(activity: Activity) {
        previews = mutableListOf()
        imageCaptures.clear()
        videoCaptures.clear()
        val resolutionSelector = getResolutionSelector(aspectRatio ?: AspectRatio.RATIO_4_3)
        if (cameraProvider.isMultiCamSupported() && sensors.size > 1) {
            val singleCameraConfigs = mutableListOf<ConcurrentCamera.SingleCameraConfig>()
            var isFirst = true
            for ((index, sensor) in sensors.withIndex()) {
                val useCaseGroupBuilder = UseCaseGroup.Builder()

                val cameraSelector =
                    if (isFirst) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
                // TODO Find cameraSelectors based on the sensor and the cameraProvider.availableConcurrentCameraInfos
//                val cameraSelector = CameraSelector.Builder()
//                    .requireLensFacing(if (sensor.position == PigeonSensorPosition.FRONT) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK)
//                    .addCameraFilter(CameraFilter { cameraInfos ->
//                        val list = mutableListOf<CameraInfo>()
//                        cameraInfos.forEach { cameraInfo ->
//                            Camera2CameraInfo.from(cameraInfo).let {
//                                if (it.getPigeonPosition() == sensor.position && (it.getSensorType() == sensor.type || it.getSensorType() == PigeonSensorType.UNKNOWN)) {
//                                    list.add(cameraInfo)
//                                }
//                            }
//                        }
//                        if (list.isEmpty()) {
//                            // If no camera found, only filter based on the sensor position and ignore sensor type
//                            cameraInfos.forEach { cameraInfo ->
//                                Camera2CameraInfo.from(cameraInfo).let {
//                                    if (it.getPigeonPosition() == sensor.position) {
//                                        list.add(cameraInfo)
//                                    }
//                                }
//                            }
//                        }
//                        return@CameraFilter list
//                    })
//                    .build()


                val preview = if (aspectRatio != null) {
                    Preview.Builder().setTargetAspectRatio(aspectRatio!!)
                        .build()
                } else {
                    Preview.Builder().build()
                }

                useCaseGroupBuilder.addUseCase(preview)
                previews!!.add(preview)

                if (currentCaptureMode == CaptureModes.PHOTO) {
                    val imageCapture = ImageCapture.Builder()
                        .apply {
                            applyPhotoCaptureOptions()

                            setFlashMode(
                                if (isFirst) when (flashMode) {
                                    FlashMode.ALWAYS, FlashMode.ON -> ImageCapture.FLASH_MODE_ON
                                    FlashMode.AUTO -> ImageCapture.FLASH_MODE_AUTO
                                    else -> ImageCapture.FLASH_MODE_OFF
                                }
                                else ImageCapture.FLASH_MODE_OFF
                            )
                        }.build()
                    useCaseGroupBuilder.addUseCase(imageCapture)
                    imageCaptures.add(imageCapture)
                } else {
                    val videoCapture = buildVideoCapture(videoOptions)
                    useCaseGroupBuilder.addUseCase(videoCapture)
                    videoCaptures[sensor] = videoCapture
                }
                if (isFirst && enableImageStream && imageAnalysisBuilder != null) {
                    imageAnalysis = imageAnalysisBuilder!!.build()
                    useCaseGroupBuilder.addUseCase(imageAnalysis!!)
                } else {
                    imageAnalysis = null
                }

                isFirst = false
                useCaseGroupBuilder.setViewPort(
                    ViewPort.Builder(rational, Surface.ROTATION_0).build()
                )
                singleCameraConfigs.add(
                    ConcurrentCamera.SingleCameraConfig(
                        cameraSelector,
                        useCaseGroupBuilder.build(), activity as LifecycleOwner,
                    )
                )
            }

            cameraProvider.unbindAll()
            previewCamera = null
            concurrentCamera = cameraProvider.bindToLifecycle(
                singleCameraConfigs
            )
            // Only set flash to the main camera (the first one)
            concurrentCamera!!.cameras.first().cameraControl.enableTorch(flashMode == FlashMode.ALWAYS)
        } else {
            val useCaseGroupBuilder = UseCaseGroup.Builder()
            // Handle single camera
            val cameraSelector = selectorFor(sensors.first())
            val physicalId = sensors.first().deviceId?.let { CameraDeviceId.parse(it).physicalId }
            // Preview
            if (currentCaptureMode != CaptureModes.ANALYSIS_ONLY) {
                previews!!.add(
                    if (aspectRatio != null) {
                        Preview.Builder()
                            .setResolutionSelector(resolutionSelector)
                            .onPhysicalCamera(physicalId)
                            .build()
                    } else {
                        Preview.Builder().onPhysicalCamera(physicalId).build()
                    }
                )

                previews!!.first().setSurfaceProvider(
                    surfaceProvider(executor(activity), sensors.first().deviceId ?: "0")
                )
                useCaseGroupBuilder.addUseCase(previews!!.first())
            }

            if (currentCaptureMode == CaptureModes.PHOTO) {
                val imageCapture = ImageCapture.Builder()
                    .apply {
                        applyPhotoCaptureOptions()
                        setFlashMode(
                            when (flashMode) {
                                FlashMode.ALWAYS, FlashMode.ON -> ImageCapture.FLASH_MODE_ON
                                FlashMode.AUTO -> ImageCapture.FLASH_MODE_AUTO
                                else -> ImageCapture.FLASH_MODE_OFF
                            }
                        )
                    }.onPhysicalCamera(physicalId).build()
                useCaseGroupBuilder.addUseCase(imageCapture)
                imageCaptures.add(imageCapture)
            } else if (currentCaptureMode == CaptureModes.VIDEO) {
                val videoCapture = buildVideoCapture(videoOptions, physicalId)
                useCaseGroupBuilder.addUseCase(videoCapture)
                videoCaptures[sensors.first()] = videoCapture
            }


            val addAnalysisUseCase = enableImageStream && imageAnalysisBuilder != null
            val cameraLevel = CameraCapabilities.getCameraLevel(
                cameraSelector, cameraProvider
            )
            cameraProvider.unbindAll()
            if (addAnalysisUseCase) {
                if (currentCaptureMode == CaptureModes.VIDEO && cameraLevel < CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3) {
                    Log.w(
                        CamerawesomePlugin.TAG,
                        "Trying to bind too many use cases for this device (level $cameraLevel), ignoring image analysis"
                    )
                } else {
                    imageAnalysis = imageAnalysisBuilder!!.build(physicalId)
                    useCaseGroupBuilder.addUseCase(imageAnalysis!!)

                }
            } else {
                imageAnalysis = null
            }
            // TODO Orientation might be wrong, to be verified
            useCaseGroupBuilder.setViewPort(ViewPort.Builder(rational, Surface.ROTATION_0).build())
                .build()

            concurrentCamera = null
            previewCamera = cameraProvider.bindToLifecycle(
                activity as LifecycleOwner,
                cameraSelector,
                useCaseGroupBuilder.build(),
            )
            previewCamera!!.cameraControl.enableTorch(flashMode == FlashMode.ALWAYS)
        }
    }

    /** Streams this use case from [physicalId], a physical camera of the bound logical one. */
    @SuppressLint("UnsafeOptInUsageError")
    private fun <B : ExtendableBuilder<*>> B.onPhysicalCamera(physicalId: String?): B {
        if (physicalId != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Camera2Interop.Extender(this).setPhysicalCameraId(physicalId)
        }
        return this
    }

    /**
     * The camera [sensor] asks for: the one whose Camera2 id is its deviceId when that camera exists
     * on the sensor's side, otherwise the camera of that side closest to a 1.0 intrinsic zoom ratio
     * (the wide camera, which CameraX's default selector does not always return).
     */
    @SuppressLint("RestrictedApi", "UnsafeOptInUsageError")
    private fun selectorFor(sensor: PigeonSensor): CameraSelector {
        val front = sensor.position == PigeonSensorPosition.FRONT
        val facing = if (front) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
        val cameras = cameraProvider.availableCameraInfos.filter { it.lensFacing == facing }
        val requestedId = sensor.deviceId?.let { CameraDeviceId.parse(it).logicalId }
        val camera = cameras.firstOrNull { Camera2CameraInfo.from(it).cameraId == requestedId }
            ?: cameras.minByOrNull { Math.abs(it.intrinsicZoomRatio - 1f) }
            ?: return if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        val id = Camera2CameraInfo.from(camera).cameraId
        return CameraSelector.Builder()
            .requireLensFacing(facing)
            .addCameraFilter { infos -> infos.filter { Camera2CameraInfo.from(it).cameraId == id } }
            .build()
    }

    /**
     * The cameras of one side as sensors, for getSensors. The uid is the Camera2 id (a telephoto
     * inside the logical wide camera gets "<logical id>:<physical id>", see [CameraDeviceId]) and the type
     * follows the intrinsic zoom ratio: the lowest ratio below 0.9 is the ultra-wide, the ratio
     * closest to 1.0 the wide, the lowest ratio above 1.1 the telephoto. The front side lists only
     * its wide camera.
     */
    @SuppressLint("RestrictedApi", "UnsafeOptInUsageError")
    fun sensorTypeDevices(front: Boolean): List<PigeonSensorTypeDevice> {
        val facing = if (front) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
        val cameras = cameraProvider.availableCameraInfos.filter { it.lensFacing == facing }
        fun device(info: CameraInfo, type: PigeonSensorType): PigeonSensorTypeDevice {
            val id = Camera2CameraInfo.from(info).cameraId
            return PigeonSensorTypeDevice(
                sensorType = type,
                name = "camera $id",
                // Android has no exposure ISO to report here.
                iso = 0.0,
                flashAvailable = info.hasFlashUnit(),
                uid = id,
                intrinsicZoomRatio = info.intrinsicZoomRatio.toDouble(),
            )
        }
        val wide = cameras.minByOrNull { Math.abs(it.intrinsicZoomRatio - 1f) } ?: return emptyList()
        if (front) {
            return listOf(device(wide, PigeonSensorType.WIDEANGLE))
        }
        val ultraWide = cameras.filter { it.intrinsicZoomRatio < 0.9f }.minByOrNull { it.intrinsicZoomRatio }
        val telephoto = cameras.filter { it.intrinsicZoomRatio > 1.1f }.minByOrNull { it.intrinsicZoomRatio }
        // Lenses a phone keeps inside its logical wide camera, for the types no camera of their own covers.
        val inner = physicalLenses(wide)
        val innerUltraWide = if (ultraWide == null) inner.filter { it.zoomRatio < 0.9 }.minByOrNull { it.zoomRatio } else null
        val innerTelephoto = if (telephoto == null) inner.filter { it.zoomRatio > 1.1 }.minByOrNull { it.zoomRatio } else null
        val wideId = Camera2CameraInfo.from(wide).cameraId
        fun inside(lens: PhysicalLens, type: PigeonSensorType) = PigeonSensorTypeDevice(
            sensorType = type,
            name = "camera $wideId (physical ${lens.id})",
            iso = 0.0,
            flashAvailable = wide.hasFlashUnit(),
            // The telephoto is bound on its own, as its physical camera: a phone's camera HAL may
            // keep a third-party app on a crop of the wide sensor however far it zooms.
            uid = if (type == PigeonSensorType.TELEPHOTO) CameraDeviceId(wideId, lens.id).toString() else wideId,
            intrinsicZoomRatio = lens.zoomRatio,
        )
        return listOfNotNull(
            ultraWide?.let { device(it, PigeonSensorType.ULTRAWIDEANGLE) }
                ?: innerUltraWide?.let { inside(it, PigeonSensorType.ULTRAWIDEANGLE) },
            device(wide, PigeonSensorType.WIDEANGLE),
            telephoto?.let { device(it, PigeonSensorType.TELEPHOTO) }
                ?: innerTelephoto?.let { inside(it, PigeonSensorType.TELEPHOTO) },
        )
    }

    /**
     * The lenses inside a logical multi-camera: each physical camera's id and its zoom ratio
     * relative to the logical camera's own lens, from focal length over sensor width. A phone
     * that keeps its ultra-wide or telephoto only inside the logical camera lists them here and
     * nowhere else. Crop and binning modes of a sensor are left out (see [distinctLenses]). Empty
     * below Android 9, when the camera has no physical cameras, or when a lens's characteristics
     * can't be read.
     */
    @SuppressLint("RestrictedApi", "UnsafeOptInUsageError")
    private fun physicalLenses(info: CameraInfo): List<PhysicalLens> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return emptyList()
        }
        return try {
            val camera2 = Camera2CameraInfo.from(info)
            fun focal(c: CameraCharacteristics) =
                c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
            fun opticalWidth(c: CameraCharacteristics): Double? {
                val focal = focal(c)
                val width = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.width
                return if (focal != null && width != null && width > 0f) (focal / width).toDouble() else null
            }
            val characteristics = camera2.cameraCharacteristicsMap
            val logical = characteristics[camera2.cameraId] ?: return emptyList()
            val reference = opticalWidth(logical) ?: return emptyList()
            val referenceFocal = focal(logical) ?: return emptyList()
            val lenses = logical.physicalCameraIds.mapNotNull { id ->
                val c = characteristics[id] ?: return@mapNotNull null
                val focal = focal(c) ?: return@mapNotNull null
                opticalWidth(c)?.let { PhysicalLens(id, focal, it / reference) }
            }
            distinctLenses(lenses, referenceFocal)
        } catch (e: Exception) {
            Log.w(CamerawesomePlugin.TAG, "Could not read the physical cameras: ${e.message}")
            emptyList()
        }
    }

    /// Capture priority, JPEG quality and requested photo size for the photos taken from now on.
    /// Call updateLifecycle() afterwards to apply them to a running camera.
    fun setPhotoCaptureOptions(options: PigeonPhotoCaptureOptions) {
        photoCaptureMode = if (options.priority == PigeonCapturePriority.QUALITY) {
            ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
        } else {
            ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
        }
        jpegQuality = options.quality?.toInt()?.coerceIn(1, 100)
        photoMaxSize = options.maxPhotoSize?.let { Size(it.width.toInt(), it.height.toInt()) }
    }

    /// Capture mode, JPEG quality and resolution selector of an ImageCapture. The selector is only
    /// set for a ratio other than 1:1 (as before) or when a photo size was requested.
    private fun ImageCapture.Builder.applyPhotoCaptureOptions() {
        setCaptureMode(photoCaptureMode)
        jpegQuality?.let { setJpegQuality(it) }
        val requestedSize = photoMaxSize
        if (requestedSize != null || rational.denominator != rational.numerator) {
            setResolutionSelector(
                getResolutionSelector(aspectRatio ?: AspectRatio.RATIO_4_3, requestedSize)
            )
        }
    }

    /// With a [requestedSize], CameraX takes the closest size at or above it, else the closest below.
    private fun getResolutionSelector(
        aspectRatio: Int,
        requestedSize: Size? = null
    ): ResolutionSelector {
        val resolutionStrategy = if (requestedSize != null) {
            ResolutionStrategy(
                requestedSize,
                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
            )
        } else when (aspectRatio) {
            AspectRatio.RATIO_16_9 -> ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY
            AspectRatio.RATIO_4_3 -> ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY
            else -> ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY
        }

        return ResolutionSelector.Builder()
            .setAspectRatioStrategy(
                when (aspectRatio) {
                    AspectRatio.RATIO_16_9 -> AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
                    AspectRatio.RATIO_4_3 -> AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
                    else -> AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
                }
            )
            .setResolutionStrategy(resolutionStrategy)
            .build()
    }

    private fun buildVideoCapture(
        videoOptions: AndroidVideoOptions?,
        physicalId: String? = null,
    ): VideoCapture<Recorder> {
        val recorderBuilder = Recorder.Builder()
        // Aspect ratio is handled by the setViewPort on the UseCaseGroup
        if (videoRecordingQuality != null) {
            val quality = when (videoRecordingQuality) {
                VideoRecordingQuality.LOWEST -> Quality.LOWEST
                VideoRecordingQuality.SD -> Quality.SD
                VideoRecordingQuality.HD -> Quality.HD
                VideoRecordingQuality.FHD -> Quality.FHD
                VideoRecordingQuality.UHD -> Quality.UHD
                else -> Quality.HIGHEST
            }
            recorderBuilder.setQualitySelector(
                QualitySelector.from(
                    quality,
                    if (videoOptions?.fallbackStrategy == QualityFallbackStrategy.LOWER) FallbackStrategy.lowerQualityOrHigherThan(
                        quality
                    )
                    else FallbackStrategy.higherQualityOrLowerThan(quality)
                )
            )
        }
        if (videoOptions?.bitrate != null) {
            recorderBuilder.setTargetVideoEncodingBitRate(videoOptions.bitrate.toInt())
        }
        val recorder = recorderBuilder.build()
        return VideoCapture.Builder<Recorder>(recorder)
            .setMirrorMode(if (mirrorFrontCamera) MirrorMode.MIRROR_MODE_ON_FRONT_ONLY else MirrorMode.MIRROR_MODE_OFF)
            .onPhysicalCamera(physicalId)
            .build()
    }

    @SuppressLint("RestrictedApi")
    private fun surfaceProvider(executor: Executor, cameraId: String): Preview.SurfaceProvider {
//        Log.d("SurfaceProviderCamX", "Creating surface provider for $cameraId")
        return Preview.SurfaceProvider { request: SurfaceRequest ->
            val resolution = request.resolution
            //Log.d("CameraX", "surfaceProvider -> Preview size: width=${resolution.width}, height=${resolution.height}")
            // A single camera session has one texture, created at setup under the sensor's deviceId
            // (or its index). Switching to a camera with another deviceId keeps drawing into it.
            val texture = (textureEntries[cameraId] ?: textureEntries.values.first()).surfaceTexture()
            texture.setDefaultBufferSize(resolution.width, resolution.height)
            val surface = Surface(texture)
            request.provideSurface(surface, executor) {
//                Log.d("CameraX", "Surface request result: ${it.resultCode}")
                surface.release()
            }
        }
    }

    fun setZoom(normalizedZoom: Float) {
        val clampedZoom = normalizedZoom.coerceIn(0f, 1f)
        val zoomState = mainCameraInfos.zoomState.value ?: return
        val minZoomRatio = zoomState.minZoomRatio
        val maxZoomRatio = zoomState.maxZoomRatio
        val targetZoomRatio = minZoomRatio + (maxZoomRatio - minZoomRatio) * clampedZoom
        mainCameraControl.setZoomRatio(targetZoomRatio)
    }

    fun startFocusAndMetering(autoFocusAction: FocusMeteringAction) {
        mainCameraControl.startFocusAndMetering(autoFocusAction)
    }

    fun setCaptureMode(captureMode: CaptureModes) {
        currentCaptureMode = captureMode
        when (currentCaptureMode) {
            CaptureModes.PHOTO -> {
                // Release video related stuff
                videoCaptures.clear()
                recordings?.forEach { it.close() }
                recordings = null

            }

            CaptureModes.VIDEO -> {
                // Release photo related stuff
                imageCaptures.clear()
            }

            else -> {
                // Preview and analysis only modes

                // Release video related stuff
                videoCaptures.clear()
                recordings?.forEach { it.close() }
                recordings = null

                // Release photo related stuff
                imageCaptures.clear()
            }
        }
    }

    @SuppressLint("RestrictedApi", "UnsafeOptInUsageError")
    fun previewSizes(): List<Size> {
        val characteristics = CameraCharacteristicsCompat.toCameraCharacteristicsCompat(
            Camera2CameraInfo.extractCameraCharacteristics(mainCameraInfos),
            Camera2CameraInfo.from(mainCameraInfos).cameraId
        )
        return CamcorderProfileResolutionQuirk(characteristics).supportedResolutions
    }

    fun qualityAvailableSizes(): List<String> {
        val supportedQualities = QualitySelector.getSupportedQualities(mainCameraInfos)
        return supportedQualities.map {
            when (it) {
                Quality.UHD -> {
                    "UHD"
                }

                Quality.HIGHEST -> {
                    "HIGHEST"
                }

                Quality.FHD -> {
                    "FHD"
                }

                Quality.HD -> {
                    "HD"
                }

                Quality.LOWEST -> {
                    "LOWEST"
                }

                Quality.SD -> {
                    "SD"
                }

                else -> {
                    "unknown"
                }
            }
        }
    }

    fun stop() {
        cameraProvider.unbindAll()
    }

    override fun onListen(arguments: Any?, events: EventChannel.EventSink?) {
        val previous = imageAnalysisBuilder?.previewStreamSink
        imageAnalysisBuilder?.previewStreamSink = events
        if (previous == null && events != null) {
            onStreamReady(this)
        }
    }

    override fun onCancel(arguments: Any?) {
        this.imageAnalysisBuilder?.previewStreamSink?.endOfStream()
        this.imageAnalysisBuilder?.previewStreamSink = null
    }

    override fun onOrientationChanged(orientation: Int) {
        imageAnalysis?.targetRotation = when (orientation) {
            in 225 until 315 -> {
                Surface.ROTATION_90
            }

            in 135 until 225 -> {
                Surface.ROTATION_180
            }

            in 45 until 135 -> {
                Surface.ROTATION_270
            }

            else -> {
                Surface.ROTATION_0
            }
        }
    }

    fun updateAspectRatio(newAspectRatio: String) {
        // In CameraX, aspect ratio is an Int. RATIO_4_3 = 0 (default), RATIO_16_9 = 1
        aspectRatio = if (newAspectRatio == "RATIO_16_9") 1 else 0
        rational = when (newAspectRatio) {
            "RATIO_16_9" -> Rational(9, 16)
            "RATIO_1_1" -> Rational(1, 1)
            else -> Rational(3, 4)
        }
    }
}

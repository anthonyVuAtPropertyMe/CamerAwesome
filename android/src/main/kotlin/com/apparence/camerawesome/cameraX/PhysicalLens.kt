package com.apparence.camerawesome.cameraX

/** A physical camera inside a logical multi-camera, with its zoom ratio to the logical camera. */
internal data class PhysicalLens(val id: String, val focalLength: Float, val zoomRatio: Double)

/**
 * The optically distinct lenses among [lenses]. A phone lists crop or binning modes of a sensor as
 * extra physical cameras: same focal length, smaller sensor width, so a higher zoom ratio (a Pixel
 * 7 Pro lists its main sensor's 2x crop next to its 5x telephoto). Lenses that share the logical
 * camera's own focal length ([referenceFocalLength]) are modes of the main sensor and are dropped.
 * Of the rest, each focal length keeps only its lowest-ratio lens, the full sensor.
 */
internal fun distinctLenses(lenses: List<PhysicalLens>, referenceFocalLength: Float): List<PhysicalLens> {
    fun sameFocal(a: Float, b: Float) = Math.abs(a - b) < FOCAL_LENGTH_TOLERANCE_MM
    val result = mutableListOf<PhysicalLens>()
    for (lens in lenses.sortedBy { it.zoomRatio }) {
        if (sameFocal(lens.focalLength, referenceFocalLength)) continue
        if (result.any { sameFocal(it.focalLength, lens.focalLength) }) continue
        result.add(lens)
    }
    return result
}

private const val FOCAL_LENGTH_TOLERANCE_MM = 0.05f

/**
 * A sensor deviceId: a Camera2 camera id, or "<logical id>:<physical id>" for a physical camera
 * bound on its own inside a logical multi-camera.
 */
internal data class CameraDeviceId(val logicalId: String, val physicalId: String? = null) {
    override fun toString() = if (physicalId == null) logicalId else "$logicalId$SEPARATOR$physicalId"

    companion object {
        fun parse(deviceId: String): CameraDeviceId {
            val parts = deviceId.split(SEPARATOR, limit = 2)
            return CameraDeviceId(parts[0], parts.getOrNull(1)?.takeIf { it.isNotEmpty() })
        }
    }
}

private const val SEPARATOR = ":"

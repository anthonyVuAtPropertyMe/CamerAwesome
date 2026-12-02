package com.apparence.camerawesome.cameraX

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CameraDeviceIdTest {
    @Test
    fun parsesALogicalCameraId() {
        val id = CameraDeviceId.parse("0")
        assertEquals("0", id.logicalId)
        assertNull(id.physicalId)
    }

    @Test
    fun parsesAPhysicalCameraInsideALogicalOne() {
        val id = CameraDeviceId.parse("0:4")
        assertEquals("0", id.logicalId)
        assertEquals("4", id.physicalId)
    }

    @Test
    fun treatsAnEmptyPhysicalIdAsNone() {
        assertNull(CameraDeviceId.parse("0:").physicalId)
    }

    @Test
    fun formatsBackToTheDeviceId() {
        assertEquals("0:4", CameraDeviceId("0", "4").toString())
        assertEquals("0", CameraDeviceId("0").toString())
    }
}

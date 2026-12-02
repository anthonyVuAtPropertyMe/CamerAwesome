package com.apparence.camerawesome.cameraX

import org.junit.Assert.assertEquals
import org.junit.Test

class PhysicalLensTest {
    // Logical back camera 0 of a Pixel 7 Pro (Android 16): main sensor at 6.81 mm.
    private val mainFocal = 6.81f
    private val pixel7Pro = listOf(
        PhysicalLens("2", 6.81f, 1.0), // main sensor
        PhysicalLens("5", 6.81f, 2.0), // main sensor, 2x crop
        PhysicalLens("4", 19f, 4.84), // telephoto
        PhysicalLens("6", 19f, 9.68), // telephoto, crop
        PhysicalLens("3", 2.23f, 0.556), // ultra-wide
    )

    @Test
    fun dropsCropModesAndTheMainSensor() {
        val ids = distinctLenses(pixel7Pro, mainFocal).map { it.id }
        assertEquals(listOf("3", "4"), ids)
    }

    @Test
    fun pixel7ProTelephotoIsTheFiveTimesLens() {
        val telephoto = distinctLenses(pixel7Pro, mainFocal).filter { it.zoomRatio > 1.1 }.minByOrNull { it.zoomRatio }
        assertEquals("4", telephoto?.id)
        assertEquals(4.84, telephoto!!.zoomRatio, 0.001)
    }

    @Test
    fun ultraWideCropIsNotTakenForTheTelephoto() {
        val lenses = listOf(
            PhysicalLens("2", 6.81f, 1.0),
            PhysicalLens("3", 2.23f, 0.556),
            PhysicalLens("7", 2.23f, 1.112), // ultra-wide, 2x crop
        )
        val distinct = distinctLenses(lenses, mainFocal)
        assertEquals(listOf("3"), distinct.map { it.id })
        assertEquals(null, distinct.filter { it.zoomRatio > 1.1 }.minByOrNull { it.zoomRatio })
    }
}

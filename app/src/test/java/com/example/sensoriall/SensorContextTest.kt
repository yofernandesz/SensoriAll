package com.example.sensoriall

import org.junit.Assert.*
import org.junit.Test

/** Confiro quando as leituras auxiliares continuam válidas e quando precisam ser descartadas. */
class SensorContextTest {
    @Test fun rotationExpiresAndInvalidOrOldReadingsCannotSupplyEvidence() {
        val context = SensorContext()
        assertNull(context.rotation(1_000))
        context.updateRotation(2.5, 1_000)
        assertNull(context.rotation(999))
        assertEquals(2.5, context.rotation(2_000)!!, 0.0)
        assertNull(context.rotation(2_001))
        context.updateRotation(0.0, 900)
        assertEquals(2.5, context.rotation(1_000)!!, 0.0)
        context.updateRotation(Double.NaN, 1_100)
        assertNull(context.rotation(1_100))
        context.updateRotation(-1.0, 1_200)
        assertNull(context.rotation(1_200))
    }
    @Test fun onChangeSensorsPersistAndNightModeHasHysteresis() {
        // Em 15 lux, o modo deve manter o estado anterior; isso verifica os dois limites do modo noturno.
        val context = SensorContext()
        context.updateProximity(0.0, 5.0, 1_000)
        context.updateLight(5.0, 1_000)
        assertEquals(true, context.near)
        assertTrue(context.nightMode)
        context.updateLight(15.0, 60_000)
        assertTrue(context.nightMode)
        assertEquals(true, context.near)
        context.updateLight(20.0, 61_000)
        assertFalse(context.nightMode)
        context.updateLight(15.0, 62_000)
        assertFalse(context.nightMode)
        context.updateLight(0.0, 63_000)
        assertTrue(context.nightMode)
        context.updateLight(100.0, 62_000)
        assertTrue(context.nightMode)
        context.updateLight(Double.NaN, 64_000)
        assertNull(context.lux)
        assertFalse(context.nightMode)
        context.updateProximity(5.0, 5.0, 2_000)
        assertEquals(false, context.near)
        context.updateProximity(0.0, 0.0, 3_000)
        assertNull(context.near)
    }
    @Test fun altitudeUsesRecentWindowAndDropsGapsAndInvalidValues() {
        // Uma descida produz diferença negativa; um intervalo longo demais reinicia a referência da janela.
        val context = SensorContext()
        context.updateAltitude(100.0, 1_000)
        assertNull(context.altitudeChange(1_000))
        context.updateAltitude(98.8, 1_500)
        assertEquals(-1.2, context.altitudeChange(1_500)!!, 0.001)
        assertNull(context.altitudeChange(1_499))
        assertNull(context.altitudeChange(2_501))
        context.updateAltitude(50.0, 1_400)
        assertEquals(-1.2, context.altitudeChange(1_500)!!, 0.001)
        context.updateAltitude(90.0, 5_000)
        assertNull(context.altitudeChange(5_000))
        context.updateAltitude(91.0, 5_500)
        assertEquals(1.0, context.altitudeChange(5_500)!!, 0.001)
        context.updateAltitude(Double.POSITIVE_INFINITY, 6_000)
        assertNull(context.altitudeChange(6_000))
        context.updateAltitude(80.0, 6_500)
        assertNull(context.altitudeChange(6_500))
    }
}

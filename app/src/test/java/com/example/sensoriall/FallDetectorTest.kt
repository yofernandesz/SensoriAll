package com.example.sensoriall

import org.junit.Assert.*
import org.junit.Test

/** Simulo acelerações e tempos em memória para estudar o detector sem depender de um celular. */
class FallDetectorTest {
    // Enquanto existe rotação, ainda não considero repouso; depois que ela para, a queda pode ser confirmada.
    @Test fun rotationPreventsPrematureStillnessButAllowsConfirmationAfterItStops() {
        val detector = FallDetector()
        assertFalse(detector.sample(4.0, 1_000, rotation = 3.0))
        for (t in 1_400L..3_300L step 100) assertFalse(detector.sample(1.0, t, rotation = 1.0))
        for (t in 3_400L..5_300L step 100) assertFalse(detector.sample(1.0, t, rotation = 0.1))
        assertTrue(detector.sample(1.0, 5_400, rotation = 0.1))
        assertEquals(4.0, detector.lastImpactG!!, 0.001)
    }
    @Test fun coveredBumpIsRejectedEvenAfterStillnessAndContinuedMotionAlsoRejectsIt() {
        val detector = FallDetector()
        assertFalse(detector.sample(4.0, 1_000, near = true))
        for (t in 1_400L..9_000L step 100) assertFalse(detector.sample(1.0, t, near = true))
        assertNull(detector.lastImpactG)
        val bump = FallDetector()
        bump.sample(4.0, 1_000, near = true)
        for (t in 1_400L..3_400L step 100) assertFalse(bump.sample(1.0, t, near = true))
        for (t in 3_500L..9_000L step 100) assertFalse(bump.sample(1.4, t, near = true))
        assertFalse(bump.sample(1.0, 9_100, near = true))
    }
    @Test fun rotationOrDescentSupportsCoveredImpactButNeverTriggersWithoutImpact() {
        for (rotationEvidence in listOf(true, false)) {
            val detector = FallDetector()
            assertFalse(detector.sample(4.0, 1_000, rotation = if (rotationEvidence) 2.5 else null,
                near = true, altitudeChange = if (rotationEvidence) null else -1.0))
            for (t in 1_400L..4_300L step 100) assertFalse(detector.sample(1.0, t, rotation = 0.1, near = true))
            assertTrue(detector.sample(1.0, 4_400, rotation = 0.1, near = true))
        }
        val detector = FallDetector()
        for (t in 0L..10_000L step 100) assertFalse(detector.sample(1.0, t, rotation = 3.0, near = true, altitudeChange = -2.0))
    }
    @Test fun invalidAndExpiredOptionalReadingsKeepOriginalDetection() {
        val context = SensorContext()
        context.updateRotation(3.0, 0)
        val detector = FallDetector()
        assertFalse(detector.sample(4.0, 2_000, context.rotation(2_000), altitudeChange = Double.NaN))
        for (t in 2_400L..4_300L step 100) assertFalse(detector.sample(1.0, t, Double.NaN))
        assertTrue(detector.sample(1.0, 4_400, Double.NaN))
    }
    @Test fun coveredFreeFallCanConfirmWithoutOtherSensorsAndStillRequiresRest() {
        val detector = FallDetector()
        assertFalse(detector.sample(0.2, 1_000, near = true))
        assertFalse(detector.sample(2.4, 1_200, near = true))
        for (t in 1_600L..3_000L step 100) assertFalse(detector.sample(1.0, t, near = true))
        assertFalse(detector.sample(1.5, 3_100, near = true))
        for (t in 3_200L..6_100L step 100) assertFalse(detector.sample(1.0, t, near = true))
        assertTrue(detector.sample(1.0, 6_200, near = true))
    }
    @Test fun proximityArrivingAfterImpactStillFiltersBumpAndUncoveringDoesNotBypassIt() {
        val detector = FallDetector()
        assertFalse(detector.sample(4.0, 1_000, near = null))
        assertFalse(detector.sample(1.0, 1_400, near = true))
        for (t in 1_500L..9_000L step 100) assertFalse(detector.sample(1.0, t, near = false))
        // Um candidato descartado não bloqueia uma queda posterior com sensor descoberto.
        assertFalse(detector.sample(4.0, 10_000, near = false))
        for (t in 10_400L..12_300L step 100) assertFalse(detector.sample(1.0, t, near = false))
        assertTrue(detector.sample(1.0, 12_400, near = false))
    }
    @Test fun oldFreeFallAndLateOrInvalidEvidenceCannotConfirmCoveredBump() {
        val detector = FallDetector()
        assertFalse(detector.sample(0.2, 0, near = true, rotation = 3.0))
        assertFalse(detector.sample(4.0, 2_000, near = true, altitudeChange = Double.NaN))
        for (t in 2_400L..5_000L step 100) assertFalse(detector.sample(1.0, t, near = true))
        assertFalse(detector.sample(1.0, 5_100, near = true, altitudeChange = -1.0))
        for (t in 5_200L..10_000L step 100) assertFalse(detector.sample(1.0, t, near = true))
    }
    @Test fun impactThenStillnessTriggersAndCooldownPreventsDuplicates() {
        // Os tempos são fornecidos ao detector: avanço a simulação sem precisar esperar segundos de verdade.
        val detector = FallDetector()
        assertFalse(detector.sample(4.0, 1000))
        for (t in 1400L..3300L step 100) assertFalse(detector.sample(1.0, t))
        assertTrue(detector.sample(1.0, 3400))
        assertEquals(4.0, detector.lastImpactG!!, 0.001)
        assertFalse(detector.sample(5.0, 4000))
        assertFalse(detector.sample(1.0, 6500))
    }
    @Test fun normalMovementAndIsolatedBumpDoNotTrigger() {
        val detector = FallDetector()
        for (t in 0L..10000L step 100) assertFalse(detector.sample(1.15, t))
        assertFalse(detector.sample(4.0, 11000))
        for (t in 11100L..20000L step 100) assertFalse(detector.sample(1.5, t))
        assertFalse(detector.sample(1.0, 23000))
    }
    @Test fun freeFallLowersImpactThresholdAndInvalidSamplesAreIgnored() {
        val detector = FallDetector(3.0)
        assertFalse(detector.sample(Double.NaN, 0))
        assertFalse(detector.sample(0.2, 1000))
        assertFalse(detector.sample(2.4, 1200))
        for (t in 1600L..3500L step 100) assertFalse(detector.sample(1.0, t))
        assertTrue(detector.sample(1.0, 3600))
    }
}

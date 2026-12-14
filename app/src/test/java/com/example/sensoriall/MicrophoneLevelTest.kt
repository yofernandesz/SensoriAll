package com.example.sensoriall

import org.junit.Assert.*
import org.junit.Test

class MicrophoneLevelTest {
    @Test fun distinguishesMissingSamplesSilenceAndSignalWithoutOverflow() {
        assertNull(MicrophoneLevel.percent(shortArrayOf(123), 0))
        assertEquals(0.0, MicrophoneLevel.percent(ShortArray(4), 4)!!, .001)
        assertEquals(50.0, MicrophoneLevel.percent(shortArrayOf(16_384, -16_384, 0), 2)!!, .001)
        assertEquals(100.0, MicrophoneLevel.percent(shortArrayOf(Short.MIN_VALUE), 1)!!, .001)
        assertEquals(100 / kotlin.math.sqrt(2.0),
            MicrophoneLevel.percent(shortArrayOf(Short.MIN_VALUE, 0), 2)!!, .001)
    }
}

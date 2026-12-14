package com.example.sensoriall

import org.junit.Assert.*
import org.junit.Test

/** Verifico o limite de memória do gráfico e a diferença entre falta de leitura e valor zero. */
class SensorHistoryTest {
    @Test fun historyIsBoundedAndMissingReadingsDoNotBecomeZero() {
        val history = SensorHistory()
        // Alimento 60 segundos, mas espero que só os últimos 30 continuem no histórico.
        for (time in 0L..60_000L step 250) history.add(time, 1.0)
        assertEquals(121, history.samples.size)
        assertEquals(30_000L, history.samples.first.time)
        val (low, high) = history.range()
        assertTrue(low < 1.0 && high > 1.0)
        history.add(60_250, Double.NaN)
        assertNull(history.samples.last.value)
        history.add(100_000, null)
        assertEquals(1, history.samples.size)
        assertNull(history.samples.first.value)
        history.clear()
        assertTrue(history.samples.isEmpty())
    }
}

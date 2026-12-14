package com.example.sensoriall

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.math.sqrt

/** Mede somente a amplitude em memória, sem criar arquivo de áudio. Chamado pela thread da tela. */
internal class MicrophoneLevel {
    private var recorder: AudioRecord? = null
    private val samples = ShortArray(22_050)

    @SuppressLint("MissingPermission") // SensorsScreen confere a permissão antes de iniciar.
    fun start() {
        if (recorder != null) return
        try {
            val minimum = AudioRecord.getMinBufferSize(44_100, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            check(minimum > 0)
            val audio = AudioRecord(MediaRecorder.AudioSource.MIC, 44_100, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, samples.size * 2))
            recorder = audio
            check(audio.state == AudioRecord.STATE_INITIALIZED)
            audio.startRecording()
            check(audio.recordingState == AudioRecord.RECORDSTATE_RECORDING)
        } catch (error: Exception) {
            stop()
            throw error
        }
    }

    fun read(): Double? {
        val audio = recorder ?: return null
        // A leitura não bloqueia a interface enquanto aguarda novas amostras.
        val count = audio.read(samples, 0, samples.size, AudioRecord.READ_NON_BLOCKING)
        check(count >= 0)
        return percent(samples, count)
    }

    fun stop() {
        val audio = recorder
        recorder = null
        if (audio != null) {
            runCatching { audio.stop() }
            audio.release()
        }
        samples.fill(0)
    }

    companion object {
        // RMS relativo ao limite digital PCM16; não é uma medição calibrada de pressão sonora.
        fun percent(samples: ShortArray, count: Int): Double? {
            require(count in 0..samples.size)
            if (count == 0) return null
            var sum = 0.0
            for (i in 0 until count) {
                val value = samples[i].toDouble()
                sum += value * value
            }
            return sqrt(sum / count) / 32_768.0 * 100
        }
    }
}

package dev.claudio.tapes.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder.AudioSource
import dev.claudio.tapes.BuildConfig
import dev.claudio.tapes.domain.Profile
import java.io.IOException
import java.util.concurrent.Executor

/** The microphone, as a [Profile] wants it. Not for more than one thread, but for [silenced]. */
@SuppressLint("MissingPermission") // Asked before anything gets here; without it the constructor's state says so.
class Mic(private val profile: Profile) {
    private val source = sourceFor(profile)
    /** Android gives silence instead of sound: a call, or another app that comes first. */
    @Volatile var silenced = false
        private set
    private val watch = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>) {
            configs.firstOrNull { it.clientAudioSessionId == record.audioSessionId }?.let { silenced = it.isClientSilenced }
        }
    }

    // After the watch, which it needs.
    private var record: AudioRecord = open()

    private fun open(): AudioRecord {
        val mask = if (profile.channels == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        // Four seconds: writing to the disk can take its time without losing a sample.
        val size = profile.rate * profile.channels * 2 * 4
        val r = AudioRecord(source, profile.rate, mask, AudioFormat.ENCODING_PCM_16BIT, size)
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); throw IOException("the microphone can't be opened") }
        r.registerAudioRecordingCallback(DIRECT, watch)
        return r
    }

    fun start() {
        record.startRecording()
        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IOException("the microphone doesn't start")
    }

    fun stop() { runCatching { record.stop() } }

    /** Waits for sound; opens the microphone again if Android's audio service went away meanwhile. */
    fun read(into: ShortArray): Int {
        repeat(3) {
            val n = record.read(into, 0, into.size)
            if (n >= 0) { if (BuildConfig.BUILD_TYPE != "release") instead?.invoke(into, n, profile); return n }
            release(); Thread.sleep(200L shl it); record = open(); start()
        }
        throw IOException("the microphone went away")
    }

    fun release() {
        runCatching { record.unregisterAudioRecordingCallback(watch) }
        stop(); record.release()
    }

    companion object {
        /** In the test app only: made-up sound in place of what the microphone hears. */
        @Volatile var instead: ((ShortArray, Int, Profile) -> Unit)? = null

        private val DIRECT = Executor { it.run() }

        /**
         * VOICE takes the phone's own microphone sound, with the noise taken out. That same cleaning ruins music and places: on the CMF
         * Phone 2 Pro it wipes out steady sounds and most of what is over 12 kHz. Measured there (2026-12-30), "voice performance" is the
         * one that leaves levels and highs alone and still has two different channels; "unprocessed" and "voice recognition" are mono.
         */
        fun sourceFor(profile: Profile): Int = if (profile == Profile.VOICE) AudioSource.MIC else AudioSource.VOICE_PERFORMANCE
    }
}

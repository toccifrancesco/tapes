package dev.claudio.tapes.lab

import android.annotation.SuppressLint
import android.app.Activity
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder.AudioSource
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Bundle
import android.util.Log
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

/** Records a few seconds from each source, as it comes, into raw files to look at on the PC. */
class LabActivity : Activity() {
    @SuppressLint("MissingPermission")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val seconds = intent.getIntExtra("seconds", 4)
        thread {
            val dir = File(getExternalFilesDir(null), "lab").apply { mkdirs() }
            val am = getSystemService(AudioManager::class.java)
            Log.i("TapesLab", "unprocessed=${am.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED)}")
            am.microphones.forEach { m -> Log.i("TapesLab", "mic ${m.description} loc=${m.location} pos=${m.position.x},${m.position.y},${m.position.z} dir=${m.directionality} sens=${m.sensitivity} spl=${m.minSpl}..${m.maxSpl} response=${m.frequencyResponse.size}") }
            val back = am.getDevices(AudioManager.GET_DEVICES_INPUTS).filter { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
            back.forEach { Log.i("TapesLab", "device ${it.id} ${it.address}") }
            class Try(val name: String, val source: Int, val index: Boolean = false, val device: String? = null, val bare: Boolean = false, val wide: Boolean = false)
            val tries = listOf(
                Try("performance", AudioSource.VOICE_PERFORMANCE), Try("recognition_ix", AudioSource.VOICE_RECOGNITION, index = true),
                Try("unprocessed_ix", AudioSource.UNPROCESSED, index = true), Try("mic_ix", AudioSource.MIC, index = true),
                Try("recognition_back", AudioSource.VOICE_RECOGNITION, device = "back"), Try("camcorder_bottom", AudioSource.CAMCORDER, device = "bottom"),
                Try("mic_back", AudioSource.MIC, device = "back"), Try("camcorder_bare", AudioSource.CAMCORDER, bare = true),
                Try("mic_bare", AudioSource.MIC, bare = true), Try("mic_wide", AudioSource.MIC, wide = true),
            )
            for (t in tries) runCatching {
                val f = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(48_000)
                if (t.index) f.setChannelIndexMask(3) else f.setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                val r = AudioRecord.Builder().setAudioSource(t.source).setAudioFormat(f.build()).setBufferSizeInBytes(768_000).build()
                if (t.device != null) r.preferredDevice = back.first { it.address == t.device }
                if (t.wide) r.setPreferredMicrophoneFieldDimension(-1f)
                val fx = if (t.bare) listOfNotNull(NoiseSuppressor.create(r.audioSessionId), AutomaticGainControl.create(r.audioSessionId)).onEach { it.enabled = false } else emptyList()
                r.startRecording()
                val s = ShortArray(48_000 * 2 * seconds); var at = 0
                while (at < s.size) { val n = r.read(s, at, minOf(9_600, s.size - at)); if (n < 0) error("read $n"); at += n }
                Log.i("TapesLab", "${t.name}: from ${r.routedDevice?.address}, effects ${fx.size}")
                fx.forEach { it.release() }; r.release()
                File(dir, "${t.name}.raw").writeBytes(ByteBuffer.allocate(s.size * 2).order(ByteOrder.LITTLE_ENDIAN).also { it.asShortBuffer().put(s) }.array())
            }.onFailure { Log.e("TapesLab", t.name, it) }
            Log.i("TapesLab", "done")
            finish()
        }
    }
}

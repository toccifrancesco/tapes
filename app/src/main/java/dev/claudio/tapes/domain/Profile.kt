package dev.claudio.tapes.domain

/** What a recording sounds like, and what it costs. [low] is where the rumble is cut, in Hz; 0 leaves it. */
enum class Profile(val label: String, val rate: Int, val channels: Int, val bitrate: Int, val low: Int, val codec: Codec) {
    /** Half the sampling rate cuts what is over 12 kHz, and leaves more bits for the voice. */
    VOICE("Voice", 24_000, 1, 48_000, 80, Codec.AAC),
    AUDIO("Audio", 48_000, 2, 192_000, 0, Codec.AAC),
    PRO("Pro", 48_000, 2, 0, 0, Codec.FLAC);

    /** What is made at STOP. "Always MP3" is for VOICE and AUDIO: PRO is there for being exact. */
    fun codec(mp3: Boolean) = if (mp3 && codec != Codec.FLAC) Codec.MP3 else codec
}

enum class Codec(val mime: String, val extension: String, val fileMime: String) {
    AAC("audio/mp4a-latm", "m4a", "audio/mp4"),
    FLAC("audio/flac", "flac", "audio/flac"),
    MP3("audio/mpeg", "mp3", "audio/mpeg"),
}

/** Where a recording was made. */
data class Place(val latitude: Double, val longitude: Double)

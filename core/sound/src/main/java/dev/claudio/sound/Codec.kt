package dev.claudio.sound

enum class Codec(val mime: String, val extension: String, val fileMime: String) {
    AAC("audio/mp4a-latm", "m4a", "audio/mp4"),
    FLAC("audio/flac", "flac", "audio/flac"),
    MP3("audio/mpeg", "mp3", "audio/mpeg"),
    OPUS("audio/opus", "opus", "audio/ogg"),
}

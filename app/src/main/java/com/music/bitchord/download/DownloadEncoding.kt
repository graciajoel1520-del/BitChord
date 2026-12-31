package com.music.bitchord.download

/** A format explicitly selected for a download. No transcoding is performed. */
enum class DownloadEncoding {
    FLAC, AAC, OPUS;

    internal fun accepts(codec: String?): Boolean = when (this) {
        FLAC -> codec?.lowercase() in setOf("flac", "x-flac")
        AAC -> codec?.lowercase()?.let { it == "aac" || it.startsWith("mp4a") } == true
        OPUS -> codec?.equals("opus", ignoreCase = true) == true
    }
}

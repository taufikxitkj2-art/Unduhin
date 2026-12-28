package com.jax.unduhin

import com.yausername.youtubedl_android.YoutubeDLRequest

enum class DownloadFormat(val label: String, val isAudio: Boolean) {
    VIDEO_BEST("Video terbaik (MP4)", false),
    VIDEO_1080("Video 1080p", false),
    VIDEO_720("Video 720p", false),
    VIDEO_480("Video 480p", false),
    VIDEO_360("Video 360p", false),
    AUDIO_MP3("Audio MP3 terbaik", true),
    AUDIO_M4A("Audio M4A terbaik", true),
    AUDIO_ORIGINAL("Audio asli terbaik", true);

    fun applyTo(request: YoutubeDLRequest) {
        when (this) {
            VIDEO_BEST -> {
                request.addOption("-f", "bv*+ba/b")
                request.addOption("--merge-output-format", "mp4")
            }
            VIDEO_1080 -> addVideo(request, 1080)
            VIDEO_720 -> addVideo(request, 720)
            VIDEO_480 -> addVideo(request, 480)
            VIDEO_360 -> addVideo(request, 360)
            AUDIO_MP3 -> {
                request.addOption("-f", "ba/b")
                request.addOption("-x")
                request.addOption("--audio-format", "mp3")
                request.addOption("--audio-quality", "0")
            }
            AUDIO_M4A -> {
                request.addOption("-f", "ba[ext=m4a]/ba/b")
                request.addOption("-x")
                request.addOption("--audio-format", "m4a")
            }
            AUDIO_ORIGINAL -> request.addOption("-f", "ba/b")
        }
    }

    private fun addVideo(request: YoutubeDLRequest, height: Int) {
        request.addOption("-f", "bv*[height<=$height]+ba/b[height<=$height]/bv*+ba/b")
        request.addOption("--merge-output-format", "mp4")
    }

    companion object {
        val labels: Array<String>
            get() = values().map { it.label }.toTypedArray()

        fun fromPosition(position: Int): DownloadFormat =
            values().getOrElse(position) { VIDEO_BEST }
    }
}

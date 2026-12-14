// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.media

import com.xblackbytesx.upslop.reddit.Picture
import com.xblackbytesx.upslop.reddit.VideoRef

/**
 * What saving one piece of media means (decision 28). Pure, so the choices
 * are tested without a phone.
 */
sealed interface SavePlan {
    val name: String

    /** One file as it is: a picture, a gif's mp4, or a video that carries its own sound. */
    data class Single(val url: String, val video: Boolean, override val name: String) : SavePlan

    /**
     * A Reddit-hosted video: the picture and the sound are separate files
     * ([videoUrl] has no audio), so the sound is found in the DASH
     * playlist and both are joined into one mp4.
     */
    data class Joined(val videoUrl: String, val dashUrl: String, override val name: String) : SavePlan

    companion object {
        /**
         * The plan for what the viewer shows: the video when there is one,
         * else the picture at its full size. Null when there is nothing
         * that can be saved.
         */
        fun of(picture: Picture?, video: VideoRef?, name: String): SavePlan? {
            if (video != null) {
                val mp4 = video.mp4 ?: return null
                return if (video.hasAudio && !video.isGif && video.dash != null && isRedditVideo(mp4)) {
                    Joined(mp4, video.dash!!, name)
                } else {
                    Single(mp4, video = true, name)
                }
            }
            val url = picture?.source?.url?.takeIf { it.isNotBlank() } ?: picture?.previews?.lastOrNull()?.url ?: return null
            return Single(url, video = false, name)
        }

        /** Reddit's own video host splits the sound off; any other mp4 keeps it. */
        fun isRedditVideo(url: String) = url.startsWith("https://v.redd.it/")

        /**
         * "pics_abc123" for a post, "pics_abc123_2" for the second item of
         * a gallery. Only letters, digits, - and _ survive, so any folder
         * takes it.
         */
        fun name(subreddit: String?, postId: String?, page: Int, count: Int, url: String? = null): String {
            val base = if (postId != null) {
                listOfNotNull(subreddit, postId).joinToString("_") + if (count > 1) "_${page + 1}" else ""
            } else {
                "upslop_" + (url?.substringBefore('?')?.substringAfterLast('/')?.substringBeforeLast('.') ?: "picture")
            }
            return base.replace(Regex("[^A-Za-z0-9_-]"), "_").take(80)
        }

        /** The file type: from the server's answer, else the link, else a picture is a jpg and a video an mp4. */
        fun type(contentType: String?, url: String, video: Boolean): Pair<String, String> {
            val mime = contentType?.substringBefore(';')?.trim()?.lowercase()
            TYPES.firstOrNull { it.first == mime }?.let { return it }
            val ext = url.substringBefore('?').substringAfterLast('/').substringAfterLast('.', "").lowercase()
            TYPES.firstOrNull { it.second == ext || (ext == "jpeg" && it.second == "jpg") }?.let { return it }
            return if (video) TYPES.first { it.second == "mp4" } else TYPES.first()
        }

        private val TYPES = listOf(
            "image/jpeg" to "jpg",
            "image/png" to "png",
            "image/gif" to "gif",
            "image/webp" to "webp",
            "video/mp4" to "mp4",
        )
    }
}

/** Reddit's DASH playlists, read only far enough to find the sound. */
object Dash {
    /**
     * The best audio file in [mpd] (the highest bandwidth), resolved
     * against [mpdUrl]; null when the playlist has no sound. Reddit marks
     * audio with contentType="audio" in newer playlists and
     * mimeType="audio/mp4" in older ones.
     */
    fun audioUrl(mpd: String, mpdUrl: String): String? {
        val base = mpdUrl.substringBefore('?').substringBeforeLast('/') + "/"
        return mpd.split("<AdaptationSet").drop(1)
            .map { it.substringBefore("</AdaptationSet>") }
            .filter { set -> AUDIO.containsMatchIn(set.substringBefore('>')) || set.contains("mimeType=\"audio/") }
            .flatMap { set -> set.split("<Representation").drop(1) }
            .mapNotNull { rep ->
                val url = BASE_URL.find(rep)?.groupValues?.get(1)?.trim()?.replace("&amp;", "&")
                    ?.takeIf { it.isNotEmpty() && (!it.contains("://") || it.startsWith("https://")) } ?: return@mapNotNull null
                val bandwidth = BANDWIDTH.find(rep)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                bandwidth to url
            }
            .maxByOrNull { it.first }
            ?.second
            ?.let { if (it.startsWith("https://")) it else base + it.removePrefix("/") }
    }

    private val AUDIO = Regex("""contentType="audio"|mimeType="audio/""")
    private val BASE_URL = Regex("""<BaseURL>([^<]*)</BaseURL>""")
    private val BANDWIDTH = Regex("""bandwidth="(\d+)"""")
}

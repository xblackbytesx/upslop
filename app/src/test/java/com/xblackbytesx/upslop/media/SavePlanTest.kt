// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.media

import com.xblackbytesx.upslop.reddit.ImageRef
import com.xblackbytesx.upslop.reddit.Picture
import com.xblackbytesx.upslop.reddit.VideoRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 27 (speeds) and 28 (saving media). */
class SavePlanTest {
    private val picture = Picture(
        ImageRef("https://i.redd.it/abc.jpg", 3000, 2000),
        listOf(ImageRef("https://preview.redd.it/abc.jpg?width=640&s=1", 640, 426)),
    )
    private fun video(mp4: String?, dash: String?, audio: Boolean = true, gif: Boolean = false) =
        VideoRef(hls = "https://v.redd.it/xyz/HLSPlaylist.m3u8", dash = dash, mp4 = mp4, width = 1920, height = 1080, durationSec = 30, isGif = gif, hasAudio = audio)

    @Test fun `speeds run from very slow to very fast with normal in between`() {
        val s = Playback.SPEEDS
        assertEquals(s.sorted(), s)
        assertTrue(1f in s)
        assertEquals(0.25f, s.first())
        assertEquals(3f, s.last())
        assertEquals(listOf("0.25×", "0.5×", "0.75×", "1×", "1.25×", "1.5×", "2×", "3×"), s.map(Playback::speedLabel))
    }

    @Test fun `a picture is saved at its full size`() {
        assertEquals(SavePlan.Single("https://i.redd.it/abc.jpg", video = false, "pics_abc"), SavePlan.of(picture, null, "pics_abc"))
    }

    @Test fun `a reddit video with sound is joined from its two files`() {
        val v = video("https://v.redd.it/xyz/DASH_1080.mp4?source=fallback", "https://v.redd.it/xyz/DASHPlaylist.mpd?a=1")
        assertEquals(
            SavePlan.Joined("https://v.redd.it/xyz/DASH_1080.mp4?source=fallback", "https://v.redd.it/xyz/DASHPlaylist.mpd?a=1", "n"),
            SavePlan.of(picture, v, "n"),
        )
    }

    @Test fun `silent videos, gifs and outside mp4s are saved as they are`() {
        val silent = video("https://v.redd.it/xyz/DASH_720.mp4", "https://v.redd.it/xyz/DASHPlaylist.mpd", audio = false)
        val gif = video("https://preview.redd.it/x.gif?format=mp4", null, audio = false, gif = true)
        val outside = video("https://i.imgur.com/x.mp4", null)
        for (v in listOf(silent, gif, outside)) assertEquals(SavePlan.Single(v.mp4!!, video = true, "n"), SavePlan.of(null, v, "n"))
    }

    @Test fun `nothing to save gives no button`() {
        assertNull(SavePlan.of(null, null, "n"))
        assertNull(SavePlan.of(picture, video(mp4 = null, dash = null), "n"))
    }

    @Test fun `names are safe for any folder`() {
        assertEquals("pics_abc123", SavePlan.name("pics", "abc123", 0, 1))
        assertEquals("pics_abc123_3", SavePlan.name("pics", "abc123", 2, 5))
        assertEquals("upslop_a_b_c", SavePlan.name(null, null, 0, 1, "https://preview.redd.it/a b:c.gif?width=200"))
        assertTrue(SavePlan.name("x", "y".repeat(200), 0, 1).length <= 80)
    }

    @Test fun `file type comes from the answer, then the link`() {
        assertEquals("image/png" to "png", SavePlan.type("image/png; charset=binary", "https://i.redd.it/a.jpg", false))
        assertEquals("image/jpeg" to "jpg", SavePlan.type(null, "https://i.redd.it/a.jpeg", false))
        assertEquals("image/gif" to "gif", SavePlan.type("application/octet-stream", "https://i.redd.it/a.gif?x=1", false))
        assertEquals("video/mp4" to "mp4", SavePlan.type(null, "https://v.redd.it/x/DASH_720", true))
        assertEquals("image/jpeg" to "jpg", SavePlan.type(null, "https://example.com/picture", false))
    }

    @Test fun `the best sound is found in a current reddit playlist`() {
        val mpd = """<?xml version="1.0" encoding="UTF-8"?>
            <MPD xmlns="urn:mpeg:dash:schema:mpd:2011" mediaPresentationDuration="PT30S" type="static">
             <Period duration="PT30S">
              <AdaptationSet contentType="video" maxHeight="1080" segmentAlignment="true">
               <Representation bandwidth="4800000" codecs="avc1.4d401f" height="1080" id="5" mimeType="video/mp4">
                <BaseURL>DASH_1080.mp4</BaseURL>
               </Representation>
              </AdaptationSet>
              <AdaptationSet contentType="audio" lang="en" segmentAlignment="true">
               <Representation audioSamplingRate="48000" bandwidth="66128" codecs="mp4a.40.2" id="6" mimeType="audio/mp4">
                <BaseURL>DASH_AUDIO_64.mp4</BaseURL>
               </Representation>
               <Representation audioSamplingRate="48000" bandwidth="130692" codecs="mp4a.40.2" id="7" mimeType="audio/mp4">
                <BaseURL>DASH_AUDIO_128.mp4</BaseURL>
               </Representation>
              </AdaptationSet>
             </Period>
            </MPD>"""
        assertEquals("https://v.redd.it/xyz/DASH_AUDIO_128.mp4", Dash.audioUrl(mpd, "https://v.redd.it/xyz/DASHPlaylist.mpd?a=1&v=1&f=sd"))
    }

    @Test fun `older playlists mark sound by type`() {
        val mpd = """<MPD><Period>
            <AdaptationSet mimeType="video/mp4"><Representation bandwidth="1000"><BaseURL>DASH_720</BaseURL></Representation></AdaptationSet>
            <AdaptationSet mimeType="audio/mp4"><Representation bandwidth="128000"><BaseURL>audio</BaseURL></Representation></AdaptationSet>
            </Period></MPD>"""
        assertEquals("https://v.redd.it/old/audio", Dash.audioUrl(mpd, "https://v.redd.it/old/DASHPlaylist.mpd"))
    }

    @Test fun `a playlist without sound, or with a plain http link, gives none`() {
        val video = """<MPD><AdaptationSet contentType="video"><Representation bandwidth="1"><BaseURL>DASH_720.mp4</BaseURL></Representation></AdaptationSet></MPD>"""
        assertNull(Dash.audioUrl(video, "https://v.redd.it/x/DASHPlaylist.mpd"))
        val http = """<MPD><AdaptationSet contentType="audio"><Representation bandwidth="1"><BaseURL>http://evil.example/a.mp4</BaseURL></Representation></AdaptationSet></MPD>"""
        assertNull(Dash.audioUrl(http, "https://v.redd.it/x/DASHPlaylist.mpd"))
    }
}

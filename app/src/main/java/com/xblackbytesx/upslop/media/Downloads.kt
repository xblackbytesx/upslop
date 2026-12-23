// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.media

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.runtime.mutableStateSetOf
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Saving what the viewer shows to the phone (decision 28). No storage
 * permission: the default folder is UpSlop's own entries in the shared
 * Pictures/UpSlop through MediaStore, and a folder you choose is one
 * Android's picker gave UpSlop access to, nothing wider.
 *
 * Saves run on the app's scope, so leaving the viewer doesn't cancel one;
 * a short message says where it went, or why it didn't.
 */
class Downloads(
    private val context: Context,
    private val http: OkHttpClient,
    private val scope: CoroutineScope,
) {
    private val folderFile = File(context.noBackupFilesDir, "download-folder.txt")
    private val _folder = MutableStateFlow(readFolder())
    private val tmp = File(context.cacheDir, "downloads")

    init {
        // Halves of saves that were cut off when the app was closed.
        val started = System.currentTimeMillis()
        scope.launch(Dispatchers.IO) { tmp.listFiles()?.forEach { if (it.lastModified() < started) it.delete() } }
    }

    /**
     * The folder you picked, or null for the default. Kept out of backups
     * and config exports: Android's permission for it belongs to this phone.
     */
    val folder: StateFlow<Uri?> = _folder

    /** Keys of saves in progress, so the button shows it's busy. */
    val busy = mutableStateSetOf<String>()

    fun save(key: String, plan: SavePlan) {
        if (!busy.add(key)) return
        scope.launch {
            val message = try {
                withContext(Dispatchers.IO) { run(plan) }
            } catch (e: Exception) {
                "Couldn't save: " + (e.message ?: e.javaClass.simpleName)
            } finally {
                withContext(Dispatchers.Main) { busy.remove(key) }
            }
            withContext(Dispatchers.Main) { Toast.makeText(context, message, Toast.LENGTH_SHORT).show() }
        }
    }

    /** Uses the folder Android's picker returned; the old one's access is given back. */
    fun choose(tree: Uri) {
        context.contentResolver.takePersistableUriPermission(tree, GRANT)
        val old = _folder.value
        if (old != null && old != tree) giveBack(old)
        folderFile.writeText(tree.toString())
        _folder.value = tree
    }

    fun useDefault() {
        _folder.value?.let(::giveBack)
        folderFile.delete()
        _folder.value = null
    }

    private fun giveBack(tree: Uri) = ignoring { context.contentResolver.releasePersistableUriPermission(tree, GRANT) }

    /** "Pictures/UpSlop", or the picked folder as the picker names it ("Download/Reddit"). */
    fun folderName(tree: Uri? = _folder.value): String =
        if (tree == null) DEFAULT_FOLDER else runCatching { DocumentsContract.getTreeDocumentId(tree).substringAfter(':') }
            .getOrNull()?.takeIf { it.isNotBlank() } ?: "the folder you chose"

    private fun readFolder(): Uri? = runCatching { folderFile.readText().trim() }.getOrNull()?.takeIf { it.isNotEmpty() }?.let(Uri::parse)

    private fun granted(tree: Uri) = context.contentResolver.persistedUriPermissions.any { it.uri == tree && it.isWritePermission }

    // --- the work, off the main thread ---

    private fun run(plan: SavePlan): String {
        tmp.mkdirs()
        return when (plan) {
            is SavePlan.Single -> {
                val part = File(tmp, "single-" + System.nanoTime())
                try {
                    val contentType = fetch(plan.url, part)
                    val (mime, ext) = SavePlan.type(contentType, plan.url, plan.video)
                    write(part, "${plan.name}.$ext", mime)
                } finally {
                    part.delete()
                }
            }
            is SavePlan.Joined -> {
                val video = File(tmp, "video-" + System.nanoTime())
                val audio = File(tmp, "audio-" + System.nanoTime())
                val joined = File(tmp, "joined-" + System.nanoTime() + ".mp4")
                try {
                    val mpd = text(plan.dashUrl)
                    val audioUrl = Dash.audioUrl(mpd, plan.dashUrl)
                    fetch(plan.videoUrl, video)
                    if (audioUrl == null) {
                        // Reddit says there's sound, its playlist has none: the picture is all there is.
                        write(video, "${plan.name}.mp4", "video/mp4")
                    } else {
                        fetch(audioUrl, audio)
                        join(video, audio, joined)
                        write(joined, "${plan.name}.mp4", "video/mp4")
                    }
                } finally {
                    video.delete()
                    audio.delete()
                    joined.delete()
                }
            }
        }
    }

    /** Downloads [url] into [to]; returns the server's content type. */
    private fun fetch(url: String, to: File): String? {
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("the server answered HTTP ${r.code}.")
            val body = r.body
            to.outputStream().use { out -> body.byteStream().use { it.copyTo(out) } }
            return r.header("Content-Type")
        }
    }

    private fun text(url: String): String =
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("the server answered HTTP ${r.code}.")
            r.body.string()
        }

    /** Puts [file] in the picked folder, or in Pictures/UpSlop; returns the message to show. */
    private fun write(file: File, name: String, mime: String): String {
        val tree = _folder.value
        if (tree != null && granted(tree)) {
            val resolver = context.contentResolver
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val doc = DocumentsContract.createDocument(resolver, parent, mime, name) ?: throw IOException("the folder refused a new file.")
            try {
                resolver.openOutputStream(doc)?.use { out -> copy(file, out) } ?: throw IOException("the folder can't be written.")
            } catch (e: Exception) {
                ignoring { DocumentsContract.deleteDocument(resolver, doc) }
                throw e
            }
            return "Saved to ${folderName(tree)}"
        }
        writeDefault(file, name, mime)
        return if (tree != null) {
            "Saved to $DEFAULT_FOLDER: UpSlop lost access to the folder you chose."
        } else {
            "Saved to $DEFAULT_FOLDER"
        }
    }

    private fun writeDefault(file: File, name: String, mime: String) {
        val resolver = context.contentResolver
        val collection = if (mime.startsWith("video/")) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, DEFAULT_FOLDER)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("Android refused a new file.")
        try {
            resolver.openOutputStream(uri)?.use { out -> copy(file, out) } ?: throw IOException("Android refused the file.")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            ignoring { resolver.delete(uri, null, null) }
            throw e
        }
    }

    private fun copy(file: File, out: OutputStream) = file.inputStream().use { it.copyTo(out) }

    companion object {
        private const val GRANT = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

        /** Shared with the gallery, which lists it like any camera folder. */
        val DEFAULT_FOLDER = Environment.DIRECTORY_PICTURES + "/UpSlop"

        /**
         * Joins Reddit's separate picture and sound into one mp4, copying
         * the samples as they are (no re-encoding, so nothing is lost and
         * it takes a moment, not minutes). Samples are written in time
         * order across both tracks.
         */
        fun join(video: File, audio: File, out: File) {
            val v = MediaExtractor().apply { setDataSource(video.path) }
            val a = MediaExtractor().apply { setDataSource(audio.path) }
            val muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            try {
                val vt = track(v, "video/") ?: throw IOException("the video has no picture.")
                val at = track(a, "audio/") ?: throw IOException("the sound file is empty.")
                v.selectTrack(vt)
                a.selectTrack(at)
                val vFormat = v.getTrackFormat(vt)
                val vOut = muxer.addTrack(vFormat)
                val aOut = muxer.addTrack(a.getTrackFormat(at))
                if (vFormat.containsKey(MediaFormat.KEY_ROTATION)) muxer.setOrientationHint(vFormat.getInteger(MediaFormat.KEY_ROTATION))
                muxer.start()
                val buffer = ByteBuffer.allocate(maxOf(size(vFormat), size(a.getTrackFormat(at)), 4 * 1024 * 1024))
                val info = MediaCodec.BufferInfo()
                var vDone = false
                var aDone = false
                while (!vDone || !aDone) {
                    val takeVideo = !vDone && (aDone || v.sampleTime <= a.sampleTime)
                    val ex = if (takeVideo) v else a
                    buffer.clear()
                    val n = ex.readSampleData(buffer, 0)
                    if (n < 0) {
                        if (takeVideo) vDone = true else aDone = true
                        continue
                    }
                    val key = ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                    info.set(0, n, ex.sampleTime, if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                    muxer.writeSampleData(if (takeVideo) vOut else aOut, buffer, info)
                    ex.advance()
                }
                // A failed stop means a broken file: let it fail the save, never store it.
                muxer.stop()
            } finally {
                v.release()
                a.release()
                muxer.release()
            }
        }

        private fun track(ex: MediaExtractor, prefix: String): Int? =
            (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith(prefix) == true }

        private fun size(f: MediaFormat) = if (f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0
    }
}

/** Clean-up that may fail without harm: a permission already gone, a half file already removed. */
private inline fun ignoring(block: () -> Unit) {
    try {
        block()
    } catch (_: Exception) {
    }
}

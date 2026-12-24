package com.aistudio.aivideocreator.vdxqtr.data.video

import android.content.ContentValues
import android.content.Context
import android.media.MediaExtractor
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.nio.ByteBuffer

class VideoEditorRepository(private val context: Context) {
    fun durationMs(uri: Uri): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?: throw IllegalArgumentException("تعذر قراءة مدة الفيديو.")
        } finally {
            retriever.release()
        }
    }

    fun trimAndExport(uri: Uri, startMs: Long, endMs: Long): Uri {
        require(startMs >= 0 && endMs > startMs) { "حدد بداية ونهاية صحيحتين للقص." }

        val extractor = MediaExtractor()
        val temporary = File(context.cacheDir, "pixo-trim-${System.currentTimeMillis()}.mp4")
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            extractor.setDataSource(context, uri, null)
            val outputTracks = mutableMapOf<Int, Int>()
            var hasVideo = false
            for (track in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(track)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    outputTracks[track] = track
                    if (mime.startsWith("video/")) hasVideo = true
                }
            }
            require(hasVideo && outputTracks.isNotEmpty()) {
                "الملف المحدد لا يحتوي على مسار فيديو قابل للتحرير."
            }

            muxer = MediaMuxer(temporary.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            outputTracks.keys.toList().forEach { sourceTrack ->
                val targetTrack = muxer.addTrack(extractor.getTrackFormat(sourceTrack))
                outputTracks[sourceTrack] = targetTrack
                extractor.selectTrack(sourceTrack)
            }
            val bufferSize = outputTracks.keys.maxOf { sourceTrack ->
                val format = extractor.getTrackFormat(sourceTrack)
                if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
                } else {
                    8 shl 20
                }
            }.coerceAtLeast(64 * 1024)
            val buffer = ByteBuffer.allocateDirect(bufferSize)

            val requestedStartUs = startMs * 1_000
            val requestedEndUs = endMs * 1_000
            extractor.seekTo(requestedStartUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            muxer.start()
            muxerStarted = true

            var firstSampleTimeUs = -1L
            var writtenSamples = 0
            while (true) {
                val sourceTrack = extractor.sampleTrackIndex
                val sampleTimeUs = extractor.sampleTime
                if (sourceTrack < 0 || sampleTimeUs < 0 || sampleTimeUs > requestedEndUs) break
                if (firstSampleTimeUs < 0) firstSampleTimeUs = sampleTimeUs

                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size > 0) {
                    val info = MediaCodec.BufferInfo().apply {
                        offset = 0
                        this.size = size
                        presentationTimeUs = sampleTimeUs - firstSampleTimeUs
                        flags = extractor.sampleFlags
                    }
                    muxer.writeSampleData(outputTracks.getValue(sourceTrack), buffer, info)
                    writtenSamples++
                }
                if (!extractor.advance()) break
            }

            require(writtenSamples > 0) { "لم توجد إطارات ضمن المدة المختارة." }
            muxer.stop()
            muxerStarted = false
            muxer.release()
            muxer = null
            return publish(temporary)
        } finally {
            if (muxerStarted) {
                try {
                    muxer?.stop()
                } catch (_: RuntimeException) {
                    // Preserve the original export error.
                }
            }
            muxer?.release()
            extractor.release()
            temporary.delete()
        }
    }

    private fun publish(source: File): Uri {
        val fileName = "PixoGI-${System.currentTimeMillis()}.mp4"
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val directory = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
                ?: File(context.filesDir, "Movies")
            if (!directory.exists() && !directory.mkdirs()) {
                throw IllegalStateException("تعذر إنشاء مجلد تصدير الفيديو.")
            }
            val destination = File(directory, fileName)
            source.copyTo(destination, overwrite = true)
            return Uri.fromFile(destination)
        }

        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Pixo GI")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("تعذر إنشاء ملف الفيديو في المعرض.")
        try {
            resolver.openOutputStream(uri)?.use { output ->
                source.inputStream().use { input -> input.copyTo(output) }
            } ?: throw IllegalStateException("تعذر فتح ملف الفيديو للتصدير.")
            val published = ContentValues().apply {
                put(MediaStore.Video.Media.IS_PENDING, 0)
            }
            if (resolver.update(uri, published, null, null) <= 0) {
                throw IllegalStateException("تعذر إتاحة الفيديو في المعرض.")
            }
            return uri
        } catch (exception: Exception) {
            resolver.delete(uri, null, null)
            throw exception
        }
    }
}

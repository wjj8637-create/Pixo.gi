package com.aistudio.aivideocreator.vdxqtr.data.video

import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

class VideoEditorRepository(private val context: Context) {
    fun saveToLibrary(source: File): Uri = publish(source)

    fun listLibrary(): List<Uri> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val directory = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
                ?: File(context.filesDir, "Movies")
            return directory.listFiles { file ->
                file.isFile && file.extension.equals("mp4", ignoreCase = true)
            }?.sortedByDescending(File::lastModified)
                ?.map { file -> Uri.fromFile(file) }
                .orEmpty()
        }

        val videos = mutableListOf<Uri>()
        val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(MediaStore.Video.Media._ID)
        val selection = "${MediaStore.Video.Media.RELATIVE_PATH} = ?"
        val selectionArgs = arrayOf("${Environment.DIRECTORY_MOVIES}/Pixo GI/")
        val sortOrder = "${MediaStore.Video.Media.DATE_ADDED} DESC"
        context.contentResolver.query(
            collection,
            projection,
            selection,
            selectionArgs,
            sortOrder,
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idColumn)
                videos += Uri.withAppendedPath(collection, id.toString())
            }
        }
        return videos
    }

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

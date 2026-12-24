package com.aistudio.aivideocreator.vdxqtr.data.video

import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

private object VideoWorkerState {
    const val PREFERENCES = "pixo_background_work"

    fun veoOperationKey(workId: String) = "veo_operation_$workId"
    fun veoVideoKey(workId: String) = "veo_video_$workId"
    fun exportVideoKey(workId: String) = "export_video_$workId"
}

class VeoGenerationWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val preferences = applicationContext.getSharedPreferences(
            VideoWorkerState.PREFERENCES,
            Context.MODE_PRIVATE,
        )
        val videoKey = VideoWorkerState.veoVideoKey(id.toString())
        val operationKey = VideoWorkerState.veoOperationKey(id.toString())
        val savedVideoUri = preferences.getString(videoKey, null)?.let { Uri.parse(it) }
        if (savedVideoUri != null) {
            val durationMs = withContext(Dispatchers.IO) {
                VideoEditorRepository(applicationContext).durationMs(savedVideoUri)
            }
            return Result.success(
                workDataOf(KEY_VIDEO_URI to savedVideoUri.toString(), KEY_DURATION_MS to durationMs),
            )
        }
        val prompt = inputData.getString(KEY_PROMPT)
            ?: return Result.failure(workDataOf(KEY_ERROR to "وصف الفيديو غير موجود."))
        val aspectRatio = inputData.getString(KEY_ASPECT_RATIO) ?: "16:9"
        val resolution = inputData.getString(KEY_RESOLUTION) ?: "720p"
        val repository = VideoEditorRepository(applicationContext)
        val generator = VeoVideoGenerator(applicationContext)
        var generatedFile: java.io.File? = null

        return try {
            setForeground(foregroundInfo("جارٍ بدء إنشاء فيديو Veo…", GENERATION_NOTIFICATION_ID))
            generatedFile = generator.generate(
                prompt = prompt,
                aspectRatio = aspectRatio,
                resolution = resolution,
                onStatus = { status ->
                    setForegroundAsync(foregroundInfo(status, GENERATION_NOTIFICATION_ID))
                    setProgressAsync(workDataOf(KEY_STATUS to status))
                },
                existingOperationName = preferences.getString(operationKey, null),
                onOperationCreated = { operationName ->
                    if (!preferences.edit().putString(operationKey, operationName).commit()) {
                        throw IOException("تعذر حفظ عملية Veo لاستكمالها بالخلفية.")
                    }
                },
            )
            val completedFile = checkNotNull(generatedFile)
            val videoUri = withContext(Dispatchers.IO) {
                repository.saveToLibrary(completedFile)
            }
            val durationMs = withContext(Dispatchers.IO) { repository.durationMs(videoUri) }
            if (!preferences.edit().putString(videoKey, videoUri.toString()).commit()) {
                throw IOException("تعذر حفظ حالة فيديو Veo.")
            }
            VideoExportNotifier.show(
                applicationContext,
                "اكتمل إنشاء الفيديو",
                "تم حفظ فيديو Veo في مكتبة Pixo GI.",
            )
            Result.success(
                workDataOf(
                    KEY_VIDEO_URI to videoUri.toString(),
                    KEY_DURATION_MS to durationMs,
                ),
            )
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: IOException) {
            val message = exception.message ?: "تعذر الاتصال بخدمة Veo."
            if (preferences.contains(operationKey)) {
                setProgress(workDataOf(KEY_STATUS to "انقطع الاتصال؛ ستُستأنف العملية تلقائياً."))
                VideoExportNotifier.show(
                    applicationContext,
                    "سيُستأنف إنشاء الفيديو",
                    "انقطع الاتصال مؤقتاً؛ ستُعاد المحاولة دون بدء توليد جديد.",
                )
                return Result.retry()
            }
            if (runAttemptCount < MAX_RETRIES) {
                setProgress(workDataOf(KEY_STATUS to "سيُعاد الاتصال بخدمة Veo تلقائياً."))
                VideoExportNotifier.show(
                    applicationContext,
                    "سيُستأنف إنشاء الفيديو",
                    "تعذر الاتصال مؤقتاً؛ ستُعاد المحاولة.",
                )
                return Result.retry()
            }
            VideoExportNotifier.show(applicationContext, "فشل إنشاء الفيديو", message)
            Result.failure(workDataOf(KEY_ERROR to message.take(MAX_ERROR_LENGTH)))
        } catch (exception: Exception) {
            val message = exception.message ?: "تعذر إنشاء الفيديو."
            VideoExportNotifier.show(applicationContext, "فشل إنشاء الفيديو", message)
            Result.failure(workDataOf(KEY_ERROR to message.take(MAX_ERROR_LENGTH)))
        } finally {
            generatedFile?.delete()
        }
    }

    private fun foregroundInfo(message: String, notificationId: Int): ForegroundInfo {
        val notification = VideoExportNotifier.ongoingNotification(
            applicationContext,
            "إنشاء فيديو Veo",
            message,
        )
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            ForegroundInfo(
                notificationId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    companion object {
        const val KEY_PROMPT = "veo_prompt"
        const val KEY_ASPECT_RATIO = "aspect_ratio"
        const val KEY_RESOLUTION = "resolution"
        const val KEY_VIDEO_URI = "video_uri"
        const val KEY_DURATION_MS = "duration_ms"
        const val KEY_STATUS = "status"
        const val KEY_ERROR = "error"
        const val GENERATION_NOTIFICATION_ID = 4102
        private const val MAX_RETRIES = 3
        private const val MAX_ERROR_LENGTH = 2_000
    }
}

class VideoExportWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val preferences = applicationContext.getSharedPreferences(
            VideoWorkerState.PREFERENCES,
            Context.MODE_PRIVATE,
        )
        val resultKey = VideoWorkerState.exportVideoKey(id.toString())
        val savedUri = preferences.getString(resultKey, null)?.let { Uri.parse(it) }
        if (savedUri != null) {
            return Result.success(workDataOf(KEY_EXPORTED_URI to savedUri.toString()))
        }
        val source = inputData.getString(KEY_SOURCE)
            ?.let { Uri.parse(it) }
            ?: return Result.failure(workDataOf(KEY_ERROR to "لم يتم تحديد فيديو للتصدير."))
        val music = inputData.getString(KEY_MUSIC)?.let { Uri.parse(it) }
        return try {
            setForeground(foregroundInfo("جارٍ قص الفيديو وتصديره…"))
            setProgress(workDataOf(KEY_STATUS to "يجري تصدير الفيديو في الخلفية…"))
            val repository = VideoEditorRepository(applicationContext)
            val renderer = LayeredVideoRenderer(applicationContext, repository)
            val result = renderer.render(
                source = source,
                startMs = inputData.getLong(KEY_START_MS, 0),
                endMs = inputData.getLong(KEY_END_MS, 0),
                music = music,
                titleText = inputData.getString(KEY_TITLE).orEmpty(),
                resolution = inputData.getString(KEY_RESOLUTION) ?: "720p",
                aspectRatio = inputData.getString(KEY_ASPECT_RATIO) ?: "9:16",
            )
            if (!preferences.edit().putString(resultKey, result.toString()).commit()) {
                throw IOException("تعذر حفظ حالة التصدير.")
            }
            VideoExportNotifier.show(
                applicationContext,
                "تم تصدير الفيديو",
                "حُفظ الفيديو في المعرض بصيغة MP4.",
            )
            Result.success(workDataOf(KEY_EXPORTED_URI to result.toString()))
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: IOException) {
            val message = exception.message ?: "انقطع الاتصال أثناء تصدير الفيديو."
            if (runAttemptCount < MAX_RETRIES) {
                setProgress(workDataOf(KEY_STATUS to "انقطع الاتصال؛ ستُعاد محاولة التصدير."))
                VideoExportNotifier.show(
                    applicationContext,
                    "سيُستأنف تصدير الفيديو",
                    "حدث انقطاع مؤقت؛ ستُعاد محاولة التصدير.",
                )
                return Result.retry()
            }
            VideoExportNotifier.show(applicationContext, "تعذر تصدير الفيديو", message)
            Result.failure(workDataOf(KEY_ERROR to message.take(MAX_ERROR_LENGTH)))
        } catch (exception: Exception) {
            val message = exception.message ?: "تعذر تصدير الفيديو."
            VideoExportNotifier.show(applicationContext, "تعذر تصدير الفيديو", message)
            Result.failure(workDataOf(KEY_ERROR to message.take(MAX_ERROR_LENGTH)))
        }
    }

    private fun foregroundInfo(message: String): ForegroundInfo {
        val notification = VideoExportNotifier.ongoingNotification(
            applicationContext,
            "تصدير الفيديو",
            message,
        )
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            ForegroundInfo(
                EXPORT_NOTIFICATION_ID,
                notification,
                if (android.os.Build.VERSION.SDK_INT >= 35) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
                } else {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                },
            )
        } else {
            ForegroundInfo(EXPORT_NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val KEY_SOURCE = "source_uri"
        const val KEY_MUSIC = "music_uri"
        const val KEY_START_MS = "start_ms"
        const val KEY_END_MS = "end_ms"
        const val KEY_TITLE = "title_text"
        const val KEY_RESOLUTION = "export_resolution"
        const val KEY_ASPECT_RATIO = "export_aspect_ratio"
        const val KEY_EXPORTED_URI = "exported_uri"
        const val KEY_STATUS = "status"
        const val KEY_ERROR = "error"
        const val EXPORT_NOTIFICATION_ID = 4103
        private const val MAX_RETRIES = 3
        private const val MAX_ERROR_LENGTH = 2_000
    }
}

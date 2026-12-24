package com.aistudio.aivideocreator.vdxqtr.data.video

import android.content.Context
import android.net.Uri
import android.text.SpannableString
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.TextOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.aistudio.aivideocreator.vdxqtr.data.video.VideoEditorRepository
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

class LayeredVideoRenderer(
    private val context: Context,
    private val videoRepository: VideoEditorRepository,
) {
    @OptIn(UnstableApi::class)
    suspend fun render(
        source: Uri,
        startMs: Long,
        endMs: Long,
        music: Uri?,
        titleText: String,
        resolution: String,
        aspectRatio: String,
    ): Uri {
        require(endMs > startMs) { "حدد نطاق قص صالحاً." }
        val sourceDurationMs = withContext(Dispatchers.IO) {
            videoRepository.durationMs(source)
        }
        require(endMs <= sourceDurationMs) { "نهاية القص تتجاوز مدة الفيديو." }

        val clipping = MediaItem.ClippingConfiguration.Builder()
            .setStartPositionMs(startMs)
            .setEndPositionMs(endMs)
            .build()
        val videoItem = EditedMediaItem.Builder(
            MediaItem.Builder().setUri(source).setClippingConfiguration(clipping).build(),
        )
            .setEffects(Effects(emptyList(), titleEffects(titleText)))
            .build()
        val sequences = mutableListOf(
            EditedMediaItemSequence.Builder(listOf(videoItem)).build(),
        )

        if (music != null) {
            val musicDurationMs = withContext(Dispatchers.IO) {
                videoRepository.durationMs(music)
            }
            val musicItem = EditedMediaItem.Builder(
                MediaItem.Builder()
                    .setUri(music)
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setEndPositionMs(minOf(musicDurationMs, endMs - startMs))
                            .build(),
                    )
                    .build(),
            )
                .setRemoveVideo(true)
                .build()
            sequences += EditedMediaItemSequence.Builder(listOf(musicItem)).build()
        }

        val (width, height) = outputDimensions(resolution, aspectRatio)
        val composition = Composition.Builder(sequences)
            .setEffects(
                Effects(
                    emptyList(),
                    listOf(
                        Presentation.createForWidthAndHeight(
                            width,
                            height,
                            Presentation.LAYOUT_SCALE_TO_FIT,
                        ),
                    ),
                ),
            )
            .build()
        val output = withContext(Dispatchers.IO) {
            File.createTempFile("pixo-layered-", ".mp4", context.cacheDir)
        }

        try {
            withContext(Dispatchers.Main.immediate) {
                suspendCancellableCoroutine { continuation ->
                    val transformer = Transformer.Builder(context)
                        .addListener(
                            object : Transformer.Listener {
                                override fun onCompleted(
                                    composition: Composition,
                                    exportResult: ExportResult,
                                ) {
                                    if (continuation.isActive) continuation.resume(Unit)
                                }

                                override fun onError(
                                    composition: Composition,
                                    exportResult: ExportResult,
                                    exportException: ExportException,
                                ) {
                                    if (continuation.isActive) {
                                        continuation.resumeWithException(exportException)
                                    }
                                }
                            },
                        )
                        .build()
                    continuation.invokeOnCancellation { transformer.cancel() }
                    transformer.start(composition, output.absolutePath)
                }
            }
            return withContext(Dispatchers.IO) {
                videoRepository.saveToLibrary(output)
            }
        } finally {
            output.delete()
        }
    }

    @OptIn(UnstableApi::class)
    private fun titleEffects(text: String): List<Effect> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        val textOverlay = TextOverlay.createStaticTextOverlay(SpannableString(trimmed))
        return listOf(OverlayEffect(listOf(textOverlay)))
    }

    private fun outputDimensions(resolution: String, aspectRatio: String): Pair<Int, Int> {
        val height = when (resolution) {
            "144p" -> 144
            "240p" -> 240
            "720p" -> 720
            "1080p" -> 1080
            else -> throw IllegalArgumentException("دقة تصدير غير مدعومة.")
        }
        val portrait = aspectRatio == "9:16"
        val width = when (height) {
            144 -> if (portrait) 144 else 256
            240 -> if (portrait) 240 else 426
            720 -> if (portrait) 720 else 1_280
            else -> if (portrait) 1_080 else 1_920
        }
        return width to if (portrait) width * 16 / 9 else height
    }
}

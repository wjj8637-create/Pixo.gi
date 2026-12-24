package com.aistudio.aivideocreator.vdxqtr.ui.screens

import android.app.Application
import android.net.Uri
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aistudio.aivideocreator.vdxqtr.R
import com.aistudio.aivideocreator.vdxqtr.data.ai.AiProvider
import com.aistudio.aivideocreator.vdxqtr.data.ai.AiRepository
import com.aistudio.aivideocreator.vdxqtr.data.repository.PixoProject
import com.aistudio.aivideocreator.vdxqtr.data.repository.PixoProjectRepository
import com.aistudio.aivideocreator.vdxqtr.data.video.VideoEditorRepository
import com.aistudio.aivideocreator.vdxqtr.data.video.VideoExportNotifier
import com.aistudio.aivideocreator.vdxqtr.data.video.LayeredVideoRenderer
import com.aistudio.aivideocreator.vdxqtr.data.video.VeoVideoGenerator
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val STUDIO_SECTIONS = listOf(
    "مشاريع عامة",
    "كتابة السيناريو",
    "بناء الشخصيات",
    "وثائقيات",
    "أفلام قصيرة",
    "إعلانات",
    "محتوى اجتماعي",
    "تعليم",
    "بودكاست",
    "قصص",
)

sealed interface HomeUiState {
    data object Loading : HomeUiState
    data class Error(val message: String) : HomeUiState
    data class Success(val projects: List<PixoProject>) : HomeUiState
}

class HomeViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = PixoProjectRepository(application)
    private val aiRepository = AiRepository(application)
    private val videoRepository = VideoEditorRepository(application)
    private val videoRenderer = LayeredVideoRenderer(application, videoRepository)
    private val veoVideoGenerator = VeoVideoGenerator(application)
    private val mutableUiState = MutableStateFlow<HomeUiState>(HomeUiState.Loading)
    val uiState = mutableUiState.asStateFlow()
    private val mutableAiProvider = MutableStateFlow(AiProvider.GEMINI)
    val aiProvider = mutableAiProvider.asStateFlow()
    private val mutableAiKey = MutableStateFlow("")
    val aiKey = mutableAiKey.asStateFlow()
    private val mutableAiEndpoint = MutableStateFlow("")
    val aiEndpoint = mutableAiEndpoint.asStateFlow()
    private val mutableGeneratedText = MutableStateFlow("")
    val generatedText = mutableGeneratedText.asStateFlow()
    private val mutableAiLoading = MutableStateFlow(false)
    val aiLoading = mutableAiLoading.asStateFlow()
    private val mutableAiError = MutableStateFlow("")
    val aiError = mutableAiError.asStateFlow()
    private val mutableVideoState = MutableStateFlow(VideoEditorUiState())
    val videoState = mutableVideoState.asStateFlow()
    private val mutableVideoGenerationState = MutableStateFlow(VideoGenerationUiState())
    val videoGenerationState = mutableVideoGenerationState.asStateFlow()

    init {
        refreshVideoLibrary()
    }

    fun refreshVideoLibrary() {
        viewModelScope.launch {
            val videos = withContext(Dispatchers.IO) { videoRepository.listLibrary() }
            mutableVideoState.value = mutableVideoState.value.copy(library = videos)
        }
    }

    fun selectVideo(uri: Uri) {
        viewModelScope.launch {
            val current = mutableVideoState.value
            val loadingState = current.copy(
                selectedUri = uri,
                durationMs = 0,
                startMs = 0,
                endMs = 0,
                isLoading = true,
                error = null,
                exportedUri = null,
            )
            mutableVideoState.value = loadingState
            try {
                val duration = withContext(Dispatchers.IO) {
                    videoRepository.durationMs(uri)
                }
                if (duration <= 0) throw IllegalArgumentException("مدة الفيديو غير صالحة.")
                mutableVideoState.value = loadingState.copy(
                    selectedUri = uri,
                    durationMs = duration,
                    startMs = 0,
                    endMs = duration,
                    isLoading = false,
                )
            } catch (exception: Exception) {
                mutableVideoState.value = loadingState.copy(
                    selectedUri = uri,
                    isLoading = false,
                    error = exception.message ?: "تعذر فتح الفيديو.",
                )
            }
        }
    }

    fun updateVideoTrim(startMs: Long, endMs: Long) {
        val current = mutableVideoState.value
        if (startMs >= 0 && endMs > startMs && endMs <= current.durationMs) {
            mutableVideoState.value = current.copy(
                startMs = startMs,
                endMs = endMs,
                exportedUri = null,
            )
        }
    }

    fun updateVideoLayer(
        titleText: String,
        musicUri: Uri?,
        resolution: String,
        aspectRatio: String,
    ) {
        mutableVideoState.value = mutableVideoState.value.copy(
            titleText = titleText,
            musicUri = musicUri,
            resolution = resolution,
            aspectRatio = aspectRatio,
            exportedUri = null,
        )
    }

    fun generateVideo(prompt: String, aspectRatio: String, resolution: String) {
        if (mutableAiProvider.value != AiProvider.GEMINI) {
            mutableVideoGenerationState.value = VideoGenerationUiState(
                error = "اختر Google Gemini وأدخل مفتاحه لتوليد الفيديو عبر Veo.",
            )
            return
        }
        val apiKey = mutableAiKey.value
        if (apiKey.isBlank()) {
            mutableVideoGenerationState.value = VideoGenerationUiState(
                error = "أدخل مفتاح Gemini صالحاً قبل توليد الفيديو.",
            )
            return
        }
        viewModelScope.launch {
            mutableVideoGenerationState.value = VideoGenerationUiState(
                isGenerating = true,
                status = "جارٍ إعداد طلب Veo…",
            )
            VideoExportNotifier.show(
                getApplication(),
                "بدأ إنشاء فيديو",
                "يجري Veo إنشاء الفيديو. قد يستغرق ذلك عدة دقائق.",
            )
            try {
                val generatedFile = veoVideoGenerator.generate(
                    apiKey = apiKey,
                    prompt = prompt,
                    aspectRatio = aspectRatio,
                    resolution = if (resolution == "1080p") "1080p" else "720p",
                    onStatus = { status ->
                        mutableVideoGenerationState.value =
                            mutableVideoGenerationState.value.copy(status = status)
                    },
                )
                try {
                    val generatedUri = withContext(Dispatchers.IO) {
                        videoRepository.saveToLibrary(generatedFile)
                    }
                    generatedFile.delete()
                    val duration = withContext(Dispatchers.IO) {
                        videoRepository.durationMs(generatedUri)
                    }
                    val videos = withContext(Dispatchers.IO) {
                        videoRepository.listLibrary()
                    }
                    mutableVideoState.value = mutableVideoState.value.copy(
                        selectedUri = generatedUri,
                        durationMs = duration,
                        startMs = 0,
                        endMs = duration,
                        library = videos,
                        exportedUri = generatedUri,
                        error = null,
                    )
                    mutableVideoGenerationState.value = VideoGenerationUiState(
                        resultUri = generatedUri,
                        status = "اكتمل الفيديو وأُضيف إلى المكتبة.",
                    )
                    VideoExportNotifier.show(
                        getApplication(),
                        "اكتمل إنشاء الفيديو",
                        "تم حفظ فيديو Veo في مكتبة Pixo GI.",
                    )
                } finally {
                    generatedFile.delete()
                }
            } catch (exception: Exception) {
                val message = exception.message ?: "تعذر إنشاء الفيديو."
                mutableVideoGenerationState.value = VideoGenerationUiState(error = message)
                VideoExportNotifier.show(getApplication(), "فشل إنشاء الفيديو", message)
            }
        }
    }

    fun exportTrimmedVideo() {
        val current = mutableVideoState.value
        val uri = current.selectedUri ?: return
        viewModelScope.launch {
            mutableVideoState.value = current.copy(isExporting = true, error = null, exportedUri = null)
            VideoExportNotifier.show(
                getApplication(),
                "جارٍ تصدير الفيديو",
                "يجري قص المقطع وإنشاء ملف MP4.",
            )
            try {
                val exported = videoRenderer.render(
                    source = uri,
                    startMs = current.startMs,
                    endMs = current.endMs,
                    music = current.musicUri,
                    titleText = current.titleText,
                    resolution = current.resolution,
                    aspectRatio = current.aspectRatio,
                )
                val videos = withContext(Dispatchers.IO) { videoRepository.listLibrary() }
                VideoExportNotifier.show(
                    getApplication(),
                    "تم تصدير الفيديو",
                    "حُفظ الفيديو في المعرض بصيغة MP4.",
                )
                mutableVideoState.value = current.copy(exportedUri = exported, library = videos)
            } catch (exception: Exception) {
                val message = exception.message ?: "تعذر تصدير الفيديو."
                VideoExportNotifier.show(getApplication(), "تعذر تصدير الفيديو", message)
                mutableVideoState.value = current.copy(
                    error = message,
                )
            }
        }
    }

    init {
        val config = aiRepository.loadConfig()
        mutableAiProvider.value = config.first
        mutableAiKey.value = config.second
        mutableAiEndpoint.value = config.third
        load()
    }

    fun saveAiConfig(provider: AiProvider, apiKey: String, endpoint: String) {
        mutableAiProvider.value = provider
        mutableAiKey.value = apiKey
        mutableAiEndpoint.value = endpoint
        aiRepository.saveConfig(provider, apiKey, endpoint)
    }

    fun selectAiProvider(provider: AiProvider) {
        mutableAiProvider.value = provider
        mutableAiKey.value = aiRepository.loadApiKey(provider)
        aiRepository.saveConfig(provider, mutableAiKey.value, mutableAiEndpoint.value)
    }

    fun generate(prompt: String, aspectRatio: String, tier: String, category: String) {
        if (prompt.isBlank()) {
            mutableAiError.value = "أدخل وصفاً للمشروع قبل تشغيل الذكاء الاصطناعي."
            return
        }
        viewModelScope.launch {
            mutableAiLoading.value = true
            mutableAiError.value = ""
            try {
                val enhancedPrompt =
                            "$prompt\nنوع القسم: $category\nالأبعاد: $aspectRatio\nالمستوى الإبداعي: $tier"
                val result = aiRepository.generate(
                    enhancedPrompt,
                    mutableAiProvider.value,
                    mutableAiKey.value,
                    mutableAiEndpoint.value,
                    tier,
                )
                mutableGeneratedText.value = result.text
            } catch (exception: Exception) {
                mutableAiError.value = exception.message
                    ?: "تعذر الاتصال بمزود الذكاء الاصطناعي."
            } finally {
                mutableAiLoading.value = false
            }
        }
    }

    fun retry() {
        load()
    }

    private fun load() {
        viewModelScope.launch {
            mutableUiState.value = HomeUiState.Loading
            try {
                mutableUiState.value = HomeUiState.Success(repository.listProjects())
            } catch (exception: IOException) {
                mutableUiState.value = HomeUiState.Error(
                    exception.message ?: "حدث خطأ أثناء تحميل بيانات الاستوديو.",
                )
            }
        }
    }

    fun saveProject(
        id: String?,
        title: String,
        prompt: String,
        aspectRatio: String,
        tier: String,
        category: String,
        generatedContent: String,
    ): Boolean {
        if (title.trim().isEmpty() || prompt.trim().isEmpty()) {
            mutableUiState.value = HomeUiState.Error("أدخل عنواناً ووصفاً للمشروع.")
            return false
        }
        return try {
            repository.saveProject(
                id,
                title,
                prompt,
                aspectRatio,
                tier,
                category,
                generatedContent,
            )
            load()
            true
        } catch (exception: IOException) {
            mutableUiState.value = HomeUiState.Error(
                exception.message ?: "تعذر حفظ المشروع.",
            )
            false
        }
    }

    fun deleteProject(projectId: String) {
        viewModelScope.launch {
            try {
                if (!repository.deleteProject(projectId)) {
                    throw IOException("تعذر حذف المشروع.")
                }
                mutableUiState.value = HomeUiState.Success(repository.listProjects())
            } catch (exception: IOException) {
                mutableUiState.value = HomeUiState.Error("تعذر حذف المشروع.")
            }
        }
    }
}

data class VideoEditorUiState(
    val selectedUri: Uri? = null,
    val library: List<Uri> = emptyList(),
    val durationMs: Long = 0,
    val startMs: Long = 0,
    val endMs: Long = 0,
    val musicUri: Uri? = null,
    val titleText: String = "",
    val resolution: String = "720p",
    val aspectRatio: String = "9:16",
    val isLoading: Boolean = false,
    val isExporting: Boolean = false,
    val exportedUri: Uri? = null,
    val error: String? = null,
)

data class VideoGenerationUiState(
    val isGenerating: Boolean = false,
    val status: String? = null,
    val resultUri: Uri? = null,
    val error: String? = null,
)

@Composable
fun HomeScreen(
    viewModel: HomeViewModel = viewModel(),
) {
    val context = LocalContext.current
    val videoState by viewModel.videoState.collectAsState()
    val videoGenerationState by viewModel.videoGenerationState.collectAsState()
    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            } catch (_: SecurityException) {
                // Some document providers grant access only for the current session.
            }
            viewModel.selectVideo(uri)
        }
    }
    val musicPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            } catch (_: SecurityException) {
                // Some document providers grant access only for the current session.
            }
            viewModel.updateVideoLayer(
                videoState.titleText,
                uri,
                videoState.resolution,
                videoState.aspectRatio,
            )
        }
    }
    var pendingNotificationAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val notificationPermission = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        pendingNotificationAction?.invoke()
        pendingNotificationAction = null
    }
    val withNotificationPermission: (() -> Unit) -> Unit = { action ->
        if (
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS,
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            pendingNotificationAction = action
            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else {
            action()
        }
    }
    val uiState by viewModel.uiState.collectAsState()
    val aiProvider by viewModel.aiProvider.collectAsState()
    val aiKey by viewModel.aiKey.collectAsState()
    val aiEndpoint by viewModel.aiEndpoint.collectAsState()
    val aiLoading by viewModel.aiLoading.collectAsState()
    val aiError by viewModel.aiError.collectAsState()
    val generatedText by viewModel.generatedText.collectAsState()

    Scaffold { contentPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding)
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            when (val state = uiState) {
                HomeUiState.Loading -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        CircularProgressIndicator()
                        Text(stringResource(R.string.home_loading))
                    }
                }

                is HomeUiState.Error -> {
                    HomeMessageCard(
                        title = stringResource(R.string.home_error_title),
                        message = state.message,
                        actionLabel = stringResource(R.string.home_retry),
                        onAction = viewModel::retry,
                    )
                }

                is HomeUiState.Success -> {
                    StudioWorkspace(
                        projects = state.projects,
                        onSave = viewModel::saveProject,
                        onDelete = viewModel::deleteProject,
                        aiProvider = aiProvider,
                        aiKey = aiKey,
                        aiEndpoint = aiEndpoint,
                        aiLoading = aiLoading,
                        aiError = aiError,
                        generatedText = generatedText,
                        videoState = videoState,
                        videoGenerationState = videoGenerationState,
                        onSaveAiConfig = viewModel::saveAiConfig,
                        onSelectAiProvider = viewModel::selectAiProvider,
                        onGenerate = viewModel::generate,
                        onPickVideo = { videoPicker.launch(arrayOf("video/*")) },
                        onPickMusic = { musicPicker.launch(arrayOf("audio/*")) },
                        onSelectLibraryVideo = viewModel::selectVideo,
                        onVideoLayerChange = viewModel::updateVideoLayer,
                        onVideoTrimChange = viewModel::updateVideoTrim,
                        onExportVideo = {
                            withNotificationPermission(viewModel::exportTrimmedVideo)
                        },
                        onGenerateVideo = { prompt, ratio, resolution ->
                            withNotificationPermission {
                                viewModel.generateVideo(prompt, ratio, resolution)
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeMessageCard(
    title: String,
    message: String,
    actionLabel: String?,
    onAction: (() -> Unit)?,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall)
            Text(message, style = MaterialTheme.typography.bodyLarge)
            if (actionLabel != null && onAction != null) {
                Button(onClick = onAction) {
                    Text(actionLabel)
                }
            }
        }
    }
}

@Composable
private fun VideoGenerationCard(
    state: VideoGenerationUiState,
    onGenerate: (String, String, String) -> Unit,
) {
    var prompt by remember { mutableStateOf("") }
    var aspectRatio by remember { mutableStateOf("16:9") }
    var resolution by remember { mutableStateOf("720p") }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("توليد فيديو بالذكاء الاصطناعي", style = MaterialTheme.typography.titleLarge)
            Text(
                "يستخدم Google Veo 3.1 عبر مفتاح Gemini المحفوظ. يتطلب حسابًا مؤهلاً وقد تُطبق رسوم استخدام من Google.",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it },
                label = { Text("وصف الفيديو المطلوب") },
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
            Text("نسبة الأبعاد")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("16:9", "9:16").forEach { ratio ->
                    AssistChip(
                        onClick = { aspectRatio = ratio },
                        label = { Text(ratio) },
                    )
                }
            }
            Text("دقة التوليد")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("720p", "1080p").forEach { option ->
                    AssistChip(
                        onClick = { resolution = option },
                        label = { Text(option) },
                    )
                }
            }
            Button(
                onClick = { onGenerate(prompt, aspectRatio, resolution) },
                enabled = !state.isGenerating && prompt.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (state.isGenerating) {
                    CircularProgressIndicator(modifier = Modifier.padding(end = 8.dp))
                }
                Text(if (state.isGenerating) "ينشئ Veo الفيديو…" else "إنشاء فيديو")
            }
            state.status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
private fun VideoEditorCard(
    state: VideoEditorUiState,
    onPickVideo: () -> Unit,
    onPickMusic: () -> Unit,
    onSelectLibraryVideo: (Uri) -> Unit,
    onLayerChange: (String, Uri?, String, String) -> Unit,
    onTrimChange: (Long, Long) -> Unit,
    onExport: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("محرر الفيديو", style = MaterialTheme.typography.titleLarge)
            Text(
                "مكتبة مخرجات Pixo، وقص مع طبقة عنوان وموسيقى، ثم تصدير MP4 بالدقة المختارة.",
                style = MaterialTheme.typography.bodySmall,
            )
            if (state.library.isNotEmpty()) {
                Text("مكتبة الفيديو (${state.library.size})")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(state.library) { libraryUri ->
                        AssistChip(
                            onClick = { onSelectLibraryVideo(libraryUri) },
                            label = {
                                Text(libraryUri.lastPathSegment?.takeLast(14) ?: "فيديو محفوظ")
                            },
                        )
                    }
                }
            }
            Button(onClick = onPickVideo, modifier = Modifier.fillMaxWidth()) {
                Text(if (state.selectedUri == null) "استيراد فيديو" else "اختيار فيديو آخر")
            }
            if (state.isLoading) {
                CircularProgressIndicator()
            }
            val uri = state.selectedUri
            if (uri != null && state.durationMs > 0) {
                val videoView = remember(uri) { mutableStateOf<VideoView?>(null) }
                DisposableEffect(uri) {
                    onDispose { videoView.value?.stopPlayback() }
                }
                AndroidView(
                    factory = { context ->
                        VideoView(context).also { view ->
                            videoView.value = view
                            view.setOnPreparedListener { player ->
                                player.isLooping = true
                                player.start()
                            }
                            view.setVideoURI(uri)
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                )
                Text(
                    "حدّد الجزء: ${formatVideoTime(state.startMs)} — ${formatVideoTime(state.endMs)}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                RangeSlider(
                    value = state.startMs.toFloat()..state.endMs.toFloat(),
                    onValueChange = { range ->
                        onTrimChange(range.start.toLong(), range.endInclusive.toLong())
                    },
                    valueRange = 0f..state.durationMs.toFloat(),
                    steps = 0,
                )
                OutlinedTextField(
                    value = state.titleText,
                    onValueChange = {
                        onLayerChange(it, state.musicUri, state.resolution, state.aspectRatio)
                    },
                    label = { Text("طبقة نص على الفيديو") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(onClick = onPickMusic, modifier = Modifier.fillMaxWidth()) {
                    Text(if (state.musicUri == null) "إضافة طبقة موسيقى" else "تغيير الموسيقى")
                }
                state.musicUri?.let {
                    Text("تم اختيار ملف موسيقى.", style = MaterialTheme.typography.bodySmall)
                }
                Text("دقة التصدير")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("144p", "240p", "720p", "1080p").forEach { option ->
                        AssistChip(
                            onClick = {
                                onLayerChange(
                                    state.titleText,
                                    state.musicUri,
                                    option,
                                    state.aspectRatio,
                                )
                            },
                            label = { Text(option) },
                        )
                    }
                }
                Text("نسبة الأبعاد")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("16:9", "9:16").forEach { option ->
                        AssistChip(
                            onClick = {
                                onLayerChange(
                                    state.titleText,
                                    state.musicUri,
                                    state.resolution,
                                    option,
                                )
                            },
                            label = { Text(option) },
                        )
                    }
                }
                Button(
                    onClick = onExport,
                    enabled = !state.isExporting && state.endMs > state.startMs,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (state.isExporting) {
                        CircularProgressIndicator(modifier = Modifier.padding(end = 8.dp))
                    }
                    Text(if (state.isExporting) "جارٍ تصدير الفيديو…" else "قص وتصدير MP4")
                }
            }
            state.error?.let { error ->
                Text(error, color = MaterialTheme.colorScheme.error)
            }
            state.exportedUri?.let { exportedUri ->
                Text(
                    "تم تصدير الفيديو: $exportedUri",
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

private fun formatVideoTime(timeMs: Long): String {
    val totalSeconds = timeMs.coerceAtLeast(0) / 1_000
    return "%02d:%02d".format(totalSeconds / 60, totalSeconds % 60)
}

@Composable
private fun StudioWorkspace(
    projects: List<PixoProject>,
    onSave: (String?, String, String, String, String, String, String) -> Boolean,
    onDelete: (String) -> Unit,
    aiProvider: AiProvider,
    aiKey: String,
    aiEndpoint: String,
    aiLoading: Boolean,
    aiError: String,
    generatedText: String,
    videoState: VideoEditorUiState,
    videoGenerationState: VideoGenerationUiState,
    onSaveAiConfig: (AiProvider, String, String) -> Unit,
    onSelectAiProvider: (AiProvider) -> Unit,
    onGenerate: (String, String, String, String) -> Unit,
    onPickVideo: () -> Unit,
    onPickMusic: () -> Unit,
    onSelectLibraryVideo: (Uri) -> Unit,
    onVideoLayerChange: (String, Uri?, String, String) -> Unit,
    onVideoTrimChange: (Long, Long) -> Unit,
    onExportVideo: () -> Unit,
    onGenerateVideo: (String, String, String) -> Unit,
) {
    var editingId by remember { mutableStateOf<String?>(null) }
    var title by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var aspectRatio by remember { mutableStateOf("9:16") }
    var tier by remember { mutableStateOf("Fast") }
    var category by remember { mutableStateOf(STUDIO_SECTIONS.first()) }
    var statusMessage by remember { mutableStateOf("") }
    var selectedProvider by remember(aiProvider) { mutableStateOf(aiProvider) }
    var apiKey by remember(aiKey) { mutableStateOf(aiKey) }
    var customEndpoint by remember(aiEndpoint) { mutableStateOf(aiEndpoint) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                text = "استوديو Pixo GI",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "أنشئ مشروعاً واحفظه محلياً على هذا الجهاز.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )
        }
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("عنوان المشروع") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        label = { Text("الوصف الإبداعي") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 4,
                    )
                    Text("القسم", style = MaterialTheme.typography.labelLarge)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(STUDIO_SECTIONS) { option ->
                            AssistChip(
                                onClick = { category = option },
                                label = { Text(option) },
                            )
                        }
                    }
                    Text("مزود الذكاء الاصطناعي", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AiProvider.entries.forEach { provider ->
                            AssistChip(
                                onClick = {
                                    selectedProvider = provider
                                    onSelectAiProvider(provider)
                                    apiKey = ""
                                },
                                label = { Text(provider.label) },
                            )
                        }
                    }
                    if (selectedProvider != AiProvider.CUSTOM) {
                        OutlinedTextField(
                            value = apiKey,
                            onValueChange = { apiKey = it },
                            label = { Text("مفتاح API") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        OutlinedTextField(
                            value = customEndpoint,
                            onValueChange = { customEndpoint = it },
                            label = { Text("عنوان واجهة API المخصصة") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = apiKey,
                            onValueChange = { apiKey = it },
                            label = { Text("مفتاح API اختياري") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Button(
                        onClick = {
                            onSaveAiConfig(selectedProvider, apiKey, customEndpoint)
                            onGenerate(prompt, aspectRatio, tier, category)
                        },
                        enabled = !aiLoading,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (aiLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.padding(end = 8.dp),
                            )
                        }
                        Text(if (aiLoading) "يجري الإبداع…" else "توليد بالإبداع الاصطناعي")
                    }
                    if (aiError.isNotEmpty()) {
                        Text(
                            aiError,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (generatedText.isNotEmpty()) {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("النتيجة الإبداعية", fontWeight = FontWeight.Bold)
                                Text(generatedText)
                            }
                        }
                    }
                    Text("الأبعاد", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("9:16", "16:9", "1:1", "21:9").forEach { option ->
                            AssistChip(
                                onClick = { aspectRatio = option },
                                label = { Text(option) },
                            )
                        }
                    }
                    Text("مستوى GI", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            "Fast" to "Fast",
                            "Pro" to "Pro",
                            "Ultra" to "Ultra",
                        ).forEach { (option, label) ->
                            AssistChip(
                                onClick = { tier = option },
                                label = { Text(label) },
                            )
                        }
                    }
                    Button(
                        onClick = {
                            val saved = onSave(
                                editingId,
                                title,
                                prompt,
                                aspectRatio,
                                tier,
                                category,
                                generatedText,
                            )
                            statusMessage =
                                if (saved) "تم حفظ المشروع محلياً." else "تعذر حفظ المشروع."
                            if (saved) {
                                title = ""
                                prompt = ""
                                editingId = null
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (editingId == null) "حفظ المشروع" else "تحديث المشروع")
                    }
                    if (statusMessage.isNotEmpty()) {
                        Text(statusMessage, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        item {
            VideoGenerationCard(
                state = videoGenerationState,
                onGenerate = { videoPrompt, ratio, resolution ->
                    onSaveAiConfig(selectedProvider, apiKey, customEndpoint)
                    onGenerateVideo(videoPrompt, ratio, resolution)
                },
            )
        }
        item {
            VideoEditorCard(
                state = videoState,
                onPickVideo = onPickVideo,
                onPickMusic = onPickMusic,
                onSelectLibraryVideo = onSelectLibraryVideo,
                onLayerChange = onVideoLayerChange,
                onTrimChange = onVideoTrimChange,
                onExport = onExportVideo,
            )
        }
        item {
            Text(
                text = "المشاريع المحفوظة (${projects.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        }
        if (projects.isEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "لا توجد مشاريع محفوظة بعد.",
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        } else {
            items(projects, key = PixoProject::id) { project ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(project.title, fontWeight = FontWeight.Bold)
                        Text(project.category, style = MaterialTheme.typography.labelMedium)
                        Text(project.prompt)
                        if (project.generatedContent.isNotBlank()) {
                            Text(
                                project.generatedContent,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 5,
                            )
                        }
                        Text(
                            "${project.aspectRatio} · GI ${project.tier}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                editingId = project.id
                                title = project.title
                                prompt = project.prompt
                                aspectRatio = project.aspectRatio
                                tier = project.tier
                                category = project.category
                            }) {
                                Text("فتح")
                            }
                            Button(onClick = { onDelete(project.id) }) {
                                Text("حذف")
                            }
                        }
                    }
                }
            }
        }
    }
}

package com.aistudio.aivideocreator.vdxqtr.ui.screens

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aistudio.aivideocreator.vdxqtr.R
import com.aistudio.aivideocreator.vdxqtr.data.ai.AiProvider
import com.aistudio.aivideocreator.vdxqtr.data.ai.AiRepository
import com.aistudio.aivideocreator.vdxqtr.data.repository.PixoProject
import com.aistudio.aivideocreator.vdxqtr.data.repository.PixoProjectRepository
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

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

@Composable
fun HomeScreen(
    viewModel: HomeViewModel = viewModel(),
) {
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
                        onSaveAiConfig = viewModel::saveAiConfig,
                        onSelectAiProvider = viewModel::selectAiProvider,
                        onGenerate = viewModel::generate,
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
    onSaveAiConfig: (AiProvider, String, String) -> Unit,
    onSelectAiProvider: (AiProvider) -> Unit,
    onGenerate: (String, String, String, String) -> Unit,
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

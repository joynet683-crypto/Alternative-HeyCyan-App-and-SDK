package com.fersaiyan.cyanbridge.ai.live

import android.os.Bundle
import android.widget.Toast
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.fersaiyan.cyanbridge.plugins.settings.PluginFieldLabel
import com.fersaiyan.cyanbridge.plugins.settings.PluginFilterChip
import com.fersaiyan.cyanbridge.plugins.settings.PluginSettingsCard
import com.fersaiyan.cyanbridge.plugins.settings.PluginSettingsScaffold
import com.fersaiyan.cyanbridge.plugins.settings.PluginSettingsSectionTitle
import com.fersaiyan.cyanbridge.plugins.settings.PluginSwitchRow
import com.fersaiyan.cyanbridge.ui.nav.AppRoute
import com.fersaiyan.cyanbridge.ui.nav.NavScreen
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings → Gemini 직접 연결: paste a personal Google AI Studio key (`AQ.…` auth key or the older
 * `AIza…` standard key), choose the Live model,
 * test the connection with real latencies, and start a phone-only voice session.
 *
 * The key is stored in the app's encrypted preferences and only ever leaves the device in a request
 * to generativelanguage.googleapis.com; this screen shows a masked form of it and never the key.
 */
class GeminiDirectDestination : NavScreen() {

    private data class ScreenState(
        val keySaved: Boolean = false,
        val maskedKey: String = "",
        val enabled: Boolean = false,
        val liveModel: String = "gemini-4-live",
        val questionModel: String = "gemini-3.5-flash-lite",
        val testing: Boolean = false,
        val testOk: Boolean? = null,
        val testMessage: String = "",
        val testDetail: String = "",
        val lastTestLine: String = "",
        val assistantEnabled: Boolean = false,
        val assistantModeId: String = AssistantMode.DEFAULT.id,
        val assistantFeedback: Boolean = true,
        val assistantGating: Boolean = true,
        val memoCount: Int = 0,
        val memoFolder: String = "",
        val lastMemoPath: String = "",
        val shortsCount: Int = 0,
        val shortsFolder: String = "",
    )

    private var screen by mutableStateOf(ScreenState())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        refresh()
        setContent { GeminiDirectScreen() }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val context = applicationContext
        val last = GeminiDirectPrefs.lastTest(context)
        val documents = W630DocumentStore(context)
        screen = screen.copy(
            keySaved = GeminiDirectPrefs.hasKey(context),
            maskedKey = GeminiDirectPrefs.maskedKey(context),
            enabled = GeminiDirectPrefs.isEnabled(context),
            liveModel = GeminiDirectPrefs.liveModel(context),
            questionModel = GeminiDirectPrefs.questionModel(context),
            lastTestLine = last?.let {
                val at = SimpleDateFormat("MM.dd HH:mm", Locale.getDefault()).format(Date(it.atMs))
                val parts = buildList {
                    add("$at")
                    add(it.model)
                    if (it.setupMs > 0) add("준비 ${it.setupMs}ms")
                    if (it.firstAudioMs > 0) add("첫 음성 ${it.firstAudioMs}ms")
                }
                "마지막 테스트: " + parts.joinToString(" · ")
            }.orEmpty(),
            assistantEnabled = AssistantSecretary.isEnabled(context),
            assistantModeId = AssistantSecretary.mode(context).id,
            assistantFeedback = AssistantSecretary.feedbackEnabled(context),
            assistantGating = AssistantSecretary.frameGatingEnabled(context),
            memoCount = AssistantSecretary.memoCount(context),
            memoFolder = documents.memoFolderLabel(),
            lastMemoPath = AssistantSecretary.lastMemoPath(context),
            shortsCount = AssistantSecretary.shortsCount(context),
            shortsFolder = documents.shortsFolderLabel(),
        )
    }

    private fun setAssistantEnabled(enabled: Boolean) {
        AssistantSecretary.setEnabled(applicationContext, enabled)
        refresh()
    }

    private fun setAssistantMode(mode: AssistantMode) {
        AssistantSecretary.setMode(applicationContext, mode)
        refresh()
    }

    private fun assistantModeHelp(mode: AssistantMode): String = when (mode) {
        AssistantMode.DEFAULT -> "묻는 말에만 2문장으로 답하고, 메모·영상 트리거를 기다립니다."
        AssistantMode.INSPECTION -> "장비·절차를 관찰하다 순서 누락·이상 징후·위험만 먼저 짧게 알립니다."
        AssistantMode.PASSIVE -> "부를 때까지 말하지 않고 조용히 기록만 남깁니다. 비프음도 무음입니다."
    }

    /** Writes one real memo, so the Documents path can be checked before the glasses arrive. */
    private fun writeTestMemo() {
        lifecycleScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    MemoryLogWriter(applicationContext).save(
                        summary = "AI 비서관 메모 저장 테스트",
                        keyPoints = listOf(
                            "설정 화면에서 저장한 테스트 메모입니다.",
                            "Obsidian 보관함에 W630_Memos 폴더를 추가하면 바로 읽힙니다.",
                        ),
                        category = "테스트",
                        userIntent = "메모 저장 경로 확인",
                        transcript = "",
                        modelReply = "",
                    )
                }
            }
            outcome.onSuccess { saved ->
                AssistantSecretary.recordMemoSaved(applicationContext, saved.markdownPath)
                refresh()
                Toast.makeText(this@GeminiDirectDestination, "저장: ${saved.markdownPath}", Toast.LENGTH_LONG).show()
            }.onFailure { error ->
                Toast.makeText(this@GeminiDirectDestination, "저장 실패: ${error.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun saveKey(raw: String) {
        val key = GeminiDirectPrefs.normalizeKey(raw)
        if (!GeminiDirectPrefs.isKeyPlausible(key)) {
            // AI Studio's key list shows a shortened key; copying that value is the usual mistake.
            val hint = if (key.contains("…") || key.contains("...")) {
                "키가 중간에 잘려 있습니다. AI Studio에서 그 키를 열고 '키 복사'로 전체 키를 복사해 붙여넣으세요."
            } else {
                "AIza… 또는 AQ.…로 시작하는 Gemini API 키를 붙여넣으세요."
            }
            Toast.makeText(this, hint, Toast.LENGTH_LONG).show()
            return
        }
        GeminiDirectPrefs.setApiKey(this, key)
        // Saving a working key is the user asking for direct mode; the switch stays visible to turn it off.
        GeminiDirectPrefs.setEnabled(this, true)
        GeminiDirectWarmup.warm(this)
        refresh()
        screen = screen.copy(testMessage = "", testOk = null, testDetail = "")
        Toast.makeText(this, "키를 저장했습니다. 연결 테스트로 확인하세요.", Toast.LENGTH_SHORT).show()
    }

    private fun clearKey() {
        GeminiDirectPrefs.clearApiKey(this)
        GeminiDirectPrefs.setEnabled(this, false)
        refresh()
        screen = screen.copy(testMessage = "", testOk = null, testDetail = "")
    }

    private fun setEnabled(enabled: Boolean) {
        if (enabled && !GeminiDirectPrefs.hasKey(this)) {
            Toast.makeText(this, "먼저 개인 Gemini API 키를 저장하세요.", Toast.LENGTH_SHORT).show()
            return
        }
        GeminiDirectPrefs.setEnabled(this, enabled)
        if (enabled) GeminiDirectWarmup.warm(this)
        refresh()
    }

    private fun testConnection() {
        if (screen.testing) return
        screen = screen.copy(testing = true, testMessage = "연결하는 중…", testOk = null, testDetail = "")
        lifecycleScope.launch {
            val outcome = withContext(Dispatchers.IO) { GeminiDirectConnectionTest(applicationContext).run() }
            screen = screen.copy(
                testing = false,
                testOk = outcome.ok,
                testMessage = outcome.message,
                testDetail = listOf(outcome.detail, outcome.model).filter { it.isNotBlank() }.joinToString(" · "),
            )
            refresh()
        }
    }

    private fun startLive() {
        if (!GeminiDirectPrefs.hasKey(this)) {
            Toast.makeText(this, "먼저 개인 Gemini API 키를 저장하세요.", Toast.LENGTH_LONG).show()
            return
        }
        if (!GeminiDirectPrefs.isEnabled(this)) setEnabled(true)
        startActivity(
            AppRoute.GEMINI_LIVE.intent(this)
                .putExtra(GeminiLiveDestination.EXTRA_AUTO_START, true),
        )
    }

    @Composable
    private fun GeminiDirectScreen() {
        var keyInput by remember { mutableStateOf("") }
        var showKey by remember { mutableStateOf(false) }
        var confirmingDelete by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()

        PluginSettingsScaffold(title = "Gemini 직접 연결", onBack = ::finish) {
            PluginSettingsCard {
                Text(
                    "내 Gemini API 키로 Google과 직접 연결합니다.",
                    style = MaterialTheme.typography.titleSmall,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "CyanBridge 서버를 거치지 않아 무료 25분/일 제한이 없고, 음성·사진이 곧바로 Google로 갑니다. " +
                        "사용량은 내 Google AI Studio 키에 과금됩니다(무료 등급 가능). " +
                        "키는 이 휴대전화에 암호화되어 저장되며 로그·백업으로 나가지 않습니다.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            PluginSettingsSectionTitle("1. API 키")
            PluginSettingsCard {
                Text(
                    if (screen.keySaved) "저장된 키: ${screen.maskedKey}" else "아직 저장된 키가 없습니다.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = keyInput,
                    onValueChange = { keyInput = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gemini_direct_key"),
                    label = { Text("Gemini API 키 (AQ.… 또는 AIza…)") },
                    placeholder = { Text("AQ.Ab8… 또는 AIzaSy…") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        TextButton(onClick = { showKey = !showKey }) {
                            Text(if (showKey) "숨기기" else "표시")
                        }
                    },
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = { saveKey(keyInput); keyInput = "" },
                        modifier = Modifier.testTag("gemini_direct_save"),
                    ) { Text("키 저장") }
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = { confirmingDelete = true }, enabled = screen.keySaved) {
                        Text("키 삭제")
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "발급: aistudio.google.com → API keys → Create API key. 무료 등급도 Live API를 쓸 수 있습니다.\n" +
                        "새로 만든 키는 AQ.…로 시작합니다. 목록의 가린 값이 아니라 키를 열어 '키 복사'로 전체를 복사하세요.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            PluginSettingsSectionTitle("2. 직접 연결 사용")
            PluginSettingsCard {
                PluginSwitchRow(
                    label = "개인 키 직접 연결 (Direct Gemini Mode)",
                    checked = screen.enabled && screen.keySaved,
                    onCheckedChange = { setEnabled(it) },
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    when {
                        !screen.keySaved -> "키를 저장하면 켤 수 있습니다. 꺼져 있으면 기존 CyanBridge 릴레이 경로를 씁니다."
                        screen.enabled -> "켜짐: 실시간 대화와 사진 질문이 릴레이 없이 Google로 직접 갑니다."
                        else -> "꺼짐: 기존 CyanBridge 릴레이 경로를 씁니다. 키는 저장된 채로 남습니다."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            PluginSettingsSectionTitle("3. 실시간 대화 모델")
            PluginSettingsCard {
                GeminiDirectPrefs.LIVE_MODELS.forEach { choice ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PluginFilterChip(
                            selected = screen.liveModel == choice.id,
                            onClick = {
                                GeminiDirectPrefs.setLiveModel(applicationContext, choice.id)
                                refresh()
                            },
                            label = choice.label,
                        )
                    }
                    Text(
                        "${choice.id} · ${choice.detail}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                }
                PluginFieldLabel("사진 질문(한 번 묻기) 모델")
                Spacer(Modifier.height(6.dp))
                GeminiDirectPrefs.QUESTION_MODELS.forEach { choice ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PluginFilterChip(
                            selected = screen.questionModel == choice.id,
                            onClick = {
                                GeminiDirectPrefs.setQuestionModel(applicationContext, choice.id)
                                refresh()
                            },
                            label = choice.label,
                        )
                    }
                    Text(
                        "${choice.id} · ${choice.detail}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                }
            }

            PluginSettingsSectionTitle("4. 연결 테스트")
            PluginSettingsCard {
                Text(
                    "키 확인 → Live 세션 준비 → 첫 음성까지 실제 걸린 시간을 재어 보여 줍니다. " +
                        "이 테스트는 한 번의 짧은 대화만큼만 과금됩니다.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = { scope.launch { testConnection() } },
                        enabled = screen.keySaved && !screen.testing,
                        modifier = Modifier.testTag("gemini_direct_test"),
                    ) { Text(if (screen.testing) "테스트 중…" else "연결 테스트") }
                    Spacer(Modifier.width(12.dp))
                    if (screen.testing) CircularProgressIndicator(modifier = Modifier.width(20.dp))
                }
                if (screen.testMessage.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        screen.testMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = when (screen.testOk) {
                            true -> MaterialTheme.colorScheme.primary
                            false -> MaterialTheme.colorScheme.error
                            null -> MaterialTheme.colorScheme.onSurface
                        },
                    )
                    if (screen.testDetail.isNotBlank()) {
                        Text(
                            screen.testDetail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (screen.lastTestLine.isNotBlank() && !screen.testing) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        screen.lastTestLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            PluginSettingsSectionTitle("5. 휴대전화로 바로 쓰기")
            PluginSettingsCard {
                Text(
                    "안경이 오기 전에도 휴대전화 마이크·스피커로 실시간 대화를 시작할 수 있습니다. " +
                        "안경을 연결하면 같은 세션이 안경 마이크와 촬영으로 이어집니다.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = ::startLive,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gemini_direct_start"),
                ) { Text("실시간 대화 시작 (Gemini Live)") }
            }

            PluginSettingsSectionTitle("6. AI 비서관 모드")
            PluginSettingsCard {
                PluginSwitchRow(
                    label = "AI 비서관 모드 (초단문 · 3모드 · 메모 · 쇼츠)",
                    checked = screen.assistantEnabled,
                    onCheckedChange = { setAssistantEnabled(it) },
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "지정하신 비서관 프롬프트를 실시간 대화에 넣습니다: 답변은 2문장(40~50자) 이내, " +
                        "\"이거/여기\"는 최신 시야 기준, 마이크·대기·도구 실행 상태는 짧은 비프음과 진동으로 알립니다. " +
                        "메모는 ${screen.memoFolder}, 쇼츠 대기열은 ${screen.shortsFolder}에 저장됩니다. " +
                        "프롬프트와 프레임 게이팅은 다음 실시간 대화 시작부터 적용됩니다.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (screen.assistantEnabled) {
                    Spacer(Modifier.height(10.dp))
                    PluginFieldLabel("동작 모드 (음성으로도: \"점검 모드\", \"조용히 해\")")
                    AssistantMode.values().forEach { mode ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PluginFilterChip(
                                selected = screen.assistantModeId == mode.id,
                                onClick = { setAssistantMode(mode) },
                                label = mode.label,
                            )
                        }
                        Text(
                            assistantModeHelp(mode),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                    PluginSwitchRow(
                        label = "상태 비프음·진동 (마이크 켜짐 · 대기 · 도구 실행)",
                        checked = screen.assistantFeedback,
                        onCheckedChange = {
                            AssistantSecretary.setFeedbackEnabled(applicationContext, it)
                            refresh()
                        },
                    )
                    PluginSwitchRow(
                        label = "프레임 게이팅 (평소 4초 · 말할 때 1초)",
                        checked = screen.assistantGating,
                        onCheckedChange = {
                            AssistantSecretary.setFrameGatingEnabled(applicationContext, it)
                            refresh()
                        },
                    )
                    Text(
                        "게이팅은 안경 라이브 영상이 켜져 있을 때만 동작합니다. 끄면 예전처럼 말할 때만 프레임을 보냅니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "저장된 메모: ${screen.memoCount}개 · ${screen.memoFolder}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (screen.lastMemoPath.isNotBlank()) {
                        Text(
                            "최근 메모: ${screen.lastMemoPath}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "쇼츠 대기열: ${screen.shortsCount}건 · ${screen.shortsFolder}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "옵시디언에서는 보관함에 W630_Memos 폴더를 추가하면 .md와 .jpg가 그대로 보입니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = ::writeTestMemo) { Text("메모 저장 테스트") }
                    }
                }
            }

            PluginSettingsCard {
                Text("지연을 줄이는 설정", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                Text(
                    "· 모델: Gemini 4 Live (첫 음성까지 가장 빠름)\n" +
                        "· 한국어 음성(Kore) + ko 언어 코드로 첫 음성의 발음 지연을 줄임\n" +
                        "· 사진은 MEDIUM 해상도(프레임당 토큰 1/4)로 올려 첫 응답을 앞당김\n" +
                        "· 무음 500ms·말 시작 HIGH 감도 VAD로 끼어들기 반응을 빠르게\n" +
                        "· 같은 Google 호스트의 DNS/TLS를 화면을 열 때 미리 데워 둠",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (confirmingDelete) {
            AlertDialog(
                onDismissRequest = { confirmingDelete = false },
                title = { Text("키를 삭제할까요?") },
                text = { Text("저장된 Gemini API 키를 지우고 직접 연결을 끕니다. 기존 CyanBridge 릴레이 경로로 돌아갑니다.") },
                confirmButton = {
                    TextButton(onClick = {
                        confirmingDelete = false
                        clearKey()
                    }) { Text("삭제") }
                },
                dismissButton = {
                    TextButton(onClick = { confirmingDelete = false }) { Text("취소") }
                },
            )
        }
    }
}

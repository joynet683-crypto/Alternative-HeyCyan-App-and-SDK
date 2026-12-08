package com.fersaiyan.cyanbridge.ai.live

import android.os.Bundle
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fersaiyan.cyanbridge.plugins.settings.PluginSettingsCard
import com.fersaiyan.cyanbridge.plugins.settings.PluginSettingsScaffold
import com.fersaiyan.cyanbridge.plugins.settings.PluginSettingsSectionTitle
import com.fersaiyan.cyanbridge.ui.nav.AppRoute
import com.fersaiyan.cyanbridge.ui.nav.NavScreen

/**
 * `? 도움말` — everything a user needs to know about the W630 assistant, on its own card-based
 * screen so the settings page stays a control panel instead of a manual.
 */
class W630HelpDestination : NavScreen() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PluginSettingsScaffold(title = "도움말 · W630 제미나이", onBack = ::finish) {
                PluginSettingsCard {
                    Text("W630 AI 비서관", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "안경(또는 안경이 없을 때는 휴대전화 카메라)의 시야와 음성을 Gemini Live로 보내 " +
                            "2문장 안으로 답하는 실시간 비서관입니다. 메모와 쇼츠 대기열은 휴대전화 저장소에 바로 쌓입니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = {
                            startActivity(
                                AppRoute.GEMINI_LIVE.intent(this@W630HelpDestination)
                                    .putExtra(GeminiLiveDestination.EXTRA_AUTO_START, true),
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Live 시작") }
                }

                PluginSettingsSectionTitle("1. AI 비서관 3모드")
                PluginSettingsCard {
                    HelpRow("기본", "묻는 말에만 2문장으로 답합니다. 프레임 자동 " + cadence(AssistantMode.DEFAULT))
                    Spacer(Modifier.height(8.dp))
                    HelpRow("점검", "순서 누락·이상 징후·위험을 먼저 짧게 알립니다. 프레임 자동 " + cadence(AssistantMode.INSPECTION))
                    Spacer(Modifier.height(8.dp))
                    HelpRow("침묵", "부를 때까지 말하지 않고 기록만 남깁니다. 프레임 자동 " + cadence(AssistantMode.PASSIVE))
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "프레임 간격은 모드를 고르면 자동으로 맞춰집니다. 화면이 같은 장면은 다시 보내지 않아 " +
                            "사용량과 배터리를 아낍니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                PluginSettingsSectionTitle("2. 음성 명령어")
                PluginSettingsCard {
                    HelpRow("\"점검 모드\"", "현장 관찰 모드로 바꿉니다")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("\"조용히 해\"", "침묵 대기 모드. 다시 부를 때까지 말하지 않습니다")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("\"기본 모드\"", "일상 대화 모드로 돌아옵니다")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("\"자세히\"", "이번 답만 4~5문장으로 늘려 설명합니다")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("\"메모해 줘\"", "지금 시야 사진과 요약을 메모 폴더에 저장합니다")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("\"쇼츠 만들어 줘\"", "최근 60초 프레임을 쇼츠 대기열로 묶습니다")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("\"끝내자\"", "대화를 마칩니다")
                }

                PluginSettingsSectionTitle("3. 폰 카메라 Live · W630 안경")
                PluginSettingsCard {
                    Text(
                        "· W630 안경이 블루투스로 연결되어 있으면 안경 카메라가 시야가 됩니다.\n" +
                            "· 연결되지 않았으면 휴대전화 카메라가 대신합니다(기본 켜짐). Live 화면의 미리보기 카드에서 " +
                            "전·후면을 바꾸고 '사진 저장'으로 Pictures/W630_Photos에 남길 수 있습니다.\n" +
                            "· 카메라 권한을 한 번 허용해야 하며, 거부하면 음성만으로 대화합니다.\n" +
                            "· 화면이 꺼지거나 앱이 뒤로 가면 카메라는 잠시 꺼지고, 돌아오면 다시 켜집니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                PluginSettingsSectionTitle("4. 저장 폴더 4개")
                PluginSettingsCard {
                    HelpRow("메모", "Documents/W630_Memos — .md 요약 + .jpg 시야 사진")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("사진", "Pictures/W630_Photos — Live 화면에서 저장한 사진")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("일반 영상", "Movies/W630_Videos — 갤러리·플레이어가 읽는 영상 폴더")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("쇼츠", "Documents/W630_Shorts — 대본·프레임·handoff.json 대기열")
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "설정 화면의 저장소 타일을 누르면 파일 앱에서 그 폴더가 열리고, " +
                            "파일 앱이 폴더 열기를 지원하지 않으면 앱 안의 파일 목록이 대신 열립니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                PluginSettingsSectionTitle("5. 옵시디언 연결 팁")
                PluginSettingsCard {
                    Text(
                        "1. 옵시디언 → 보관함 열기 → 보관함 폴더를 휴대전화의 Documents/W630_Memos로 지정\n" +
                            "2. 메모의 확장자 .md, 사진은 같은 폴더의 .jpg로 저장되어 ![[memo_….jpg]]가 그대로 보입니다\n" +
                            "3. 폴더를 기기 간에 동기화하면 메모와 시야 사진이 PC에서도 함께 열립니다",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                PluginSettingsSectionTitle("6. 과금과 개인정보")
                PluginSettingsCard {
                    Text(
                        "· 개인 Gemini API 키로 Google과 직접 연결하므로 CyanBridge의 하루 25분 제한이 없고, " +
                            "사용량은 내 AI Studio 키로 과금됩니다(무료 등급 가능).\n" +
                            "· 키는 이 휴대전화에 암호화되어 저장되고 로그·백업으로 나가지 않습니다.\n" +
                            "· 카메라 프레임과 음성은 Gemini Live 세션 밖으로 저장되지 않습니다. 메모·사진을 남기라고 " +
                            "했을 때만 저장소에 기록됩니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Spacer(Modifier.height(4.dp))
                Text(
                    "문의: 설정 → Gemini 직접 연결 화면의 '연결 테스트'로 키와 네트워크를 먼저 확인하세요.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    private fun cadence(mode: AssistantMode): String = GeminiLiveFrameGate.describe(mode)

    @Composable
    private fun HelpRow(title: String, detail: String) {
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.width(92.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

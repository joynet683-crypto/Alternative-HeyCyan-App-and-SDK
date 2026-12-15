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
                            "2문장 안으로 답하는 실시간 비서관입니다. 메모와 쇼츠 영상은 휴대전화 저장소에 바로 쌓입니다.",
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

                PluginSettingsSectionTitle("1. AI 비서관 모드 10가지")
                PluginSettingsCard {
                    HelpRow("기본", "묻는 말에만 2문장으로 답합니다. 프레임 자동 " + cadence(AssistantMode.DEFAULT))
                    Spacer(Modifier.height(8.dp))
                    HelpRow("점검", "순서 누락·이상 징후·위험을 먼저 짧게 알립니다. 프레임 자동 " + cadence(AssistantMode.INSPECTION))
                    Spacer(Modifier.height(8.dp))
                    HelpRow("침묵", "부를 때까지 말하지 않고 기록만 남깁니다. 프레임 자동 " + cadence(AssistantMode.PASSIVE))
                    Spacer(Modifier.height(8.dp))
                    HelpRow("📖 초서", "읽은 문장과 산책 단상을 초서 노트에 쌓습니다. 프레임 자동 " + cadence(AssistantMode.CHOSEO))
                    Spacer(Modifier.height(8.dp))
                    HelpRow("🌿 동행자", "걷는 동안 침묵, 3초 이상 멈춰 바라보면 한 번만 해설합니다. 프레임 자동 " + cadence(AssistantMode.SILENT_COMPANION))
                    Spacer(Modifier.height(8.dp))
                    HelpRow("🎧 귓속말", "회의·강의에서 낯선 용어·숫자·주장만 25~40자 한 줄로 속삭입니다. 프레임 자동 " + cadence(AssistantMode.WHISPER_FACT_CHECK))
                    Spacer(Modifier.height(8.dp))
                    HelpRow("📚 풀이", "수학·영어 문제를 2.5초 이상 응시하면 풀이를 음성 요약하고 과목별 날짜 노트에 저장합니다. 프레임 자동 " + cadence(AssistantMode.STUDY_TUTOR))
                    Spacer(Modifier.height(8.dp))
                    HelpRow("🎨 도슨트", "그림·전시물을 3초 이상 바라보면 작품 해설을 20~30초 들려주고 \"도슨트 기록\"으로 남깁니다. 프레임 자동 " + cadence(AssistantMode.ART_DOCENT))
                    Spacer(Modifier.height(8.dp))
                    HelpRow("🎓 과외", "고등학생 1:1 과외: 펜으로 밑줄·동그라미한 영어 단어·문장을 바로 해설하고, 수학은 3단계 힌트·오답 첨삭으로 이끕니다. 프레임 자동 " + cadence(AssistantMode.TUTOR_COACH))
                    Spacer(Modifier.height(8.dp))
                    HelpRow("📝 회의", "회의·칠판·안건을 비추고 요청하면 핵심 안건·결정사항·할 일로 정리해 회의 노트에 저장하고, 📤 한 번으로 삼성 노트·카카오톡에 보냅니다. 프레임 자동 " + cadence(AssistantMode.MEETING_SUMMARY))
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "모드는 설정 → Gemini 직접 연결의 칩이나 Live 화면의 '📖 모드' 버튼에서 바꿉니다. " +
                            "대화 중에 바꾸면 진행 중인 세션에도 새 모드 규칙이 바로 전달됩니다. " +
                            "프레임 간격은 모드를 고르면 자동으로 맞춰집니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                PluginSettingsSectionTitle("1-1. 📖 초서 · 🌿 동행자 · 🎧 귓속말")
                PluginSettingsCard {
                    Text(
                        "📖 초서 & 사색 짝꿍: 책·문서를 읽거나 생각을 말할 때 끊지 않고 듣고, 핵심 통찰이나 문맥 연결만 " +
                            "2문장(50자 이내)으로 답합니다. \"여기 정리해 줘\", \"이 문장 어때?\"라고 하면 지금 보이는 " +
                            "페이지의 글자를 우선으로 읽어 요지를 짚고, 단상에는 판단 대신 생각을 넓혀 줄 질문 1개를 던집니다. " +
                            "\"초서 기록\", \"방금 문장 남겨줘\"로 W630_Memos에 저장하고, \"이 주제로 쇼츠 대본 짜줘\"라고 하면 " +
                            "차분한 에세이 톤(calm)의 30초 나레이션 대본으로 쇼츠를 만듭니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "🌿 말없는 동행자: 걷는 동안에는 추임새 없이 완전히 침묵합니다. 폰 카메라(또는 안경)의 64×64 흑백 프레임 " +
                            "차이를 앱 안에서 직접 계산해, 같은 장면이 3초 이상 유지되면 [GAZE_FIXED] 신호를 보내 한 번만 짧게 " +
                            "해설합니다(2~3문장, 음성 15초 내외 — 생태·역사·관점 1가지). 화면 위에 '🌿 시선 고정 감지 · 해설 요청' " +
                            "칩이 잠깐 뜨고, 다시 걷기 시작하면 해제되어 다음 멈춤에서 또 한 번 해설합니다. \"여기 풍경 남겨줘\"는 " +
                            "daily_log 메모로, \"방금 풍경 쇼츠로 만들어 줘\"는 시네마틱 톤(cinematic) 30초 영상으로 저장됩니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "🎧 팩트체크·용어 귓속말: 회의·강의를 조용히 같이 들으면서, 생소한 전문 용어·외국어 약어·헷갈리는 " +
                            "숫자·통계·확인이 필요한 주장이 나올 때만 25~40자 한 줄로 속삭입니다. 일상 대화에서는 완전히 침묵합니다. " +
                            "Live 화면의 '🎧 용어/팩트' 버튼을 한 번 누르면 방금까지 들린 것 중 가장 낯선 하나를 바로 묻습니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "🧷 분실물·위치 기억: 기본·초서 모드에서 열쇠·지갑·안경·리모컨 같은 물건을 특정 자리에 내려놓는 장면이 보이면 " +
                            "말없이 자리와 시각을 기록합니다(그 순간의 사진 포함). \"내 열쇠 어디 뒀지?\"라고 물으면 " +
                            "\"10분 전 현관 신발장 위 파란 트레이 옆에 두셨습니다\"처럼 경과 시간과 자리로 답합니다. " +
                            "기록과 사진은 Documents/W630_Memos/ItemLocations 에만 저장되고 밖으로 나가지 않습니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                PluginSettingsSectionTitle("1-2. 📚 수학·영어 문제 풀이")
                PluginSettingsCard {
                    Text(
                        "문제집이나 시험지를 비추고 2.5초 이상 그대로 바라보면, 앱이 64×64 흑백 프레임 차이로 " +
                            "'지금 문제를 응시 중'을 스스로 판단해 [GAZE_FIXED_STUDY] 신호를 보냅니다. 그러면 Gemini가 " +
                            "최신 고선명 카메라 프레임에서 문제를 읽고, 출제 의도 + 생각할 중심 포인트 + 정답 + 저장 안내만 " +
                            "3~4문장(약 80~110자)으로 짧게 말한 뒤 전체 풀이를 문서로 저장합니다.\n" +
                            "· 저장 위치: Documents/W630_Memos/StudyNotes/수학/<날짜>.md · Documents/W630_Memos/StudyNotes/영어/<날짜>.md\n" +
                            "· 노트는 문제마다 🎯 출제 의도 및 의미 · 🧭 생각의 중심 · ⚠️ 놓치면 안 되는 사항 · 📝 쉬운 단계별 해설 · 💡 핵심 정리 " +
                            "다섯 항목으로 적힙니다. 정답만이 아니라 왜 그렇게 푸는지를 남기는 중위권 학습자용 구성입니다.\n" +
                            "· 같은 날 같은 과목의 문제는 한 파일에 [시각] 제목으로 차곡차곡 쌓이고, 각 문제의 시야 스냅샷" +
                            "(study_<날짜_시각>.jpg)이 함께 저장됩니다(옵시디언에서 바로 보입니다).\n" +
                            "· 글씨가 흐리면 저장하지 않고 \"화면이 흐리거나 문제가 보이지 않습니다. 조금 더 가까이 비춰주세요.\"라고만 안내합니다.\n" +
                            "· 풀이 직후 \"2단계 다시 설명해 줘\", \"3번이 왜 틀렸어?\"라고 물으면 직전 문제 맥락으로 짧게 답합니다.\n" +
                            "· 2.5초를 채우기 어려울 때는 Live 화면의 '📚 문제 풀이 · 2.5초 시선 고정' 버튼을 한 번 누르면 같은 요청이 나갑니다. " +
                            "메모 타일(설정 → 저장소)에서 📚 풀이노트 칩을 고르면 StudyNotes 노트만 모아 볼 수 있습니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                PluginSettingsSectionTitle("1-3. 🎨 그림 도슨트")
                PluginSettingsCard {
                    Text(
                        "미술관·전시장에서 그림이나 전시물을 비추고 3초 이상 그대로 바라보면, 앱이 64×64 흑백 프레임 차이로 " +
                            "'지금 한 작품을 응시 중'을 스스로 판단해 [GAZE_FIXED_DOCENT] 신호를 보냅니다. 걷는 동안(프레임이 계속 " +
                            "바뀔 때)에는 먼저 말을 걸지 않고, 멈춰서 바라볼 때만 한 번 해설합니다.\n" +
                            "· 해설은 음성 20~30초, 3~4문장(약 100~140자)입니다. ① 작품명·작가·사조 → ② 지금 눈으로 볼 감상 포인트 " +
                            "1~2가지(빛·구도·색감·표정) → ③ 배경·비하인드 순서로 들려줍니다.\n" +
                            "· 이름표가 보이지 않는 작품은 작품명을 지어내지 않고, 눈에 보이는 화풍·색감·구도·소재로 솔직하게 설명합니다.\n" +
                            "· 화면이 흐리거나 작품이 잘려 보이면 추측하지 않고 \"작품이 조금 흐릿합니다. 가까이 비춰 주세요.\"라고만 안내합니다.\n" +
                            "· \"더 자세히\", \"저 왼쪽 인물은 뭐야?\"라고 물으면 3~5문장으로 이어서 답합니다.\n" +
                            "· \"이 그림 저장해 줘\", \"도슨트 기록 남겨 줘\"라고 하면 작품명·작가(모르면 묘사)와 핵심 해설을 " +
                            "Documents/W630_Memos 에 art_docent 메모로 저장하고, 메모 목록의 일반 메모 칩에서 볼 수 있습니다.\n" +
                            "· 3초를 채우기 어려울 때는 Live 화면의 '🎨 그림 도슨트 · 3초 시선 고정' 버튼을 한 번 누르면 같은 요청이 나갑니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                PluginSettingsSectionTitle("1-4. 🎓 고등학생 1:1 과외")
                PluginSettingsCard {
                    Text(
                        "영어 단어나 문장에 펜으로 밑줄을 긋고 두 번 톡톡 치거나 동그라미를 치면, 앱이 그 표시를 알아보고 " +
                            "단어·해석을 바로 설명합니다. 별도로 만든 고등학생용 과외 모드입니다.\n" +
                            "· 신호 1: 펜을 떼고 시야가 1.5초쯤 멈추면 [TUTOR_MARK_CHECK] — 최신 화면에서 새로 그은 밑줄·동그라미를 찾아 설명합니다.\n" +
                            "· 신호 2: 펜으로 두 번 톡톡 치면 [PEN_DOUBLE_TAP] — 마이크가 듣는 짧고 뾰족한 소리 두 번(0.15~0.6초 간격)을 앱이 직접 판단합니다.\n" +
                            "· 영어 단어: 문맥 속 핵심 뜻 1~2개 + 발음 + 품사 + 유의어·반의어·파생어 1개를 10초 내외로.\n" +
                            "· 영어 문장: 직독직해 끊어 읽기 + 핵심 문법·구문 1~2줄 + 자연스러운 전체 해석을 20초 내외로.\n" +
                            "· 수학: 정답을 바로 말하지 않고 3단계 힌트(조건·개념 → 첫 식 방향 → 요청 시 전체 풀이)로 이끌고, 연습장에서 틀린 줄을 짚은 뒤 \"왜 이 식을 썼는지 한 줄로 말해볼래?\"처럼 짧게 확인합니다.\n" +
                            "· 이미 설명한 같은 단어·문장은 다시 설명하지 않고, 한 번에 한 곳만 다룹니다(한 곳은 6초에 한 번).\n" +
                            "· \"저장해 줘\"라고 하면 Documents/W630_Memos/TutorNotes/<영어|수학>/<날짜>.md 에 단어·구문·오답코칭으로 쌓이고, " +
                            "그 순간의 페이지 사진(tutor_<날짜_시각>.jpg)이 함께 저장됩니다. 메모 타일의 🎓 과외노트 칩으로 모아 볼 수 있습니다.\n" +
                            "· Live 화면의 '🎓 과외 · 펜 표시 해설' 버튼을 누르면 신호를 기다리지 않고 바로 지금 보이는 표시를 설명합니다.\n" +
                            "· P18 학습 패널: 과외 모드에서 폰 화면 아래에 '🎓 1:1 과외 · 힌트 1/3' 배지와 방금 비춘 문제 사진, " +
                            "원터치 칩 4개가 뜹니다. 💡 힌트 더(1→2→3단계), 🐣 쉬운 말로(중위권 재설명), ✅ 정답 보기(4단계), " +
                            "📌 오답 저장. 화면을 보지 않아도 \"힌트 더 줘\"·\"쉬운 말로\"·\"정답 알려 줘\"·\"저장해 줘\"로 같은 동작을 합니다.\n" +
                            "· P18 과외 노트: 설정 → Gemini 직접 연결의 '🎓 과외 노트'에서 오늘 복습(+3·+7·+14일), 오답 태그별 필터, " +
                            "정답·해설 가리기, 복습 완료, 삭제를 쓰고, 최근 오답으로 변형문제 5문항·3·7·14일 단어장·주간 학부모 리포트를 " +
                            "만들어 공유할 수 있습니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                PluginSettingsSectionTitle("1-5. 📝 회의·칠판 요약과 바로 보내기")
                PluginSettingsCard {
                    Text(
                        "회의 자리·화이트보드·인쇄된 안건·강의 슬라이드를 비추고 \"회의 요약\", \"회의록 정리해 줘\", " +
                            "\"칠판 정리\"라고 말하거나 Live 화면의 '📝 회의 요약 · 지금 화면 정리' 버튼을 누르면, 화면에 실제로 읽히는 내용을 " +
                            "네 갈래(한 줄 요약 · 핵심 안건 · 결정사항 · 할 일)로 나누어 정리합니다.\n" +
                            "· 저장 위치: Documents/W630_Memos/MeetingNotes/<날짜>.md — 하루 한 파일에 [시각] 제목으로 이어 붙고, 그 순간의 " +
                            "카메라 사진(meeting_<날짜_시각>.jpg)이 함께 저장됩니다(옵시디언에서 바로 보입니다).\n" +
                            "· 결정되지 않고 논의만 된 것은 결정사항이 아니라 핵심 안건에 '논의 중'으로 남깁니다. 화면에 담당자·기한이 보이면 " +
                            "할 일에 함께 적고, 보이지 않으면 지어내지 않습니다.\n" +
                            "· 글씨가 흐리면 저장하지 않고 \"화면이 흐려 글씨를 읽기 어렵습니다. 조금 더 가까이 비춰 주세요.\"라고만 안내합니다.\n" +
                            "· Live 화면 아래 📝 패널에 방금 정리한 요약이 뜨고, 📤 공유(안드로이드 공유 시트 → 삼성 노트·카카오톡·문자), " +
                            "📋 복사(클립보드), ✍️ 지금 요약, 📂 메모 폴더 버튼이 있습니다. 메모 뷰어에서도 '📤 텍스트 공유'와 '📋 복사'로 " +
                            "본문을 그대로 보낼 수 있습니다(마크다운 기호 없이 읽기 좋은 글로).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                PluginSettingsSectionTitle("1-6. 🧠 개인 기억 (내 메모로 답하기)")
                PluginSettingsCard {
                    Text(
                        "이 휴대전화에 저장된 메모·회의 요약·풀이 노트·과외 노트·분실물 기록을 Live가 알고 시작합니다. " +
                            "\"내가 아까 찍은 메모 뭐였지\", \"지난 회의 결정사항 알려 줘\", \"저번에 정리한 오답\", \"내가 어디 뒀다고 했지\"처럼 " +
                            "물으면 search_my_notes 도구로 실제 기록을 찾아 날짜와 함께 1~2문장으로 답합니다. 기록에 없으면 지어내지 않고 " +
                            "\"기록에서 찾지 못했어요\"라고 말합니다.\n" +
                            "· 설정 → Gemini 직접 연결 → 🧠 개인 기억에서 켜고 끌 수 있고(기본 켜짐), '🧠 기억 미리보기'로 Live가 받는 목록을 " +
                            "그대로 확인할 수 있습니다.\n" +
                            "· 기록은 Documents/W630_Memos에만 있고, 켜져 있는 동안에만 세션 프롬프트와 검색 결과로 쓰입니다(본인 Gemini 키).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                PluginSettingsSectionTitle("1-7. 📌 고정 모드 · 📝 메모 필터 · ⏱ 절전")
                PluginSettingsCard {
                    HelpRow("📌 즐겨찾기 모드", "설정 → Gemini 직접 연결에서 최대 4개까지 고정하면, 설정 칩과 Live '📖 모드' 목록 맨 앞에 📌 로 나옵니다")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("📝 메모 칩", "메모 목록 위의 전체 · 일반 메모 · 📝 회의노트 · 🎙️ 북마크 · 🔍 분실물 · 📚 풀이노트 · 🎓 과외노트 칩으로 종류별로 골라 봅니다")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("⏱ 01:23 · 🖼 12장", "Live 중 오른쪽 위에 이번 세션의 경과 시간과 보낸 사진 장수가 뜹니다")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("🔋 무발화 자동 절전",
                        "설정에서 끔 / 3분 / 5분을 고릅니다(기본 3분). 말소리도 Gemini 음성도 없이 그 시간이 지나면 " +
                            "'대화가 없어 절전을 위해 Live를 자동 종료했습니다.'라고 알리고 세션을 닫아 API 사용량과 배터리를 아낍니다")
                }

                PluginSettingsSectionTitle("2. 음성 명령어")
                PluginSettingsCard {
                    HelpRow("\"점검 모드\"", "현장 관찰 모드로 바꿉니다")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("\"초서 모드\"", "📖 초서 & 사색 짝꿍으로 바꿉니다")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("\"말없는 동행자\"", "🌿 산책·탐방 해설사 모드로 바꿉니다(멈출 때만 말함)")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("\"팩트체크 모드\"", "🎧 용어·팩트 귓속말 모드로 바꿉니다")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("\"문제 풀이 모드\"", "📚 수학·영어 풀이 모드로 바꿉니다(2.5초 시선 고정으로 풀이)")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("\"도슨트 모드\"", "🎨 그림 도슨트로 바꿉니다(3초 시선 고정으로 작품 해설)")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("\"과외 모드\"", "🎓 고등학생 1:1 과외로 바꿉니다(펜 밑줄·톡톡으로 단어·문장 해설)")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("\"내 열쇠 어디 뒀지?\"", "기록해 둔 가장 최근 자리를 경과 시간과 함께 알려 줍니다")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("\"조용히 해\"", "침묵 대기 모드. 다시 부를 때까지 말하지 않습니다")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("\"기본 모드\"", "일상 대화 모드로 돌아옵니다")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("\"자세히\"", "이번 답만 4~5문장으로 늘려 설명합니다")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("\"메모해 줘\"", "지금 시야 사진과 요약을 메모 폴더에 저장합니다")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("\"초서 기록\"", "읽던 문장과 감상을 reading_note 메모로 남깁니다")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("\"쇼츠 만들어 줘\"", "최근 60초 장면으로 한국어 자막이 새겨진 세로 MP4를 만들어 저장합니다")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("\"방금 거 저장\"", "지난 30초 음성·스냅샷·위치·시각을 음성북마크로 저장합니다")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("\"영어 통역 시작\"", "마주보기 실시간 통역 화면으로 전환합니다(일본어·중국어·스페인어·베트남어·태국어도 같습니다)")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("\"통역 그만\"", "통역을 끝내고 AI 비서관으로 돌아갑니다")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("\"○○ 길 안내해 줘\"", "지도 앱을 열고 GPS·나침반으로 다음 행동을 음성 안내합니다")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("\"여기가 어디야\"", "현재 위치·주소·바라보는 방향을 알려 줍니다")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("\"이걸로 뭐 해 먹지\"", "보이는 식재료로 만들 수 있는 한국 가정식을 2~3가지 추천합니다")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("\"끝내자\"", "대화를 마칩니다")
                }

                PluginSettingsSectionTitle("3-1. 🧭 길안내 · 🍳 오늘의 레시피")
                PluginSettingsCard {
                    Text(
                        "🧭 길안내: \"사남면 우체국 가는 길 알려 줘\"처럼 말하거나 Live 화면의 '🧭 길안내' 버튼에서 목적지를 적습니다. " +
                            "네이버 지도 → 카카오맵 → 티맵 → 구글 지도 순서로 설치된 앱이 열리고, 같은 대화에서 GPS 위치·나침반·" +
                            "카메라 화면을 함께 보며 다음 10~20미터에서 할 행동을 한 문장으로 안내합니다.\n" +
                            "· 위치 권한을 한 번 허용해야 GPS 안내가 켜집니다(지도 앱만 쓰면 권한 없이도 됩니다).\n" +
                            "· 화면 위에 '📍 사남면 · 북동쪽' 칩이 뜨고, 위치가 크게 바뀔 때만 짧게 말합니다.\n" +
                            "· 🎧 귀로 듣는 단계별 안내(P19): 목적지를 말하면 무료 공개 지도(OSRM·Valhalla)로 수십 단계의 경로를 받아, " +
                            "회전 400·180·60·15미터 전에 \"약 80미터 앞에서 우회전입니다\"처럼 읽고, 도착하면 \"목적지 부근에 도착했습니다\"라고 알립니다. " +
                            "화면 위 초록 칩에 '↱ 80m 뒤 우회전 · 1.2킬로미터 남음'이 함께 뜨고, 음성은 설정 → Gemini 직접 연결 → 🧭 음성 길안내에서 끌 수 있습니다. " +
                            "걷기·자전거·운전 경로를 받고, 대중교통은 단계 API가 없어 지도 앱이 안내합니다(경로를 못 받으면 지도 앱 안내만 사용).\n" +
                            "· \"길안내 그만\", \"다 왔어\"라고 하면 끝납니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "🍳 오늘의 추천 레시피: 설정의 '🍳 요리 안내'가 켜져 있으면 하루 한 번, Live를 시작할 때 시간대·계절·" +
                            "최근에 본 식재료에 맞는 레시피를 먼저 제안합니다. '🍳 오늘의 레시피' 버튼으로 언제든 다시 물을 수 있고, " +
                            "마음에 드는 요리는 \"메모해 줘\"로 W630_Memos에 저장됩니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                PluginSettingsSectionTitle("3. 🌐 마주보기 실시간 통역")
                PluginSettingsCard {
                    Text(
                        "휴대전화를 탁자 위에 눕혀 두고 두 사람이 마주 앉아 쓰는 통역 화면입니다. " +
                            "위쪽 절반은 상대방이 읽는 화면으로 기본 180° 돌아가 있고, 아래쪽 절반은 내가 읽는 한국어 화면입니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    HelpRow("여는 법", "\"영어 통역 시작\"처럼 말하거나, Live 화면의 '🌐 실시간 통역' 버튼, 설정 화면의 '🌐 실시간 통역 시작'을 누릅니다")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("🔄 180° 회전", "나란히 앉았을 때 한 번 눌러 상대방 화면을 바로 세웁니다(다시 누르면 되돌아갑니다)")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("🎤 폰 마이크 우선", "기본 켜짐. 안경 마이크 대신 휴대전화 마이크로 건너편 목소리를 받습니다")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("🔇 조용한 통역", "통역 음성을 내보내지 않고 큰 글자만 보여줍니다(도서관·조용한 식당)")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("🎙 저장", "필요할 때만 녹음·기록합니다(기본 꺼짐). 켜면 그 순간부터 마이크 소리와 대화 전체를 저장하고, 가운데 막대에 ● 녹음·기록 중 · 경과 시간이 보입니다. 끄면 그때까지의 기록을 저장하고 멈춥니다")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("📝 요약 저장", "통역을 끝내지 않고 지금까지의 녹음·기록·요약을 바로 저장합니다(🎙 저장을 끈 상태에서는 '먼저 저장을 켜 달라'는 안내만 보입니다)")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("통역 종료", "통역을 마치고 2문장짜리 AI 비서관 답변으로 돌아갑니다. 🎙 저장을 켜 두었다면 이때 녹음은 .wav, 기록과 요약은 .md 로 저장됩니다")
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "통역 중에는 '2문장(한국어 40~50자) 이내' 규칙을 잠시 끄고, 빠짐없이 충실하게 양방향으로 옮깁니다. " +
                            "상대방이 말하면 아래에 한국어가, 내가 말하면 위에 상대 언어가 나타납니다.\n" +
                            "저장은 기본으로 꺼져 있습니다. 통역 화면의 '🎙 저장' 칩으로 켜거나, 설정 화면의 '통역 시 음성·대화 자동 저장'을 미리 켜 두면 통역을 시작할 때부터 저장합니다. " +
                            "저장 위치는 Documents/W630_Memos 입니다: 음성 통역_<날짜_시각>.wav(16 kHz 모노, 약 2 MB/분)와 " +
                            "통역기록 <날짜_시각>_통역기록.md(핵심 요약·주요 결정·약속·전체 대화 원문과 번역). " +
                            "요약은 개인 Gemini API 키로 만들고, 키가 없거나 오프라인이면 원문과 녹음만 남깁니다. " +
                            "설정 화면의 메모 타일에서 녹음을 눌러 앱 안에서 바로 들을 수 있습니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                PluginSettingsSectionTitle("3-2. 🎙 음성 북마크")
                PluginSettingsCard {
                    Text(
                        "\"방금 거 저장\", \"방금 내용 저장해 줘\", \"하이라이트 저장\"이라고 하면 그 순간부터 녹음을 시작하는 게 아니라, " +
                            "이미 지나간 지난 30초를 되돌려 저장합니다. 마이크 소리(16 kHz 모노)는 앱 메모리에 30초만 돌려 두고, " +
                            "북마크를 만들 때만 파일로 남깁니다.\n" +
                            "· Documents/W630_Memos/북마크_<날짜_시각>.wav — 지난 30초 음성\n" +
                            "· Documents/W630_Memos/북마크_<날짜_시각>.jpg — 그 순간의 시야 스냅샷\n" +
                            "· Documents/W630_Memos/<날짜>_<시각>_음성북마크.md — 위치·시각·요약, 그리고 두 파일 임베드\n" +
                            "요약은 방금 하신 말과 Gemini가 남긴 한 줄 메모로 앱 안에서 만들어, 인터넷이나 API 키가 없어도 바로 저장됩니다. " +
                            "어떤 모드에서든 같은 말로 동작합니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                PluginSettingsSectionTitle("4. 폰 카메라 Live · W630 안경")
                PluginSettingsCard {
                    Text(
                        "· W630 안경이 블루투스로 연결되어 있으면 안경 카메라가 시야가 됩니다.\n" +
                            "· 연결되지 않았으면 휴대전화 카메라가 대신합니다(기본 켜짐). Live 화면의 미리보기 카드에서 " +
                            "전·후면을 바꾸고 '사진 저장'으로 Pictures/W630_Photos에 남길 수 있습니다.\n" +
                            "· 미리보기는 카메라 하드웨어가 직접 그리는 화면이라 빠르고 선명합니다. 폰을 세로로 들어도 가로로 돌려도 정방향이고, " +
                            "전면 카메라는 거울처럼 좌우가 바뀝니다(Gemini에 보내는 사진은 좌우를 바꾸지 않습니다).\n" +
                            "· 미리보기에는 제미나이에 보내는 프레임이 잘리지 않고 전체가 보입니다(화면 = 인식 범위, P27). 화면이 세로로 길기 때문에 " +
                            "양옆은 카드 배경색으로 남습니다.\n" +
                            "· 카메라 권한을 한 번 허용해야 하며, 거부하면 음성만으로 대화합니다.\n" +
                            "· 화면이 꺼지거나 앱이 뒤로 가면 카메라는 잠시 꺼지고, 돌아오면 다시 켜집니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                PluginSettingsSectionTitle("5. 저장 폴더 4개")
                PluginSettingsCard {
                    HelpRow("메모", "Documents/W630_Memos — .md 요약 + .jpg 시야 사진 (StudyNotes 과목별 날짜 노트 · TutorNotes 과외 노트 포함)")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("사진", "Pictures/W630_Photos — Live 화면에서 저장한 사진")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("일반 영상", "Movies/W630_Videos — 갤러리·플레이어가 읽는 영상 폴더")
                    Spacer(Modifier.height(6.dp))
                    HelpRow("쇼츠", "Movies/W630_Shorts — 영상(.mp4) · Documents/W630_Shorts — 대본(.md)·자막(.srt)·썬네일")
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "설정 화면의 저장소 타일을 누르면 파일 앱에서 그 폴더가 열리고, " +
                            "파일 앱이 폴더 열기를 지원하지 않으면 앱 안의 파일 목록이 대신 열립니다. " +
                            "목록에서 파일을 누르면 메모·자막은 앱 안 읽기 창, 사진은 앱 안 이미지 창, 영상은 앱 안 재생 창이 바로 열립니다(공유·외부 앱 열기 버튼 포함).\n" +
                            "설정의 '🎬 숏츠 만들기'를 누르면 최근 장면으로 영상을 만듭니다. 자막은 화면에 새겨져 갤러리에서 바로 보입니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                PluginSettingsSectionTitle("6. 옵시디언 연결 팁")
                PluginSettingsCard {
                    Text(
                        "1. 옵시디언 → 보관함 열기 → 보관함 폴더를 휴대전화의 Documents/W630_Memos로 지정\n" +
                            "2. 메모의 확장자 .md, 사진은 같은 폴더의 .jpg로 저장되어 ![[memo_….jpg]]가 그대로 보입니다\n" +
                            "3. 폴더를 기기 간에 동기화하면 메모와 시야 사진이 PC에서도 함께 열립니다",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                PluginSettingsSectionTitle("7. 과금과 개인정보")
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

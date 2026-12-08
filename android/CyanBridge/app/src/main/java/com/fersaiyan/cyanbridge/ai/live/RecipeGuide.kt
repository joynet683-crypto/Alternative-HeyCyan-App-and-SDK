package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import com.fersaiyan.cyanbridge.shared.prefs.AssistantPrefs
import com.fersaiyan.cyanbridge.shared.prefs.get
import com.fersaiyan.cyanbridge.shared.prefs.set
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 🍳 요리 안내: what the AI secretary says when the user shows groceries or asks what to eat, plus the
 * once-a-day "오늘의 추천 레시피".
 *
 * The daily suggestion is a stored toggle plus the date it last ran, so it happens at most once a
 * day however many Live sessions are started (the phone screen and the glasses button share it).
 */
object RecipeGuide {
    /** The stored switch, on by default: one recipe a day is not an interruption. */
    fun autoEnabled(context: Context): Boolean = runCatching {
        AssistantPrefs.AssistantSecretary.autoRecipe[context.applicationContext]
    }.getOrDefault(true)

    fun setAutoEnabled(context: Context, enabled: Boolean) {
        runCatching { AssistantPrefs.AssistantSecretary.autoRecipe[context.applicationContext] = enabled }
    }

    fun lastAnnouncedDate(context: Context): String = runCatching {
        AssistantPrefs.AssistantSecretary.lastAutoRecipeDate[context.applicationContext]
    }.getOrDefault("")

    fun today(): String = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)

    /** True when the switch is on and today has not been covered yet. */
    fun shouldAnnounceToday(context: Context): Boolean =
        autoEnabled(context) && lastAnnouncedDate(context) != today()

    /** Records the day first, so a failed send never asks twice in one day. */
    fun markAnnouncedToday(context: Context) {
        runCatching { AssistantPrefs.AssistantSecretary.lastAutoRecipeDate[context.applicationContext] = today() }
    }

    /** 아침 / 점심 / 저녁 / 야식 of the moment the prompt is built. */
    fun timeSlot(now: LocalDateTime = LocalDateTime.now()): String = when (now.hour) {
        in 5..10 -> "아침"
        in 11..15 -> "점심"
        in 16..20 -> "저녁"
        else -> "야식"
    }

    fun season(now: LocalDateTime = LocalDateTime.now()): String = NavigationMode.seasonOf(now.toLocalDate())

    /** The turn sent when Live starts on a day with no recipe yet. */
    fun dailyPrompt(context: Context): String {
        val now = LocalDateTime.now()
        return "[🍳 오늘의 추천 레시피] 지금은 ${now.monthValue}월 ${season(now)} ${timeSlot(now)} 시간대입니다. " +
            "짧은 인사 뒤에 오늘의 추천 레시피 한 가지를 2문장으로만 제안하십시오: 요리 이름, 그리고 한 줄 이유" +
            "(시간대·계절·최근에 본 식재료). 최근에 본 식재료를 쓰는 요리를 먼저 고르고, 없으면 ${season(now)} 집밥 중 " +
            "15분 안에 되는 것을 고르십시오. 오늘 이미 다른 걸 먹었다고 하면 바꿔 주고, 요청 전에 조리법을 길게 읽지 마십시오."
    }

    /** The 🍳 오늘의 레시피 button: a full suggestion with the three steps that matter. */
    fun quickPrompt(): String {
        val now = LocalDateTime.now()
        return "[🍳 오늘의 레시피] 오늘(${now.monthValue}월 ${season(now)}, ${timeSlot(now)}) 추천 레시피를 알려 주세요. " +
            "요리 이름과 15분 안에 되는 조리 순서 3줄, 필요한 재료를 짧게 말하십시오. 최근에 본 식재료가 있으면 그것을 먼저 쓰십시오."
    }

    /** The shopping/ingredient rules appended to the AI secretary instruction. */
    const val SHOPPING_RULES: String =
        "[쇼핑·요리 모드] 사용자가 마트·냉장고·장바구니의 식재료를 비추거나 \"뭐 해 먹지\", \"이걸로 뭐 해\", \"오늘 뭐 먹지\"라고 " +
            "물으면: 1) 보이는 식재료를 짧은 구절로 먼저 나열하고, 2) 지금 바로 만들 수 있는 한국 가정식 2~3가지를 추천하며, " +
            "3) 부족한 기본 재료는 1~2개만 알리고, 4) 사용자가 마음에 들어 하면 save_memory_log로 category를 '레시피'로 하여 " +
            "요리 이름·재료·조리 순서를 저장하십시오. 답은 2문장 이내로 하고, 목록은 짧은 구절로만 말하십시오. " +
            "상한 재료가 보이거나 알레르기 위험이 있으면 먼저 한 문장으로 알리십시오."

    /** The navigation rules appended to the AI secretary instruction. */
    const val NAVIGATION_RULES: String =
        "[길안내 모드] 사용자가 \"○○ 길 안내해줘\", \"○○에 어떻게 가\", \"집에 가는 길 알려 줘\"처럼 길을 묻거나, " +
            "지금 어디인지·어느 쪽을 보고 있는지 물으면: 목적지가 있으면 navigate_to_place(목적지, WALK/TRANSIT/DRIVE)를, " +
            "위치만 필요하면 get_current_location을 호출하십시오. 도보로 갈 만한 짧은 거리는 WALK를 쓰고, 이동수단을 " +
            "말하지 않으면 TRANSIT를 쓰십시오. 길안내가 시작되면 GPS 위치 업데이트가 주기적으로 들어오므로, 그것과 카메라 " +
            "화면(횡단보도, 신호등, 표지판, 가게 간판, 계단, 공사, 차량)을 함께 판단해 다음 10~20미터에서 할 행동을 " +
            "한 문장으로 안내하십시오. 위험이 보이면 안내보다 먼저 알리고, 지어내지 말고 확실하지 않으면 주변에서 확인할 " +
            "것을 한 가지만 물으십시오. \"길안내 그만\", \"다 왔어\"라고 하면 stop_navigation을 호출하십시오."

    /** `${timeSlot}에 어울리는` slot label used by the settings line and the help screen. */
    fun describeNow(context: Context): String {
        val now = LocalDateTime.now()
        return String.format(Locale.KOREA, "%d월 %s %s · %s", now.monthValue, season(now), timeSlot(now), "하루 한 번 Live 시작 시")
    }
}

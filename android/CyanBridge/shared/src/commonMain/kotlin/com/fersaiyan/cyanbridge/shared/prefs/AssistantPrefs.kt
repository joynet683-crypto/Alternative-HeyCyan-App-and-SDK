package com.fersaiyan.cyanbridge.shared.prefs

import com.fersaiyan.cyanbridge.ai.image.ImageThumbnailQuality
import com.fersaiyan.cyanbridge.shared.ai.AiProviderType
import com.fersaiyan.cyanbridge.shared.ai.CliRelayBackend
import com.fersaiyan.cyanbridge.shared.ai.DEFAULT_RELAY_URL
import com.fersaiyan.cyanbridge.shared.glasses.AiWakeWordRoute

/** The iOS app keeps its glasses settings together in this suite. */
internal const val IOS_GLASSES_SUITE = "cyanbridge_ios_glasses"
private const val IOS_REMOTE_OPENAI_SUITE = "cyanbridge_remote_openai"

/** Assistant routing, wake word, image questions, language and remote model server. */
object AssistantPrefs {
    object Provider : PrefsFile("ai_provider_prefs") {
        val provider = string("provider", AiProviderType.CLI_RELAY.wire)
        val relayBaseUrl = string("relay_base_url", DEFAULT_RELAY_URL)
        val relayBackend = string("relay_backend", CliRelayBackend.GEMINI.wire)
    }

    object WakeWord : PrefsFile("ai_wake_word") {
        val route = optionalString("route", iosFile = IOS_GLASSES_SUITE, iosKey = "ai_wake_word_route")
            .map(AiWakeWordRoute::fromRaw) { it.name }
    }

    /** Android reader: ai/vision/ImageQuestionPreferences. */
    object ImageQuestions : PrefsFile("image_questions") {
        val defaultQuestion = optionalString("default_question")
        val thumbnailQuality = int(
            "thumbnail_quality",
            ImageThumbnailQuality.CLEARER.sdkValue,
            iosFile = IOS_GLASSES_SUITE,
            iosKey = "image_thumbnail_quality",
        )
        val legacyVisionProfileMigrated = boolean("legacy_vision_profile_migrated", false)
    }

    /** Replaced by [ImageQuestions.defaultQuestion]; read once for migration. */
    object LegacyVisionProfile : PrefsFile("vision_profile") {
        val customInstructions = optionalString("custom_instructions")
    }

    /** Stores the AppLanguage enum name; absent means the system language. */
    object Language : PrefsFile("app_language", iosName = "cyanbridge_app_language") {
        val selected = optionalString("selected_language")
    }

    object GeminiLive : PrefsFile("gemini_live") {
        /** Economy is the default Live route for Pro users. */
        val proEconomy = boolean("pro_economy", true)
        val imageDelaySeconds = int("live_image_delay", 0)
    }

    /**
     * "AI 비서관 모드" (reader: ai/live/AssistantSecretary): the short-answer Korean secretary
     * prompt, its three operating modes, the state beep/vibration feedback and the local memo and
     * shorts folders. Off by default: without it the Live session keeps its previous behaviour.
     */
    object AssistantSecretary : PrefsFile("assistant_secretary") {
        val enabled = boolean("enabled", false)
        /** An AssistantMode id (ai/live/AssistantSecretary): DEFAULT, INSPECTION or PASSIVE. */
        val mode = string("mode", "DEFAULT")
        /** 📌 Favorite modes, comma separated in the order the user pinned them (#2098). */
        val pinnedModes = string("pinned_modes", "DEFAULT,STUDY_TUTOR")
        /** 🔋 무발화 자동 절전: minutes of no speech and no Gemini audio before Live closes (0 = off). */
        val idleSleepMinutes = int("idle_sleep_minutes", 3)
        /** Short beeps and haptics for mic active / standby / tool work. */
        val feedback = boolean("feedback_enabled", true)
        /** VAD-linked frame gating: every 4 s while idle, 1 FPS while the user speaks. */
        val frameGating = boolean("frame_gating_enabled", true)
        /** "폰 카메라 Live": with no glasses connected, the phone camera is the vision source. */
        val phoneCameraLive = boolean("phone_camera_live", true)
        /**
         * 안경을 쓴 채로도 폰 카메라를 시야로 쓰고, 안경은 오디오(이어폰·마이크)로만 쓴다.
         * P26: 기본 켜짐 — 하이브리드가 가장 효율적이다. 안경 카메라(핫스팟·BLE 썸네일)는 매 턴
         * 사진을 기다리는 느린 길이고, 폰 카메라는 1초대 반응에 연결도 끊기지 않는다.
         * 명시적으로 끈 사용자는 `false`가 저장되어 안경 카메라로 돌아간다.
         */
        val phoneCameraForceWithGlasses = boolean("phone_camera_force_with_glasses", true)
        /** 🍳 오늘의 추천 레시피 자동 안내: once a day when Live starts, the recipe comes first. */
        val autoRecipe = boolean("auto_recipe", true)
        /** The day (yyyy-MM-dd) the daily recipe was already suggested, so it happens once a day. */
        val lastAutoRecipeDate = string("last_auto_recipe_date", "")
        /** Memos written by save_memory_log so far (counted here: MediaStore rows of other apps are not readable). */
        val memoCount = int("memo_count", 0)
        val lastMemoPath = string("last_memo_path", "")
        val shortsCount = int("shorts_count", 0)
        val lastShortsPath = string("last_shorts_path", "")
    }

    /**
     * "🌐 마주보기 실시간 통역" (reader: ai/live/InterpreterMode): the target language and the three
     * toggles of the split-screen interpreter. Whether the mode is on right now belongs to the
     * running Live session, not to a stored value.
     */
    object Interpreter : PrefsFile("interpreter_mode") {
        /** An InterpreterLanguage id: ENGLISH, JAPANESE, CHINESE, SPANISH, VIETNAMESE or THAI. */
        val language = string("language", "ENGLISH")
        /** 상대방 화면(위쪽 절반)을 180° 돌려 테이블 건너편에서 바로 읽게 한다(기본 켜짐). */
        val partnerRotated = boolean("partner_rotated", true)
        /** 폰 마이크 우선: 통역 중에는 안경 마이크 대신 휴대전화 마이크로 건너편 목소리를 받는다. */
        val phoneMicFirst = boolean("phone_mic_first", true)
        /** 조용한 통역: 통역 음성을 내보내지 않고 화면 글자만 보여준다. */
        val quiet = boolean("quiet", false)
        /**
         * 🌐 v6 출력 경로: AUTO(내 번역은 폰 스피커·상대 번역은 이어폰) / SPEAKER_BOTH / HEADSET.
         * 통역 화면의 출력 칩에서 바꾼다. [InterpreterOutputRoute] 의 id 그대로 저장한다.
         */
        val output = string("output", "AUTO")
        /**
         * 🎙 통역 저장: 켜 두면 통역을 시작할 때부터 음성(.wav)과 대화 기록(.md)을 남긴다.
         * 기본 꺼짐 — 필요할 때만 저장한다(통역 화면의 🎙 칩으로도 켜고 끌 수 있다).
         */
        val autoSave = boolean("auto_save", false)
    }

    /**
     * 🎧 동시통역 듣기(v10): 세미나·회의·영화의 외국어를 이어폰으로 한국어 동시통역으로 듣는 모드.
     * 마주보기 통역과 별도 파일에 저장해 두 모드의 선택이 서로를 덮지 않는다.
     */
    object Listen : PrefsFile("listen_mode") {
        /** 듣는 외국어: InterpreterLanguage id (ENGLISH, JAPANESE, …). */
        val language = string("language", "ENGLISH")
        /** 🔇 자막만 보기: 통역 소리 없이 글자만(기본 꺼짐). */
        val muted = boolean("muted", false)
        /** 🔊 스피커 허용: 이어폰이 없을 때만 명시적으로 폰 스피커를 쓰는 토글(기본 꺼짐 — 소리가 새지 않게). */
        val speakerAllowed = boolean("speaker_allowed", false)
    }

    /**
     * Personal Gemini API key (Google AI Studio, `AQ.…` auth key or legacy `AIza…`): connects straight
     * to Google instead of the CyanBridge relay. The key itself lives in [GeminiDirectSecrets].
     */
    object GeminiDirect : PrefsFile("gemini_direct_prefs") {
        /** "Direct Gemini Mode": the personal key replaces the relay for Live and questions. */
        val enabled = boolean("enabled", false)
        /** Live model id, e.g. gemini-3.8-live (default, holds glasses vision) or gemini-4-live. */
        val liveModel = string("live_model", "gemini-3.8-live")
        /**
         * One-shot flag (P23): the old `gemini-4-live` default was moved to 3.8 Live for a value the
         * user never re-picked. Set once; a later manual 4 Live choice is kept.
         */
        val liveModel38DefaultMigrated = boolean("live_model_38_default_migrated", false)
        /** One-shot question model id, e.g. gemini-3.5-flash-lite (fastest) or gemini-3.8-flash. */
        val questionModel = string("question_model", "gemini-3.5-flash-lite")
        /** Prebuilt Live voice for Korean speech (see the Live speechConfig voice list). */
        val voiceName = string("voice_name", "Kore")
        /** When the connection test last succeeded (wall clock ms); 0 before the first. */
        val lastTestAtMs = long("last_test_at_ms", 0L)
        val lastTestSetupMs = long("last_test_setup_ms", 0L)
        val lastTestFirstAudioMs = long("last_test_first_audio_ms", 0L)
        val lastTestModel = string("last_test_model", "")
    }

    /** The personal Gemini API key: encrypted at rest on Android (Keystore), never logged. */
    object GeminiDirectSecrets : PrefsFile("gemini_direct_secrets", secure = true) {
        val apiKey = string("api_key", "")
    }

    /**
     * OpenAI-compatible server behind the Local provider. The API key is in [RemoteOpenAiSecrets]
     * on Android and in the Keychain on iOS.
     */
    object RemoteOpenAi : PrefsFile("remote_openai_prefs") {
        val baseUrl = string("base_url", "", iosFile = IOS_REMOTE_OPENAI_SUITE)
        /** Plaintext copy written by old builds; moved to [RemoteOpenAiSecrets] on first read. */
        val legacyApiKey = string("api_key", "")
        val model = string("model", "", iosFile = IOS_REMOTE_OPENAI_SUITE)
        val enabled = boolean("enabled", false, iosFile = IOS_REMOTE_OPENAI_SUITE)
        val studioBridgeEnabled = boolean("studio_bridge_enabled", false)
    }

    object RemoteOpenAiSecrets : PrefsFile("remote_openai_secrets", secure = true) {
        val apiKey = string("api_key", "")
    }

    /** Glasses voice-question routing (Android reader: ai/router/QuestionRoutingPrefs). */
    object QuestionRouting : PrefsFile("question_routing") {
        /** A QuestionRoutingMode name; unset means SMART. */
        val mode = optionalString("mode")
        /** A WebSearchEngine name for the `[search]` route; unset means Google. */
        val webSearchEngine = optionalString("web_search_engine")
        /** "Answer only my voice"; applies only while a voice profile is enrolled. */
        val answerOnlyMyVoice = boolean("answer_only_my_voice", true)
        /** App versionCode in which the NPU voice model failed to load here (that build uses the CPU model); -1 none. */
        val speakerNpuBrokenBuild = int("speaker_npu_broken_build", -1)
        /** App versionCode in which the GPU voice model failed to load here (that build uses the CPU model); -1 none. */
        val speakerGpuBrokenBuild = int("speaker_gpu_broken_build", -1)
    }

    /**
     * Per-glasses photo route (reader: ai/live/GlassesThumbnailRoute). P25: an AQC W630 answers the
     * shutter and its `0x02` confirmation but never starts the `0xFD` BLE thumbnail stream
     * (`packets=0/-1, bytes=0`), so the newest photo is imported over the glasses' own hotspot. Kept
     * per Bluetooth address so a later Live session takes its very first still from the hotspot
     * instead of waiting out the BLE receiver again.
     */
    object GlassesPhoto : PrefsFile("glasses_photo_prefs") {
        /** True for a glasses key (its Bluetooth address) whose BLE thumbnail never starts. */
        val bleThumbnailUnsupported = booleanFamily("ble_thumbnail_unsupported_*", false)
        /**
         * P26: the newest photo file name this app already imported over the glasses hotspot, per
         * glasses key (reader: ai/live/GlassesPhotoBook). A shutter that stores nothing leaves this
         * name newest in the media list, which is how an old photo is told apart from a new one.
         */
        val lastHotspotPhoto = stringFamily("last_hotspot_photo_*", "")
    }

    val files: List<PrefsFile> = listOf(
        Provider, WakeWord, ImageQuestions, LegacyVisionProfile, Language, GeminiLive,
        GeminiDirect, GeminiDirectSecrets,
        AssistantSecretary, Interpreter,
        RemoteOpenAi, RemoteOpenAiSecrets, QuestionRouting, GlassesPhoto,
    )
}

package com.fersaiyan.cyanbridge.ai.live

/**
 * 📝 메모 보기 상단의 종류 필터 (#2098): the memo folder holds several kinds of notes now, so the
 * viewer can show just one of them instead of scrolling a mixed list.
 *
 * Everything the app writes into `Documents/W630_Memos` is recognised by where it lands:
 * - 🎙️ 북마크 — `<시각>_음성북마크.md` beside its `.wav` and snapshot ([VoiceBookmark]).
 * - 🔍 분실물 — the `ItemLocations` sub-folder ([ItemLocationTracker]).
 * - 📚 풀이노트 — the `StudyNotes/<과목>` sub-folders ([StudySolutionSaver]).
 * - 🎓 과외노트 — the `TutorNotes/<과목>` sub-folders ([TutorNoteSaver], P15).
 * - 📝 회의노트 — the `MeetingNotes` sub-folder ([MeetingSummarySaver], P19).
 * - 일반 메모 — every other `.md` at the top of the folder (save_memory_log, 📖 초서, 통역 기록 …).
 */
enum class W630MemoFilter(val label: String) {
    ALL("전체"),
    MEMO("일반 메모"),
    MEETING("📝 회의노트"),
    BOOKMARK("🎙️ 북마크"),
    ITEM_LOCATION("🔍 분실물"),
    STUDY("📚 풀이노트"),
    TUTOR("🎓 과외노트"),
    ;

    /** True when [file] belongs to this kind of note. */
    fun matches(file: W630File): Boolean = kindOf(file) == this || this == ALL

    companion object {
        /** The folder kinds, in the order the chips show them. */
        val CHIPS: List<W630MemoFilter> = listOf(ALL, MEMO, MEETING, BOOKMARK, ITEM_LOCATION, STUDY, TUTOR)

        /** Which kind of note [file] is (never [ALL]): a plain memo is everything else in the folder. */
        fun kindOf(file: W630File): W630MemoFilter {
            val path = file.pathLabel.replace('\\', '/')
            return when {
                path.contains("/TutorNotes/") -> TUTOR
                path.contains("/StudyNotes/") -> STUDY
                path.contains("/MeetingNotes/") -> MEETING
                path.contains("/ItemLocations/") -> ITEM_LOCATION
                file.name.endsWith("음성북마크.md", ignoreCase = true) || path.contains("/음성북마크/") -> BOOKMARK
                else -> MEMO
            }
        }

        /** [files] narrowed to [filter], keeping the newest-first order the store returned. */
        fun apply(files: List<W630File>, filter: W630MemoFilter): List<W630File> =
            if (filter == ALL) files else files.filter { filter.matches(it) }
    }
}

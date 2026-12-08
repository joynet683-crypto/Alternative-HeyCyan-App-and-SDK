package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.util.Log
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.json.JSONArray
import org.json.JSONObject

/**
 * 🧷 시선 잔상 기반 분실물·위치 기억 (#1894).
 *
 * The Live frames already show where the wearer puts things down; this keeps a small, private index
 * of those moments on the phone so "내 열쇠 어디 뒀지?" can be answered with the elapsed time and the
 * exact spot instead of a guess:
 *
 * - `save_item_location` → one record (name, place, time, snapshot) in [ItemLocationStore]
 * - `find_item_location` → the newest matching records, "10분 전 현관 신발장 위 파란 트레이 옆"
 *
 * Saving is silent by design: the model indexes what it saw and says nothing unless the user asked,
 * so the assistant never narrates a walk with "열쇠를 놓으셨네요" style chatter. Everything stays on
 * the phone (`Documents/W630_Memos/ItemLocations`) and nowhere else.
 */
object ItemLocationRules {
    /** The rule block appended to the secretary and 초서 instructions. */
    const val RULES: String =
        "[분실물·위치 기억]\n" +
            "- 배경 프레임에서 사용자가 열쇠·차키, 지갑, 안경, 휴대전화, 리모컨, 공구, 문서, 가방 같은 생활 " +
            "물건을 특정 자리에 내려놓는 장면이 분명히 보이면, 말하지 말고 조용히 " +
            "save_item_location(item_name, location_description)을 호출하십시오. 사용자에게 확인을 구하거나 " +
            "소리 내어 알리지 않습니다(도구 응답은 침묵으로 처리).\n" +
            "- \"내 OO 어디 뒀지?\", \"OO 어디 놨더라?\", \"OO 못 찾겠어\"라고 물으면 " +
            "find_item_location(query=\"OO\")을 호출하고, 돌아온 가장 최근 기록으로 \"10분 전 현관 신발장 위 " +
            "파란 트레이 옆에 두셨습니다\"처럼 경과 시간과 정확한 자리를 한 문장으로 답하십시오. 기록이 없으면 " +
            "없다고 한 문장으로 말하고, 지금 카메라에 보이면 보이는 곳을 알려 주십시오.\n" +
            "- 같은 물건을 다시 내려놓으면 새 기록이 가장 최근이 됩니다. 위치를 지어내지 말고 기록에 있는 " +
            "자리만 말하십시오."
}

/** One remembered placement: what it was, where it went down, when, and the frame that showed it. */
data class ItemLocation(
    val itemName: String,
    val locationDescription: String,
    val atMs: Long,
    /** Name of the snapshot beside the index in `Documents/W630_Memos/ItemLocations`, if any. */
    val snapshotName: String = "",
)

/**
 * The matching rules behind `find_item_location`, pure so they can be tested without Android.
 * Korean is written without reliable word spacing, so a query matches when the whole word appears in
 * the item name or the description, or when any word of the query does — "내 열쇠 어디 뒀지" still
 * finds "열쇠".
 */
object ItemLocationSearch {

    fun normalize(text: String): String = text.lowercase().filter { it.isLetterOrDigit() }

    /** Higher is a better match; 0 means this record is not a candidate. */
    fun score(record: ItemLocation, query: String): Int {
        val cleaned = normalize(query)
        if (cleaned.isEmpty()) return 0
        val name = normalize(record.itemName)
        val place = normalize(record.locationDescription)
        if (name.isEmpty() && place.isEmpty()) return 0
        var score = when {
            name.isNotEmpty() && name == cleaned -> 60
            name.isNotEmpty() && (name.contains(cleaned) || cleaned.contains(name)) -> 50
            place.contains(cleaned) -> 30
            else -> 0
        }
        val tokens = query.split(' ', ',', '·', '/', '?', '!')
            .map { normalize(it) }
            .filter { it.isNotEmpty() && it != "내" && it != "제" }
        val hits = tokens.count { token -> name.contains(token) || place.contains(token) }
        if (score == 0 && hits == 0) return 0
        score += hits * 5
        return score
    }

    /** The best matches, newest first inside the same score. */
    fun matches(records: List<ItemLocation>, query: String, limit: Int = 5): List<ItemLocation> =
        records
            .map { record -> record to score(record, query) }
            .filter { (_, score) -> score > 0 }
            .sortedWith(
                compareByDescending<Pair<ItemLocation, Int>> { (_, score) -> score }
                    .thenByDescending { (record, _) -> record.atMs },
            )
            .map { (record, _) -> record }
            .take(limit)

    /** "방금 전" / "10분 전" / "3시간 전" / "2일 전". */
    fun elapsed(nowMs: Long, atMs: Long): String {
        val minutes = ((nowMs - atMs).coerceAtLeast(0L)) / 60_000L
        return when {
            minutes < 1L -> "방금 전"
            minutes < 60L -> "${minutes}분 전"
            minutes < 60L * 24L -> "${minutes / 60L}시간 전"
            else -> "${minutes / (60L * 24L)}일 전"
        }
    }

    /** "10분 전 현관 신발장 위 파란 트레이 옆" — what the model reads back as one sentence. */
    fun describe(record: ItemLocation, nowMs: Long): String =
        "${elapsed(nowMs, record.atMs)} ${record.locationDescription.trim()}".trim()
}

/** Encodes the index for the phone (`item_locations.json` and the stored copy). */
object ItemLocationJson {
    private const val SCHEMA = "w630.item-locations.v1"

    fun encode(records: List<ItemLocation>): String {
        val items = JSONArray()
        records.forEach { record ->
            items.put(
                JSONObject()
                    .put("item_name", record.itemName)
                    .put("location_description", record.locationDescription)
                    .put("timestamp_ms", record.atMs)
                    .put("timestamp", ItemLocationStamp.iso(record.atMs))
                    .put("snapshot", record.snapshotName),
            )
        }
        return JSONObject()
            .put("schema", SCHEMA)
            .put("count", records.size)
            .put("items", items)
            .toString(2)
    }

    /** Reads the index back; a malformed or missing body is an empty list, never an exception. */
    fun decode(raw: String?): List<ItemLocation> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val root = JSONObject(raw)
            val items = root.optJSONArray("items") ?: return emptyList()
            (0 until items.length()).mapNotNull { index ->
                val item = items.optJSONObject(index) ?: return@mapNotNull null
                val name = item.optString("item_name").trim()
                if (name.isEmpty()) return@mapNotNull null
                ItemLocation(
                    itemName = name,
                    locationDescription = item.optString("location_description").trim(),
                    atMs = item.optLong("timestamp_ms"),
                    snapshotName = item.optString("snapshot"),
                )
            }
        }.getOrDefault(emptyList())
    }
}

/** The file-name stamps of the item index. */
object ItemLocationStamp {
    private val FILE = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
    private val ISO = DateTimeFormatter.ISO_OFFSET_DATE_TIME

    fun file(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        FILE.format(Instant.ofEpochMilli(atMs).atZone(zone))

    fun iso(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        ISO.format(Instant.ofEpochMilli(atMs).atZone(zone))

    /** A short, safe file-name fragment from the item name ("열쇠" → "열쇠", "카드 지갑" → "카드-지갑"). */
    fun slug(itemName: String): String {
        val slug = itemName.trim().lowercase().map { ch -> if (ch.isLetterOrDigit()) ch else '-' }
            .joinToString("")
            .split('-')
            .filter { it.isNotBlank() }
            .joinToString("-")
        return slug.take(20).trim('-').ifBlank { "item" }
    }
}

/**
 * The phone-side index: a small JSON list in this app's preferences (fast, private) mirrored to
 * `Documents/W630_Memos/ItemLocations/item_locations.json` with one JPEG snapshot per placement, so
 * the user can browse it in Obsidian or a file manager. Bounded to the newest [MAX_RECORDS] records.
 */
class ItemLocationStore(private val context: Context) {

    private val appContext = context.applicationContext

    fun records(): List<ItemLocation> = ItemLocationJson.decode(prefs().getString(KEY_RECORDS, "") ?: "")

    fun count(): Int = records().size

    /**
     * Stores one placement and returns what was kept. A snapshot is attached only when the newest
     * Live frame still shows the moment (within [SNAPSHOT_MAX_AGE_MS]).
     */
    fun save(
        itemName: String,
        locationDescription: String,
        atMs: Long = System.currentTimeMillis(),
        jpeg: ByteArray? = GeminiLiveFrameArchive.shared.latest()?.let { frame ->
            if (atMs - frame.capturedAtMs <= SNAPSHOT_MAX_AGE_MS) frame.jpeg else null
        },
    ): ItemLocation {
        val name = itemName.trim().ifBlank { "물건" }
        val record = ItemLocation(
            itemName = name.take(40),
            locationDescription = locationDescription.trim().take(160),
            atMs = atMs,
            snapshotName = writeSnapshot(name, jpeg, atMs),
        )
        val kept = (listOf(record) + records()).take(MAX_RECORDS)
        prefs().edit().putString(KEY_RECORDS, ItemLocationJson.encode(kept)).apply()
        mirror(kept)
        Log.i(TAG, "Item location saved name=${record.itemName} snapshot=${record.snapshotName.isNotBlank()}")
        return record
    }

    /** The newest matching placements, best match first. */
    fun search(query: String, nowMs: Long = System.currentTimeMillis(), limit: Int = 5): List<ItemLocation> =
        ItemLocationSearch.matches(records(), query, limit).also { matches ->
            Log.i(TAG, "Item location search query=${query.take(30)} matches=${matches.size}")
        }

    private fun writeSnapshot(itemName: String, jpeg: ByteArray?, atMs: Long): String {
        if (jpeg == null || jpeg.isEmpty()) return ""
        val name = "item_${ItemLocationStamp.file(atMs)}_${ItemLocationStamp.slug(itemName)}.jpg"
        return runCatching {
            W630DocumentStore(appContext).write(
                folder = FOLDER,
                displayName = name,
                mimeType = "image/jpeg",
                bytes = jpeg,
            )
            name
        }.getOrElse { error ->
            Log.w(TAG, "Item snapshot not stored: ${error.javaClass.simpleName}")
            ""
        }
    }

    /** Rewrites the visible index in `Documents/W630_Memos/ItemLocations` (one file, never a copy). */
    private fun mirror(records: List<ItemLocation>) {
        runCatching {
            val store = W630DocumentStore(appContext)
            store.files(W630Folder.MEMOS)
                .filter { file -> file.name == MIRROR_NAME && file.pathLabel.contains("$FOLDER/") }
                .forEach { file -> file.contentUri?.let { appContext.contentResolver.delete(it, null, null) } }
            store.write(
                folder = FOLDER,
                displayName = MIRROR_NAME,
                mimeType = "application/json",
                bytes = ItemLocationJson.encode(records).toByteArray(Charsets.UTF_8),
            )
        }.onFailure { error -> Log.w(TAG, "Item index mirror failed: ${error.javaClass.simpleName}") }
    }

    private fun prefs() = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    companion object {
        private const val TAG = "ItemLocationStore"
        private const val PREFS = "w630_item_locations"
        private const val KEY_RECORDS = "records"
        /** `Documents/W630_Memos/ItemLocations` — beside the memos, so Obsidian sees it too. */
        const val FOLDER = "W630_Memos/ItemLocations"
        const val MIRROR_NAME = "item_locations.json"
        const val MAX_RECORDS = 200
        /** An older frame no longer shows what the user was looking at when they put it down. */
        const val SNAPSHOT_MAX_AGE_MS = 12_000L
    }
}

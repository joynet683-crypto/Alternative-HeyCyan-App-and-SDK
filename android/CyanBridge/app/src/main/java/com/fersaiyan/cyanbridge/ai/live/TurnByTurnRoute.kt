package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.util.Log
import com.fersaiyan.cyanbridge.network.InternetRoute
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/** One coordinate pair, as the route services hand it over. */
data class GeoPoint(val lat: Double, val lng: Double)

/**
 * One turn of a route: the maneuver itself and the distance that leads to it.
 *
 * [distanceToM] is how far the previous maneuver (or the start) is from this one — that is what the
 * voice guide compares the walker against. [remainingM] is how much route is left behind this
 * maneuver, for the `1.2km 남음` line.
 */
data class RouteManeuver(
    val instruction: String,
    val road: String,
    val arrow: String,
    val type: String,
    val modifier: String,
    val distanceToM: Double,
    val lat: Double,
    val lng: Double,
    val remainingM: Double,
) {
    /** `↱ 우회전 · 유천길` — the one-line label a panel or a prompt uses. */
    val label: String get() = if (road.isBlank()) "$arrow $instruction" else "$arrow $instruction · $road"
}

/** A whole route: its turns, its length and the mode it was walked/driven in. */
data class NavRoute(
    val query: String,
    val destination: GeoPoint,
    val totalDistanceM: Double,
    val totalDurationSec: Double,
    val maneuvers: List<RouteManeuver>,
    /** `OSRM` or `Valhalla` — which free service the route came from. */
    val source: String,
    val mode: NavTravelMode,
) {
    /** `1.2km · 약 16분` for the chip and the prompt. */
    val summary: String get() = "${NavInstructionText.distanceLabel(totalDistanceM)} · 약 ${minutes}분"

    val minutes: Int get() = (totalDurationSec / 60.0).roundToInt().coerceAtLeast(1)

    /** What the session is told when the route is ready. */
    fun promptLine(): String = buildString {
        append("[시스템 지시 · 🧭 음성 길안내 준비] 목적지 ")
        append(query)
        append("까지 ")
        append(mode.label)
        append(" 경로를 받았습니다. 총 ")
        append(NavInstructionText.distanceLabel(totalDistanceM))
        append(", 약 ")
        append(minutes)
        append("분. 지금부터 귀로 듣는 단계별 안내가 함께 나갑니다. ")
        maneuvers.take(3).forEach { append("${it.label}, ") }
        append("순서입니다. 이 지시에는 답하지 말고, 사용자가 길을 물으면 이 경로를 기준으로 1문장으로 답하십시오. " +
            "지도 앱 안내와 다르면 지도 앱이 아니라 이 경로를 따르십시오. " +
            "이제 회전은 앱이 직접 음성으로 읽어 주므로 [GPS 위치 업데이트]에 답하지 말고, " +
            "사용자가 묻거나 위험이 보일 때만 말하십시오.")
    }
}

/** The Korean wording of every maneuver, plus the walking-distance phrases the voice guide speaks. */
object NavInstructionText {

    /** OSRM's maneuver `type`/`modifier` (and Valhalla's numeric type) as a short Korean action. */
    fun short(type: String, modifier: String, roundaboutExit: Int = 0): String = when (type) {
        "arrive" -> "목적지 도착"
        "depart" -> "출발"
        "roundabout", "rotary" -> if (roundaboutExit > 0) "회전교차로 ${roundaboutExit}번째 출구" else "회전교차로"
        "merge" -> if (modifier == "left") "좌측 합류" else if (modifier == "right") "우측 합류" else "합류"
        "fork" -> when (modifier) {
            "left", "slight left" -> "좌측 길"
            "right", "slight right" -> "우측 길"
            else -> "갈림길"
        }
        "on ramp" -> "진입로"
        "off ramp" -> if (modifier == "left") "좌측 출구" else if (modifier == "right") "우측 출구" else "출구"
        "end of road" -> if (modifier == "left") "좌회전" else if (modifier == "right") "우회전" else "도로 끝"
        "continue", "new name", "notification", "use lane" -> if (modifier == "straight" || modifier.isBlank()) {
            "직진"
        } else {
            turn(modifier)
        }
        else -> turn(modifier)
    }

    private fun turn(modifier: String): String = when (modifier) {
        "left" -> "좌회전"
        "right" -> "우회전"
        "slight left" -> "조금 좌회전"
        "slight right" -> "조금 우회전"
        "sharp left" -> "급좌회전"
        "sharp right" -> "급우회전"
        "uturn" -> "유턴"
        "straight" -> "직진"
        else -> "직진"
    }

    /** Valhalla's numeric maneuver type as the same short action. */
    fun fromValhallaType(type: Int, instruction: String): String = when (type) {
        4, 5, 6 -> "목적지 도착"
        1, 2, 3 -> "출발"
        12, 13 -> "유턴"
        26, 27 -> "회전교차로"
        else -> instruction.ifBlank { "직진" }
    }

    /** The arrow a compact chip shows. */
    fun arrow(type: String, modifier: String): String = when {
        type == "arrive" -> "🏁"
        type == "roundabout" || type == "rotary" -> "↻"
        modifier.startsWith("slight right") || modifier == "right" -> "↱"
        modifier.startsWith("slight left") || modifier == "left" -> "↰"
        modifier == "uturn" -> "⤸"
        else -> "⬆"
    }

    /** The arrow for a Valhalla numeric type. */
    fun valhallaArrow(type: Int): String = when (type) {
        4, 5, 6 -> "🏁"
        9, 10, 11, 18, 20, 23, 37 -> "↱"
        14, 15, 16, 19, 21, 24, 38 -> "↰"
        12, 13 -> "⤸"
        26, 27 -> "↻"
        else -> "⬆"
    }

    /** `80미터`, `1.2킬로미터` — Korean navigation style, metres under a kilometre. */
    fun distanceLabel(meters: Double): String {
        if (!meters.isFinite() || meters <= 0.0) return "0미터"
        return if (meters < 1000.0) {
            val rounded = (meters / 10.0).roundToInt() * 10
            "${rounded.coerceAtLeast(10)}미터"
        } else {
            String.format(Locale.US, "%.1f킬로미터", meters / 1000.0)
        }
    }

    /** `약 80미터 앞에서 우회전입니다` — what the ear hears, distance first. */
    fun spoken(distanceM: Int, instruction: String, road: String = ""): String {
        val action = instruction.ifBlank { "직진" }
        val where = if (road.isBlank()) "" else " ${road} 방향입니다."
        return if (distanceM <= 0) {
            "지금 ${action}하세요.$where"
        } else {
            "약 ${distanceLabel(distanceM.toDouble())} 앞에서 ${action}입니다.$where"
        }
    }

    /** `안내를 시작합니다. 총 1.2킬로미터, 약 16분 걸립니다.` */
    fun start(route: NavRoute): String =
        "안내를 시작합니다. 총 ${distanceLabel(route.totalDistanceM)}, 약 ${route.minutes}분 걸립니다."

    const val ARRIVED: String = "목적지 부근에 도착했습니다."
}

/**
 * 🧭 음성 길안내's route source: free, key-less OpenStreetMap services.
 *
 * - 지오코딩: Nominatim (`accept-language=ko`), then Photon.
 * - 경로: OSRM's foot/driving profiles (turn-by-turn steps), then Valhalla's pedestrian/auto costing
 *   (whose Korean instructions come from the service itself).
 *
 * Nothing is cached server-side by the app, and no key or account is involved. Every call is
 * best-effort: a destination that cannot be found, or a service that does not answer, returns null
 * and the existing map-app deep link still guides the user.
 */
object TurnByTurnRouter {
    private const val TAG = "TurnByTurnRouter"

    private const val NOMINATIM = "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=1&accept-language=ko&q="
    private const val PHOTON = "https://photon.komoot.io/api/?limit=1&q="
    private const val OSRM = "https://router.project-osrm.org/route/v1/"
    private const val VALHALLA = "https://valhalla1.openstreetmap.de/route"

    /** Nominatim's usage policy asks for a real, identifying agent. */
    private const val USER_AGENT = "W630Gemini/1.0 (com.joynet.w630gemini; Android)"

    @Volatile
    private var client: OkHttpClient? = null

    private fun http(context: Context): OkHttpClient = client ?: synchronized(this) {
        client ?: OkHttpClient.Builder()
            // Live video may bind the process to the glasses' Wi-Fi Direct network; the route must
            // still go out over the phone's internet connection.
            .socketFactory(InternetRoute.socketFactory(context.applicationContext))
            .dns(InternetRoute.dns(context.applicationContext))
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(9, TimeUnit.SECONDS)
            .callTimeout(14, TimeUnit.SECONDS)
            .build()
            .also { client = it }
    }

    /**
     * The route from [origin] to [destination] in [mode]. Null for 대중교통 (no free step API: the map
     * app guides that), a missing origin, an unknown place, or an unreachable service.
     *
     * 걷기는 Valhalla 의 보행자 경로를 먼저 씁니다 — OSRM 공개 서버는 차량 프로필만 돌려서 일방통행·
     * 자동차 전용 도로를 걷기 경로로 내놓기 때문입니다. 운전은 OSRM 을 먼저 쓰고 Valhalla 자동차를 예비로 둡니다.
     */
    suspend fun route(
        context: Context,
        destination: String,
        origin: LiveLocationFix?,
        mode: NavTravelMode,
    ): NavRoute? = withContext(Dispatchers.IO) {
        val query = destination.trim()
        if (query.isEmpty() || origin == null) return@withContext null
        if (mode == NavTravelMode.TRANSIT) return@withContext null
        val target = geocode(context, query) ?: return@withContext null
        when (mode) {
            NavTravelMode.WALK -> valhallaRoute(context, origin, target, query, mode)
                ?: osrmRoute(context, origin, target, query, mode, "driving")
            NavTravelMode.DRIVE -> osrmRoute(context, origin, target, query, mode, "driving")
                ?: valhallaRoute(context, origin, target, query, mode)
            NavTravelMode.TRANSIT -> null
        }
    }

    /** The destination's coordinates: a typed `35.07,128.06`, else Nominatim, else Photon. */
    suspend fun geocode(context: Context, query: String): GeoPoint? {
        parseCoordinates(query)?.let { return it }
        val encoded = encode(query)
        fetch(context, NOMINATIM + encoded)?.let { json ->
            parseNominatim(json)?.let { return it }
        }
        fetch(context, PHOTON + encoded)?.let { json ->
            parsePhoton(json)?.let { return it }
        }
        return null
    }

    /** `35.0772, 128.0638` typed or spoken ("35.0772 128.0638"). */
    fun parseCoordinates(raw: String): GeoPoint? {
        val match = Regex("(-?\\d{1,3}\\.\\d{3,})\\s*[, ]\\s*(-?\\d{1,3}\\.\\d{3,})").find(raw.trim())
            ?: return null
        val first = match.groupValues[1].toDoubleOrNull() ?: return null
        val second = match.groupValues[2].toDoubleOrNull() ?: return null
        val (lat, lng) = if (first in -90.0..90.0 && second in -180.0..180.0) first to second else second to first
        if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return null
        return GeoPoint(lat, lng)
    }

    fun parseNominatim(json: String): GeoPoint? = runCatching {
        val array = org.json.JSONArray(json)
        val first = array.optJSONObject(0) ?: return null
        val lat = first.optString("lat").toDoubleOrNull() ?: return null
        val lon = first.optString("lon").toDoubleOrNull() ?: return null
        GeoPoint(lat, lon)
    }.getOrNull()

    fun parsePhoton(json: String): GeoPoint? = runCatching {
        val features = JSONObject(json).optJSONArray("features") ?: return null
        val geometry = features.optJSONObject(0)?.optJSONObject("geometry") ?: return null
        val coordinates = geometry.optJSONArray("coordinates") ?: return null
        val lng = coordinates.optDouble(0, Double.NaN)
        val lat = coordinates.optDouble(1, Double.NaN)
        if (lat.isNaN() || lng.isNaN()) return null
        GeoPoint(lat, lng)
    }.getOrNull()

    private suspend fun osrmRoute(
        context: Context,
        origin: LiveLocationFix,
        target: GeoPoint,
        query: String,
        mode: NavTravelMode,
        profile: String,
    ): NavRoute? {
        val url = OSRM + profile + "/" +
            String.format(Locale.US, "%.6f,%.6f;%.6f,%.6f", origin.longitude, origin.latitude, target.lng, target.lat) +
            "?overview=false&steps=true&alternatives=false&annotations=false"
        val json = fetch(context, url) ?: return null
        return parseOsrm(json, query, mode)
            ?: run {
                Log.i(TAG, "OSRM returned no usable route for $profile")
                null
            }
    }

    /** OSRM's `route/v1` answer as a [NavRoute]; pure, so the parsing can be tested. */
    fun parseOsrm(json: String, query: String, mode: NavTravelMode): NavRoute? = runCatching {
        val root = JSONObject(json)
        if (!root.optString("code").equals("Ok", ignoreCase = true)) return null
        val route = root.optJSONArray("routes")?.optJSONObject(0) ?: return null
        val totalM = route.optDouble("distance", 0.0)
        val totalSec = route.optDouble("duration", 0.0)
        val legs = route.optJSONArray("legs") ?: return null
        val steps = mutableListOf<JSONObject>()
        for (index in 0 until legs.length()) {
            val leg = legs.optJSONObject(index) ?: continue
            val legSteps = leg.optJSONArray("steps") ?: continue
            for (stepIndex in 0 until legSteps.length()) {
                legSteps.optJSONObject(stepIndex)?.let { steps += it }
            }
        }
        if (steps.size < 2) return null
        val remaining = DoubleArray(steps.size)
        var accumulated = 0.0
        for (index in steps.indices.reversed()) {
            accumulated += steps[index].optDouble("distance", 0.0)
            remaining[index] = accumulated
        }
        val maneuvers = mutableListOf<RouteManeuver>()
        for (index in 1 until steps.size) {
            val step = steps[index]
            val maneuver = step.optJSONObject("maneuver") ?: continue
            val location = maneuver.optJSONArray("location") ?: continue
            val type = maneuver.optString("type")
            val modifier = maneuver.optString("modifier")
            val exit = if (maneuver.has("exit")) maneuver.optInt("exit") else 0
            maneuvers += RouteManeuver(
                instruction = NavInstructionText.short(type, modifier, exit),
                road = step.optString("name").trim(),
                arrow = NavInstructionText.arrow(type, modifier),
                type = type,
                modifier = modifier,
                distanceToM = steps[index - 1].optDouble("distance", 0.0),
                lat = location.optDouble(0, Double.NaN),
                lng = location.optDouble(1, Double.NaN),
                remainingM = remaining[index],
            )
        }
        val usable = maneuvers.filter { it.lat.isFinite() && it.lng.isFinite() }
        if (usable.isEmpty()) return null
        NavRoute(
            query = query,
            destination = GeoPoint(usable.last().lat, usable.last().lng),
            totalDistanceM = if (totalM > 0.0) totalM else remaining[0],
            totalDurationSec = totalSec,
            maneuvers = usable,
            source = "OSRM",
            mode = mode,
        )
    }.getOrNull()

    private suspend fun valhallaRoute(
        context: Context,
        origin: LiveLocationFix,
        target: GeoPoint,
        query: String,
        mode: NavTravelMode,
    ): NavRoute? {
        val costing = if (mode == NavTravelMode.WALK) "pedestrian" else "auto"
        val body = JSONObject()
            .put(
                "locations",
                org.json.JSONArray()
                    .put(JSONObject().put("lat", origin.latitude).put("lon", origin.longitude))
                    .put(JSONObject().put("lat", target.lat).put("lon", target.lng)),
            )
            .put("costing", costing)
            .put("units", "kilometers")
            .put("language", "ko-KR")
            .toString()
        val json = post(context, VALHALLA, body) ?: return null
        return parseValhalla(json, query, mode)
    }

    /** Valhalla's `route` answer as a [NavRoute]; its maneuvers arrive already in Korean. */
    fun parseValhalla(json: String, query: String, mode: NavTravelMode): NavRoute? = runCatching {
        val trip = JSONObject(json).optJSONObject("trip") ?: return null
        val legs = trip.optJSONArray("legs") ?: return null
        val leg = legs.optJSONObject(0) ?: return null
        val maneuversJson = leg.optJSONArray("maneuvers") ?: return null
        val shape = decodePolyline(leg.optString("shape"))
        val summary = trip.optJSONObject("summary")
        val totalKm = summary?.optDouble("length", 0.0) ?: 0.0
        val totalSec = summary?.optDouble("time", 0.0) ?: 0.0
        val lengths = DoubleArray(maneuversJson.length())
        for (index in 0 until maneuversJson.length()) {
            lengths[index] = (maneuversJson.optJSONObject(index)?.optDouble("length", 0.0) ?: 0.0) * 1000.0
        }
        val remaining = DoubleArray(maneuversJson.length())
        var accumulated = 0.0
        for (index in lengths.indices.reversed()) {
            accumulated += lengths[index]
            remaining[index] = accumulated
        }
        val maneuvers = mutableListOf<RouteManeuver>()
        for (index in 1 until maneuversJson.length()) {
            val entry = maneuversJson.optJSONObject(index) ?: continue
            val type = entry.optInt("type", 0)
            val instruction = NavInstructionText.fromValhallaType(
                type,
                entry.optString("verbal_pre_transition_instruction")
                    .ifBlank { entry.optString("instruction") },
            )
            val at = shape.getOrNull(entry.optInt("begin_shape_index", -1))
            maneuvers += RouteManeuver(
                instruction = instruction,
                road = "",
                arrow = NavInstructionText.valhallaArrow(type),
                type = "valhalla-$type",
                modifier = "",
                distanceToM = if (index > 0) lengths[index - 1] else 0.0,
                lat = at?.lat ?: Double.NaN,
                lng = at?.lng ?: Double.NaN,
                remainingM = remaining[index],
            )
        }
        val usable = maneuvers.filter { it.lat.isFinite() && it.lng.isFinite() }
        if (usable.isEmpty()) return null
        NavRoute(
            query = query,
            destination = GeoPoint(usable.last().lat, usable.last().lng),
            totalDistanceM = if (totalKm > 0.0) totalKm * 1000.0 else remaining.firstOrNull() ?: 0.0,
            totalDurationSec = totalSec,
            maneuvers = usable,
            source = "Valhalla",
            mode = mode,
        )
    }.getOrNull()

    /** Google's encoded polyline (precision 6, Valhalla's shape format) as coordinates. */
    fun decodePolyline(encoded: String, precision: Int = 6): List<GeoPoint> {
        if (encoded.isEmpty()) return emptyList()
        val factor = Math.pow(10.0, precision.toDouble())
        val points = mutableListOf<GeoPoint>()
        var index = 0
        var lat = 0L
        var lng = 0L
        while (index < encoded.length) {
            var shift = 0
            var result = 0L
            var byte: Int
            do {
                if (index >= encoded.length) return points
                byte = encoded[index++].code - 63
                result = result or ((byte and 0x1F).toLong() shl shift)
                shift += 5
            } while (byte >= 0x20)
            lat += if (result and 1L != 0L) (result shr 1).inv() else (result shr 1)
            shift = 0
            result = 0L
            do {
                if (index >= encoded.length) return points
                byte = encoded[index++].code - 63
                result = result or ((byte and 0x1F).toLong() shl shift)
                shift += 5
            } while (byte >= 0x20)
            lng += if (result and 1L != 0L) (result shr 1).inv() else (result shr 1)
            points += GeoPoint(lat / factor, lng / factor)
        }
        return points
    }

    private fun fetch(context: Context, url: String): String? = runCatching {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .get()
            .build()
        http(context).newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                Log.i(TAG, "HTTP ${response.code} from ${request.url.host}")
                return null
            }
            response.body?.string()
        }
    }.onFailure { error ->
        Log.i(TAG, "Request failed (${error.javaClass.simpleName})")
    }.getOrNull()

    private fun post(context: Context, url: String, body: String): String? = runCatching {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
        http(context).newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                Log.i(TAG, "HTTP ${response.code} from ${request.url.host}")
                return null
            }
            response.body?.string()
        }
    }.onFailure { error ->
        Log.i(TAG, "Request failed (${error.javaClass.simpleName})")
    }.getOrNull()

    private fun encode(value: String): String =
        runCatching { java.net.URLEncoder.encode(value, "UTF-8") }.getOrDefault(value)
}

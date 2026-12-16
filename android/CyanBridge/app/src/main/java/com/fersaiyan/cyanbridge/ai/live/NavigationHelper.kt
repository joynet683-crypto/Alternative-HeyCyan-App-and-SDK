package com.fersaiyan.cyanbridge.ai.live

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import java.net.URLEncoder

/** How the user travels; [id] is what the `navigate_to_place` tool receives. */
enum class NavTravelMode(val id: String, val label: String) {
    WALK("WALK", "도보"),
    TRANSIT("TRANSIT", "대중교통"),
    DRIVE("DRIVE", "자동차"),
    ;

    companion object {
        /** A tool argument, a stored id or what the user said ("걸어서", "버스로", "운전해서"). */
        fun fromId(raw: String?): NavTravelMode {
            val clean = raw?.trim()?.uppercase().orEmpty()
            if (clean.isEmpty()) return TRANSIT
            return values().firstOrNull { it.id == clean }
                ?: values().firstOrNull { clean.contains(it.label) }
                ?: when {
                    clean.contains("WALK") || clean.contains("FOOT") || clean.contains("걷") || clean.contains("걸") -> WALK
                    clean.contains("DRIVE") || clean.contains("CAR") || clean.contains("운전") || clean.contains("차로") -> DRIVE
                    else -> TRANSIT
                }
        }
    }
}

/**
 * 🧭 길안내: hands a destination to whichever Korean map app this phone actually has, and says which
 * one opened. The list is ordered by what Korean drivers use (네이버 지도 → 카카오맵 → 티맵 →
 * 구글 지도) and every entry is a documented deep link, so no map SDK or API key is involved.
 *
 * Deep links are fixed strings only: a destination the user said is URL-encoded into the query, so
 * nothing else can be steered through it. Every lookup and launch is best-effort — an app that is
 * missing simply falls through to the next one.
 */
object NavigationHelper {
    private const val TAG = "NavigationHelper"

    /** What one map app needs, in the order it is tried. */
    internal data class Candidate(val appLabel: String, val uri: String)

    internal fun candidates(destination: String, mode: NavTravelMode): List<Candidate> {
        val name = encode(destination)
        val naver = buildList {
            when (mode) {
                NavTravelMode.WALK -> add(Candidate("네이버 지도", "nmap://route/walk?dname=$name&appname=$APP_ID"))
                NavTravelMode.TRANSIT -> add(Candidate("네이버 지도", "nmap://route/public?dname=$name&appname=$APP_ID"))
                NavTravelMode.DRIVE -> add(Candidate("네이버 지도", "nmap://route/car?dname=$name&appname=$APP_ID"))
            }
            add(Candidate("네이버 지도", "nmap://search?query=$name&appname=$APP_ID"))
        }
        val kakao = listOf(
            Candidate("카카오맵", "kakaomap://search?q=$name"),
        )
        val tmap = listOf(
            Candidate("티맵", "tmap://search?searchKeyword=$name"),
        )
        val google = buildList {
            add(
                Candidate(
                    "구글 지도",
                    "https://www.google.com/maps/dir/?api=1&destination=$name&travelmode=" +
                        when (mode) {
                            NavTravelMode.WALK -> "walking"
                            NavTravelMode.TRANSIT -> "transit"
                            NavTravelMode.DRIVE -> "driving"
                        },
                ),
            )
        }
        return naver + kakao + tmap + google
    }

    /**
     * Opens route guidance to [destination] in the first map app that accepts it. Returns the app's
     * Korean name, or null when this phone has no app that understands any of the links.
     */
    fun openRoute(context: Context, destination: String, mode: NavTravelMode): String? {
        val clean = destination.trim()
        if (clean.isEmpty()) return null
        val appContext = context.applicationContext
        for (candidate in candidates(clean, mode)) {
            val intent = runCatching {
                Intent(Intent.ACTION_VIEW, Uri.parse(candidate.uri)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }.getOrNull() ?: continue
            // The browser understands every https link; a map app is what the user wants, so the
            // Google step names the Maps package and the plain URL stays as the last resort.
            val target = if (candidate.appLabel == "구글 지도") intent.setPackage(GOOGLE_MAPS_PACKAGE) else intent
            if (target.resolveActivity(appContext.packageManager) == null && candidate.appLabel != "구글 지도") continue
            val launched = runCatching { appContext.startActivity(target) }
            if (launched.isSuccess) {
                Log.i(TAG, "Navigation opened in ${candidate.appLabel} (${mode.id})")
                return candidate.appLabel
            }
            Log.d(TAG, "${candidate.appLabel} did not open: ${launched.exceptionOrNull()?.javaClass?.simpleName}")
        }
        // Last resort: the plain URL, which always has a browser or Maps to open it.
        val fallback = runCatching {
            appContext.startActivity(
                Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse(
                        "https://www.google.com/maps/dir/?api=1&destination=" + encode(clean),
                    ),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
        return if (fallback.isSuccess) "웹 지도" else null
    }

    private fun encode(value: String): String =
        runCatching { URLEncoder.encode(value, "UTF-8") }.getOrDefault(value)

    private const val APP_ID = "com.joynet.geminipocket"
    private const val GOOGLE_MAPS_PACKAGE = "com.google.android.apps.maps"
}

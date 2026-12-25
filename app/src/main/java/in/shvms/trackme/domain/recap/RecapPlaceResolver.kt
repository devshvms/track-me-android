package `in`.shvms.trackme.domain.recap

import android.content.Context
import android.content.SharedPreferences
import android.location.Address
import android.location.Geocoder
import android.os.Build
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class ResolvedRecapPlace(
    val city: String?,
    val countryCode: String?,
    val countryName: String?,
)

/**
 * Resolves city-level place names and countries for recap trips using the platform [Geocoder]
 * on coordinates rounded to ~1 km, backed by a dedicated local cache (`trackme_recap_place_cache`).
 *
 * SCOPE_1.9.8 §13:
 * - City names only, never street names or coordinates.
 * - On lookup failure, returns `null` city so the caller falls back to the short trip date
 *   (never `"Unknown"` and never coordinates).
 */
class RecapPlaceResolver internal constructor(
    private val prefs: SharedPreferences,
    private val geocodeLookup: suspend (lat: Double, lng: Double, locale: Locale) -> Address?,
) {
    constructor(context: Context) : this(
        prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
        geocodeLookup = { lat, lng, locale -> platformGeocode(context.applicationContext, lat, lng, locale) },
    )

    suspend fun resolve(
        lat: Double?,
        lng: Double?,
        appLanguageCode: String,
    ): ResolvedRecapPlace {
        if (lat == null || lng == null || !lat.isFinite() || !lng.isFinite()) {
            return ResolvedRecapPlace(null, null, null)
        }
        val roundedLat = roundToApproxOneKm(lat)
        val roundedLng = roundToApproxOneKm(lng)
        val locale = localeForAppLanguage(appLanguageCode)
        val key = cacheKey(locale.language, roundedLat, roundedLng)

        readFromCache(key)?.let { return it }

        val address = withContext(Dispatchers.IO) {
            withTimeoutOrNull(GEOCODE_TIMEOUT_MS) {
                runCatching { geocodeLookup(roundedLat, roundedLng, locale) }.getOrNull()
            }
        } ?: return ResolvedRecapPlace(null, null, null)

        val city = extractCity(address)
        val countryCode = address.countryCode?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.length == 2 }
        val countryName = countryCode?.let {
            Locale("", it).getDisplayCountry(locale).takeIf { name -> name.isNotBlank() }
        } ?: address.countryName?.trim()?.takeIf { it.isNotBlank() }

        val resolved = ResolvedRecapPlace(city, countryCode, countryName)
        if (city != null || countryCode != null) {
            writeToCache(key, resolved)
        }
        return resolved
    }

    private fun readFromCache(key: String): ResolvedRecapPlace? {
        val raw = prefs.getString(key, null) ?: return null
        val parts = raw.split(CACHE_SEP, limit = 3)
        if (parts.size < 3) return null
        return ResolvedRecapPlace(
            city = parts[0].ifBlank { null },
            countryCode = parts[1].ifBlank { null },
            countryName = parts[2].ifBlank { null },
        )
    }

    private fun writeToCache(key: String, place: ResolvedRecapPlace) {
        val value = listOf(
            place.city.orEmpty().replace(CACHE_SEP, " "),
            place.countryCode.orEmpty().replace(CACHE_SEP, ""),
            place.countryName.orEmpty().replace(CACHE_SEP, " "),
        ).joinToString(CACHE_SEP)
        prefs.edit().putString(key, value).apply()
    }

    companion object {
        internal const val PREFS_NAME = "trackme_recap_place_cache"
        private const val CACHE_SEP = "|"
        private const val GEOCODE_TIMEOUT_MS = 2_500L

        /** Rounds to 0.01° (~1.1 km at the equator) so exact coordinates never leave the device. */
        internal fun roundToApproxOneKm(degrees: Double): Double =
            (degrees * 100.0).roundToLong() / 100.0

        internal fun cacheKey(language: String, roundedLat: Double, roundedLng: Double): String =
            String.format(Locale.ROOT, "%s_%.2f_%.2f", language, roundedLat, roundedLng)

        internal fun extractCity(address: Address): String? =
            listOf(address.locality, address.subAdminArea, address.adminArea)
                .firstNotNullOfOrNull { it?.trim()?.takeIf { name -> name.isNotBlank() } }

        internal fun flagEmojiForCountryCode(countryCode: String?): String {
            val code = countryCode?.trim()?.uppercase(Locale.ROOT) ?: return ""
            if (code.length != 2 || code.any { it !in 'A'..'Z' }) return ""
            val first = Character.codePointAt(code, 0) - 'A'.code + 0x1F1E6
            val second = Character.codePointAt(code, 1) - 'A'.code + 0x1F1E6
            return String(Character.toChars(first)) + String(Character.toChars(second))
        }

        internal fun localeForAppLanguage(code: String): Locale = when (code) {
            "zh" -> Locale.SIMPLIFIED_CHINESE
            "es", "fr", "de", "hi", "ja", "en" -> Locale(code)
            else -> Locale.getDefault()
        }

        private suspend fun platformGeocode(
            context: Context,
            lat: Double,
            lng: Double,
            locale: Locale,
        ): Address? {
            if (!Geocoder.isPresent()) return null
            val geocoder = Geocoder(context, locale)
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                suspendCancellableCoroutine { cont ->
                    geocoder.getFromLocation(lat, lng, 1, object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<Address>) {
                            if (cont.isActive) cont.resume(addresses.firstOrNull())
                        }
                        override fun onError(errorMessage: String?) {
                            if (cont.isActive) cont.resume(null)
                        }
                    })
                }
            } else {
                @Suppress("DEPRECATION")
                geocoder.getFromLocation(lat, lng, 1)?.firstOrNull()
            }
        }
    }
}

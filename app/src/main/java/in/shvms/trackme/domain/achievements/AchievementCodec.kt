package `in`.shvms.trackme.domain.achievements

import `in`.shvms.trackme.domain.model.RidePersona
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * TASK-422: the `earnedAchievementsJson` column, shared byte-for-meaning with iOS.
 *
 * `{"schemaVersion":1,"awards":[{"type","persona","value","previousBest","earnedAt","isCurrentRecord"}]}`
 *
 * Adding a type or a field keeps version 1. The version rises only when an old reader would
 * misunderstand the payload, so a higher version is neither shown nor overwritten.
 */
object AchievementCodec {

    const val SCHEMA_VERSION = 1

    /**
     * Awards this build understands, in presentation order. Anything unreadable is left out. Includes
     * types that are switched off; a surface shows only those in [AchievementType.evaluated].
     */
    fun decode(json: String?): List<EarnedAchievement> {
        val root = parse(json) ?: return emptyList()
        if (root.optInt(VERSION, 0) !in 1..SCHEMA_VERSION) return emptyList()
        return awardObjects(root).mapNotNull(::decodeAward).distinctBy { it.type }.sortedBy { it.type }
    }

    /**
     * The payload to store for [awards], or null when there is nothing to store.
     *
     * [existingJson] is what the row holds now. Only the [evaluated] types are replaced. Everything
     * else is carried over untouched: types that are switched off, and types and fields written by a
     * newer build. So neither a switch nor an older app can erase an award the rider has earned.
     */
    fun encode(
        awards: List<EarnedAchievement>,
        evaluated: Set<AchievementType>,
        existingJson: String? = null,
    ): String? {
        val root = parse(existingJson) ?: JSONObject()
        if (root.optInt(VERSION, SCHEMA_VERSION) > SCHEMA_VERSION) return existingJson

        val existing = awardObjects(root)
        val payload = JSONArray()
        awards.filter { it.type in evaluated }.sortedBy { it.type }.forEach { award ->
            val carried = existing.firstOrNull { it.optString(TYPE) == award.type.wireName } ?: JSONObject()
            payload.put(encodeAward(award, carried))
        }
        existing.filter { AchievementType.fromWireName(it.optString(TYPE)) !in evaluated }.forEach { payload.put(it) }

        root.put(VERSION, SCHEMA_VERSION).put(AWARDS, payload)
        return if (payload.length() == 0 && root.length() == 2) null else root.toString()
    }

    private fun encodeAward(award: EarnedAchievement, into: JSONObject): JSONObject {
        into.put(TYPE, award.type.wireName)
            .put(PERSONA, award.persona.name)
            .put(VALUE, award.value)
            .put(EARNED_AT, award.earnedAtEpochMillis)
        if (award.previousBest != null) into.put(PREVIOUS_BEST, award.previousBest) else into.remove(PREVIOUS_BEST)
        if (award.type.isRecord) into.put(CURRENT, award.isCurrentRecord) else into.remove(CURRENT)
        return into
    }

    private fun decodeAward(item: JSONObject): EarnedAchievement? {
        val type = AchievementType.fromWireName(item.optString(TYPE)) ?: return null
        val persona = RidePersona.entries.firstOrNull { it.name == item.optString(PERSONA) } ?: return null
        val value = item.positiveNumber(VALUE) ?: return null
        val earnedAt = (item.opt(EARNED_AT) as? Number)?.toLong() ?: return null
        val previousBest = item.positiveNumber(PREVIOUS_BEST)
        if (type.isRecord && previousBest == null) return null
        return EarnedAchievement(
            type = type,
            persona = persona,
            value = value,
            previousBest = previousBest.takeIf { type.isRecord },
            earnedAtEpochMillis = earnedAt,
            isCurrentRecord = type.isRecord && item.optBoolean(CURRENT, false),
        )
    }

    private fun parse(json: String?): JSONObject? {
        if (json.isNullOrBlank()) return null
        return try {
            JSONObject(json)
        } catch (_: JSONException) {
            null
        }
    }

    private fun awardObjects(root: JSONObject): List<JSONObject> {
        val array = root.optJSONArray(AWARDS) ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
    }

    private fun JSONObject.positiveNumber(key: String): Double? =
        (opt(key) as? Number)?.toDouble()?.takeIf { it.isFinite() && it > 0.0 }

    private const val VERSION = "schemaVersion"
    private const val AWARDS = "awards"
    private const val TYPE = "type"
    private const val PERSONA = "persona"
    private const val VALUE = "value"
    private const val PREVIOUS_BEST = "previousBest"
    private const val EARNED_AT = "earnedAt"
    private const val CURRENT = "isCurrentRecord"
}

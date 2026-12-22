package `in`.shvms.trackme.data.local

import android.content.SharedPreferences

/**
 * TASK-425 (G8) — versioned one-time migration splitting legacy `auto_trip_chaining_enabled`
 * into separate `auto_complete_ride_enabled` and `standby_auto_start_enabled` keys.
 *
 * Invariant: Execute **strictly after** `OnboardingGate.resolve()` so writing migration keys
 * never flips `hadPreferences = true` on a brand-new install.
 */
object HandsFreePreferencesMigration {
    const val KEY_MIGRATION_VERSION = "hands_free_prefs_migration_version"
    const val CURRENT_VERSION = 1

    const val KEY_LEGACY_AUTO_TRIP_CHAINING = "auto_trip_chaining_enabled"
    const val KEY_AUTO_COMPLETE_ENABLED = "auto_complete_ride_enabled"
    const val KEY_STANDBY_AUTO_START_ENABLED = "standby_auto_start_enabled"
    const val KEY_AUTO_END_DWELL_MINUTES = "auto_end_dwell_minutes"
    const val KEY_AUTO_END_CROP_DWELL_ENABLED = "auto_end_crop_dwell_enabled"

    const val DEFAULT_UNSET_DWELL_MINUTES = 30
    const val LEGACY_OPTED_IN_DWELL_MINUTES = 10

    data class Snapshot(
        val alreadyMigrated: Boolean,
        val hasLegacyKey: Boolean,
        val legacyValue: Boolean,
        val hasExplicitDwellMinutes: Boolean,
        val explicitDwellMinutes: Int,
        val hasExplicitCropDwell: Boolean,
        val explicitCropDwell: Boolean,
    )

    data class Result(
        val autoCompleteEnabled: Boolean,
        val standbyAutoStartEnabled: Boolean,
        val autoEndDwellMinutes: Int,
        val autoEndCropDwellEnabled: Boolean,
        val migrationVersion: Int = CURRENT_VERSION,
        val didMigrate: Boolean,
    )

    /** Pure decision table matching `RIDE_EXPERIENCE_IMPLEMENTATION.md` §2 verbatim. */
    fun compute(snapshot: Snapshot): Result {
        if (snapshot.alreadyMigrated) {
            return Result(
                autoCompleteEnabled = snapshot.legacyValue,
                standbyAutoStartEnabled = snapshot.legacyValue,
                autoEndDwellMinutes = if (snapshot.hasExplicitDwellMinutes) {
                    snapshot.explicitDwellMinutes.coerceIn(1, 60)
                } else if (snapshot.hasLegacyKey && snapshot.legacyValue) {
                    LEGACY_OPTED_IN_DWELL_MINUTES
                } else {
                    DEFAULT_UNSET_DWELL_MINUTES
                },
                autoEndCropDwellEnabled = if (snapshot.hasExplicitCropDwell) snapshot.explicitCropDwell else true,
                didMigrate = false,
            )
        }

        val optedIn = snapshot.hasLegacyKey && snapshot.legacyValue
        val dwellMinutes = when {
            snapshot.hasExplicitDwellMinutes -> snapshot.explicitDwellMinutes.coerceIn(1, 60)
            optedIn -> LEGACY_OPTED_IN_DWELL_MINUTES
            else -> DEFAULT_UNSET_DWELL_MINUTES
        }
        val cropDwell = if (snapshot.hasExplicitCropDwell) snapshot.explicitCropDwell else true

        return Result(
            autoCompleteEnabled = optedIn,
            standbyAutoStartEnabled = optedIn,
            autoEndDwellMinutes = dwellMinutes,
            autoEndCropDwellEnabled = cropDwell,
            didMigrate = true,
        )
    }

    /**
     * Reads legacy key existence BEFORE applying any defaults and commits all split keys
     * plus the version marker atomically in one `SharedPreferences.Editor.commit()` call.
     */
    fun migrateIfNeeded(prefs: SharedPreferences): Result {
        val currentVersion = prefs.getInt(KEY_MIGRATION_VERSION, 0)
        val hasAutoComplete = prefs.contains(KEY_AUTO_COMPLETE_ENABLED)
        val hasStandby = prefs.contains(KEY_STANDBY_AUTO_START_ENABLED)
        val hasExplicitDwell = prefs.contains(KEY_AUTO_END_DWELL_MINUTES)
        val hasExplicitCrop = prefs.contains(KEY_AUTO_END_CROP_DWELL_ENABLED)

        if (currentVersion >= CURRENT_VERSION) {
            val autoComplete = if (hasAutoComplete) {
                prefs.getBoolean(KEY_AUTO_COMPLETE_ENABLED, false)
            } else {
                prefs.getBoolean(KEY_LEGACY_AUTO_TRIP_CHAINING, false)
            }
            val standby = if (hasStandby) {
                prefs.getBoolean(KEY_STANDBY_AUTO_START_ENABLED, false)
            } else {
                prefs.getBoolean(KEY_LEGACY_AUTO_TRIP_CHAINING, false)
            }
            val dwell = if (hasExplicitDwell) {
                prefs.getInt(KEY_AUTO_END_DWELL_MINUTES, DEFAULT_UNSET_DWELL_MINUTES).coerceIn(1, 60)
            } else if (autoComplete) {
                LEGACY_OPTED_IN_DWELL_MINUTES
            } else {
                DEFAULT_UNSET_DWELL_MINUTES
            }
            val crop = if (hasExplicitCrop) {
                prefs.getBoolean(KEY_AUTO_END_CROP_DWELL_ENABLED, true)
            } else {
                true
            }
            return Result(
                autoCompleteEnabled = autoComplete,
                standbyAutoStartEnabled = standby,
                autoEndDwellMinutes = dwell,
                autoEndCropDwellEnabled = crop,
                didMigrate = false,
            )
        }

        val snapshot = Snapshot(
            alreadyMigrated = false,
            hasLegacyKey = prefs.contains(KEY_LEGACY_AUTO_TRIP_CHAINING),
            legacyValue = prefs.getBoolean(KEY_LEGACY_AUTO_TRIP_CHAINING, false),
            hasExplicitDwellMinutes = hasExplicitDwell,
            explicitDwellMinutes = prefs.getInt(KEY_AUTO_END_DWELL_MINUTES, DEFAULT_UNSET_DWELL_MINUTES),
            hasExplicitCropDwell = hasExplicitCrop,
            explicitCropDwell = prefs.getBoolean(KEY_AUTO_END_CROP_DWELL_ENABLED, true),
        )
        val result = compute(snapshot)
        prefs.edit()
            .putBoolean(KEY_AUTO_COMPLETE_ENABLED, result.autoCompleteEnabled)
            .putBoolean(KEY_STANDBY_AUTO_START_ENABLED, result.standbyAutoStartEnabled)
            .putInt(KEY_AUTO_END_DWELL_MINUTES, result.autoEndDwellMinutes)
            .putBoolean(KEY_AUTO_END_CROP_DWELL_ENABLED, result.autoEndCropDwellEnabled)
            .putInt(KEY_MIGRATION_VERSION, CURRENT_VERSION)
            .commit()
        return result
    }
}

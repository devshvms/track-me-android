package `in`.shvms.trackme.domain.tracking

import android.app.Application
import android.content.Context
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import `in`.shvms.trackme.data.local.HandsFreePreferencesMigration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class Task425RecordingStandbyMigrationTest {

    private fun freshPrefs(name: String) =
        ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences(name, Context.MODE_PRIVATE)
            .also { it.edit().clear().commit() }

    @Test
    fun `migration matrix covers clean install, upgrade, explicit false, opted-in 10m, custom interval and idempotency`() {
        // 1. Clean first install (no legacy key) -> both off, 30 min when later enabled, crop on
        val cleanPrefs = freshPrefs("m_clean")
        val clean = HandsFreePreferencesMigration.migrateIfNeeded(cleanPrefs)
        assertTrue(clean.didMigrate)
        assertFalse(clean.autoCompleteEnabled)
        assertFalse(clean.standbyAutoStartEnabled)
        assertEquals(30, clean.autoEndDwellMinutes)
        assertTrue(clean.autoEndCropDwellEnabled)
        assertEquals(1, cleanPrefs.getInt(HandsFreePreferencesMigration.KEY_MIGRATION_VERSION, 0))

        // 2. Populated 1.9.5 upgrade with no hands-free key -> both off, 30 min
        val upgradePrefs = freshPrefs("m_upgrade")
        upgradePrefs.edit().putBoolean("telemetry_enabled", true).commit()
        val upgrade = HandsFreePreferencesMigration.migrateIfNeeded(upgradePrefs)
        assertFalse(upgrade.autoCompleteEnabled)
        assertFalse(upgrade.standbyAutoStartEnabled)
        assertEquals(30, upgrade.autoEndDwellMinutes)

        // 3. Explicit legacy false -> both off, 30 min
        val offPrefs = freshPrefs("m_off")
        offPrefs.edit().putBoolean(HandsFreePreferencesMigration.KEY_LEGACY_AUTO_TRIP_CHAINING, false).commit()
        val off = HandsFreePreferencesMigration.migrateIfNeeded(offPrefs)
        assertFalse(off.autoCompleteEnabled)
        assertFalse(off.standbyAutoStartEnabled)
        assertEquals(30, off.autoEndDwellMinutes)

        // 4. Explicit legacy true with unset dwell -> both on, RETAINS 10 min
        val onPrefs = freshPrefs("m_on")
        onPrefs.edit().putBoolean(HandsFreePreferencesMigration.KEY_LEGACY_AUTO_TRIP_CHAINING, true).commit()
        val on = HandsFreePreferencesMigration.migrateIfNeeded(onPrefs)
        assertTrue(on.autoCompleteEnabled)
        assertTrue(on.standbyAutoStartEnabled)
        assertEquals(10, on.autoEndDwellMinutes)
        assertTrue(on.autoEndCropDwellEnabled)

        // 5. Explicit custom interval & crop=false preserved
        val customPrefs = freshPrefs("m_custom")
        customPrefs.edit()
            .putBoolean(HandsFreePreferencesMigration.KEY_LEGACY_AUTO_TRIP_CHAINING, true)
            .putInt(HandsFreePreferencesMigration.KEY_AUTO_END_DWELL_MINUTES, 15)
            .putBoolean(HandsFreePreferencesMigration.KEY_AUTO_END_CROP_DWELL_ENABLED, false)
            .commit()
        val custom = HandsFreePreferencesMigration.migrateIfNeeded(customPrefs)
        assertTrue(custom.autoCompleteEnabled)
        assertEquals(15, custom.autoEndDwellMinutes)
        assertFalse(custom.autoEndCropDwellEnabled)

        // 6. Rerun / Settings reopen is a strict no-op (keeps split choice intact)
        customPrefs.edit().putBoolean(HandsFreePreferencesMigration.KEY_STANDBY_AUTO_START_ENABLED, false).commit()
        val rerun = HandsFreePreferencesMigration.migrateIfNeeded(customPrefs)
        assertFalse(rerun.didMigrate)
        assertTrue(rerun.autoCompleteEnabled)
        assertFalse(rerun.standbyAutoStartEnabled)
        assertEquals(15, rerun.autoEndDwellMinutes)
        assertFalse(rerun.autoEndCropDwellEnabled)
    }

    @Test
    fun `hidden map performs zero geometry rebuilds and return frame preserves start and latest fix`() {
        val gate = VisibleMapGeometryGate<Int>()
        val trace = (0 until 5_000).toList()

        // Hidden updates skip geometry builds completely
        assertTrue(gate.update(trace, isMapVisible = false, ThermalLevel.NOMINAL, nowMillis = 0L).isEmpty())
        assertTrue(gate.update(trace, isMapVisible = false, ThermalLevel.SEVERE, nowMillis = 500L).isEmpty())
        assertEquals(0, gate.rebuildCount)
        assertEquals(2, gate.hiddenSkipCount)

        // Foreground return builds a single bounded frame immediately
        val returned = gate.update(trace, isMapVisible = true, ThermalLevel.SEVERE, nowMillis = 1_000L, forceReturnFrame = true)
        assertEquals(1, gate.rebuildCount)
        assertEquals(0, returned.first())
        assertEquals(4_999, returned.last())
        assertTrue(returned.size <= 400)

        // Under SEVERE thermal pressure, updates within 2.5s reuse cache
        val throttled = gate.update(trace + 5_000, isMapVisible = true, ThermalLevel.SEVERE, nowMillis = 2_000L)
        assertEquals(1, gate.rebuildCount)
        assertEquals(returned, throttled)
        assertFalse(MapPresentationPolicy.budget(true, ThermalLevel.SEVERE).allowHeavyAnimations)
        assertTrue(MapPresentationPolicy.budget(true, ThermalLevel.NOMINAL).allowHeavyAnimations)
        assertEquals(Int.MAX_VALUE, MapPresentationPolicy.budget(true, ThermalLevel.NOMINAL).maxPolylinePoints)
        assertEquals(5_000, gate.update(trace, isMapVisible = true, ThermalLevel.NOMINAL, nowMillis = 5_000L, forceReturnFrame = true).size)
        assertEquals(ThermalLevel.CRITICAL, ThermalLevel.fromAndroidStatus(PowerManager.THERMAL_STATUS_CRITICAL))
    }

    @Test
    fun `walk departure stays on shipped 150m 8kmh 20s gate when switch is off and activates for walkers when on`() {
        val anchorLat = 12.9000
        val anchorLng = 77.6000
        // ~60 m north (~0.00054 deg lat)
        val sixtyMetersNorth = anchorLat + (60.0 / 111_195.0)
        val base = 1_700_000_000_000L

        // Disabled path (rx_walk_departure = false): 60m walk at 5 km/h MUST NOT break out
        val offDetector = DwellDetector(
            isAutoTripChainingEnabled = true,
            isWalkDepartureEnabled = false,
            isFootPersona = true,
        )
        offDetector.transitionToStandby(anchorLat, anchorLng, base)
        assertFalse(offDetector.evaluate(sixtyMetersNorth, anchorLng, 5.0, base + 1_000L, 5f).shouldAutoStartNextRide)
        assertFalse(offDetector.evaluate(sixtyMetersNorth, anchorLng, 5.0, base + 30_000L, 5f).shouldAutoStartNextRide)

        // Enabled path (rx_walk_departure = true): 60m walk at 5 km/h with good accuracy breaks out after 15s
        val onDetector = DwellDetector(
            isAutoTripChainingEnabled = true,
            isWalkDepartureEnabled = true,
            isFootPersona = true,
        )
        onDetector.transitionToStandby(anchorLat, anchorLng, base)
        assertFalse(onDetector.evaluate(sixtyMetersNorth, anchorLng, 5.0, base + 1_000L, 5f).shouldAutoStartNextRide)
        assertTrue(onDetector.evaluate(sixtyMetersNorth, anchorLng, 5.0, base + 17_000L, 5f).shouldAutoStartNextRide)

        // Poor accuracy (50m -> 75m required radius > 60m displacement) blocks indoor false start
        val jitterDetector = DwellDetector(
            isAutoTripChainingEnabled = true,
            isWalkDepartureEnabled = true,
            isFootPersona = true,
        )
        jitterDetector.transitionToStandby(anchorLat, anchorLng, base)
        assertFalse(jitterDetector.evaluate(sixtyMetersNorth, anchorLng, 5.0, base + 1_000L, 50f).shouldAutoStartNextRide)
        assertFalse(jitterDetector.evaluate(sixtyMetersNorth, anchorLng, 5.0, base + 25_000L, 50f).shouldAutoStartNextRide)

        // Non-foot persona (cycling) keeps shipped 150m / 8 km/h / 20s even when switch is on
        val bikeDetector = DwellDetector(
            isAutoTripChainingEnabled = true,
            isWalkDepartureEnabled = true,
            isFootPersona = false,
        )
        bikeDetector.transitionToStandby(anchorLat, anchorLng, base)
        assertFalse(bikeDetector.evaluate(sixtyMetersNorth, anchorLng, 5.0, base + 1_000L, 5f).shouldAutoStartNextRide)
        assertFalse(bikeDetector.evaluate(sixtyMetersNorth, anchorLng, 5.0, base + 30_000L, 5f).shouldAutoStartNextRide)
    }

    @Test
    fun `split auto-complete off with standby on ignores dwell auto-end while preserving standby breakout`() {
        val detector = DwellDetector(
            isAutoTripChainingEnabled = false,
            autoCompleteEnabledOverride = false,
            standbyAutoStartEnabledOverride = true,
        )
        val base = 1_700_000_000_000L
        assertFalse(detector.evaluate(12.9, 77.6, 0.0, base, 5f).shouldAutoEndRide)
        assertFalse(detector.evaluate(12.9, 77.6, 0.0, base + 40 * 60_000L, 5f).shouldAutoEndRide)

        detector.transitionToStandby(12.9, 77.6, base)
        val farLat = 12.9 + (200.0 / 111_195.0)
        assertFalse(detector.evaluate(farLat, 77.6, 12.0, base + 1_000L, 5f).shouldAutoStartNextRide)
        assertTrue(detector.evaluate(farLat, 77.6, 12.0, base + 22_000L, 5f).shouldAutoStartNextRide)
    }

    @Test
    fun `lastPathPoint tracks raw appended fixes while map publishing is paused`() {
        val manager = `in`.shvms.trackme.service.TrackingManager()
        val p1 = com.google.android.gms.maps.model.LatLng(12.90, 77.60)
        val p2 = com.google.android.gms.maps.model.LatLng(12.91, 77.61)
        manager.addPathPoint(p1)
        manager.setMapVisible(false)
        manager.addPathPoint(p2)
        // Published list stays paused at [p1], while raw lastPathPoint() is p2
        assertEquals(listOf(p1), manager.pathPoints.value)
        assertEquals(p2, manager.lastPathPoint())
        // Re-showing flushes [p1, p2]
        manager.setMapVisible(true)
        assertEquals(listOf(p1, p2), manager.pathPoints.value)
    }
}

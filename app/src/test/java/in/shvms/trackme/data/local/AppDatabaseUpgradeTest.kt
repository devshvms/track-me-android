package `in`.shvms.trackme.data.local

import android.app.Application
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * TASK-309 — the upgrade path, guarded.
 *
 * Nobody installs 1.6.3 and upgrades to 1.8.7 by hand before a release; the emulator always has
 * either a fresh database or yesterday's. So the failure mode this file exists for is the one that
 * is invisible in development and fatal in production: Room refuses to open a database whose
 * `user_version` it cannot reach through the registered migrations, and it refuses **on the first
 * database access after launch**.
 *
 * Android's half of TASK-309 did not touch the schema — `emergency_contacts` and
 * `emergency_settings` were already dropped by `MIGRATION_9_10` in 1.6.5, and the entity list has
 * not mentioned them since. What the task removed was Kotlin: `EmergencyManager`,
 * `SosStateCleanup`, `SosRemovalNoticePolicy` and the strings behind the removal notice. None of
 * that can break an upgrade, because nothing persisted by it is read any more.
 *
 * The tests below therefore guard the thing that *can* still break, which is the next person's
 * change rather than this one: a schema version bumped without a migration to match.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class AppDatabaseUpgradeTest {

    @Test fun `V2 migration preserves legacy data and leaves authority unset`() {
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(
                ApplicationProvider.getApplicationContext()
            ).name(null).callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(19) {
                override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE rides (id INTEGER PRIMARY KEY, distance REAL)")
                    db.execSQL("CREATE TABLE gps_points (id INTEGER PRIMARY KEY, latitude REAL)")
                    db.execSQL("INSERT INTO rides VALUES (1, 4633.0)")
                    db.execSQL("INSERT INTO gps_points VALUES (1, 12.9)")
                }
                override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build()
        )
        try {
            val db = helper.writableDatabase
            AppDatabase.MIGRATION_19_20.migrate(db)
            db.query("SELECT distance, trackingAlgorithmVersion FROM rides WHERE id=1").use {
                assertTrue(it.moveToFirst())
                assertEquals(4633.0, it.getDouble(0), 0.0)
                assertTrue(it.isNull(1))
            }
            db.query("SELECT latitude, cumulativeDistanceMeters FROM gps_points WHERE id=1").use {
                assertTrue(it.moveToFirst())
                assertEquals(12.9, it.getDouble(0), 0.0)
                assertTrue(it.isNull(1))
            }
            db.execSQL("UPDATE rides SET trackingAlgorithmVersion=2 WHERE id=1")
            db.execSQL("UPDATE gps_points SET cumulativeDistanceMeters=12.5 WHERE id=1")
            db.query("SELECT cumulativeDistanceMeters FROM gps_points WHERE id=1").use {
                assertTrue(it.moveToFirst())
                assertEquals(12.5, it.getDouble(0), 0.0)
            }
        } finally { helper.close() }
    }

    /**
     * SCOPE_1.8.9 §13 — the earned reveal and the place labels arrive empty on every existing ride,
     * and nothing already on the row is touched. Empty is the truth for an old ride: the snapshots
     * that would say what it earned are gone, so there is nothing a backfill could honestly write.
     */
    @Test fun `1_8_9 migration adds the reveal and place columns empty and keeps the ride`() {
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(
                ApplicationProvider.getApplicationContext()
            ).name(null).callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(20) {
                override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE rides (id INTEGER PRIMARY KEY, distance REAL, trackingAlgorithmVersion INTEGER)")
                    db.execSQL("INSERT INTO rides VALUES (1, 41700.0, 2)")
                }
                override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build()
        )
        try {
            val db = helper.writableDatabase
            AppDatabase.MIGRATION_20_21.migrate(db)
            db.query(
                "SELECT distance, trackingAlgorithmVersion, revealKind, revealPreviousBest, " +
                    "revealMilestoneCount, placeLabelStart, placeLabelEnd FROM rides WHERE id=1"
            ).use {
                assertTrue(it.moveToFirst())
                assertEquals(41700.0, it.getDouble(0), 0.0)
                assertEquals(2, it.getInt(1))
                (2..6).forEach { column -> assertTrue("column $column must start empty", it.isNull(column)) }
            }
            db.execSQL("UPDATE rides SET revealKind='DISTANCE_PR', revealPreviousBest=38200.0 WHERE id=1")
            db.execSQL("UPDATE rides SET placeLabelStart='Koramangala', placeLabelEnd='Indiranagar' WHERE id=1")
            db.query("SELECT revealKind, revealPreviousBest, placeLabelEnd FROM rides WHERE id=1").use {
                assertTrue(it.moveToFirst())
                assertEquals("DISTANCE_PR", it.getString(0))
                assertEquals(38200.0, it.getDouble(1), 0.0)
                assertEquals("Indiranagar", it.getString(2))
            }
        } finally { helper.close() }
    }

    @Test fun `V2 display route migration preserves raw evidence`() {
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(
                ApplicationProvider.getApplicationContext()
            ).name(null).callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(21) {
                override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE gps_points (id INTEGER PRIMARY KEY, latitude REAL, longitude REAL)")
                    db.execSQL("INSERT INTO gps_points VALUES (1, 12.9, 77.6)")
                }
                override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build()
        )
        try {
            val db = helper.writableDatabase
            AppDatabase.MIGRATION_21_22.migrate(db)
            db.query(
                "SELECT latitude, longitude, displayLatitude, displayLongitude FROM gps_points WHERE id=1"
            ).use {
                assertTrue(it.moveToFirst())
                assertEquals(12.9, it.getDouble(0), 0.0)
                assertEquals(77.6, it.getDouble(1), 0.0)
                assertTrue(it.isNull(2))
                assertTrue(it.isNull(3))
            }
        } finally { helper.close() }
    }

    @Test fun `MIGRATION_22_23 adds live share columns nullable and keeps rides`() {
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(
                ApplicationProvider.getApplicationContext()
            ).name(null).callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(22) {
                override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE rides (id INTEGER PRIMARY KEY, distance REAL, isBroadcasted INTEGER NOT NULL DEFAULT 0)")
                    db.execSQL("INSERT INTO rides VALUES (1, 15000.0, 1)")
                }
                override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build()
        )
        try {
            val db = helper.writableDatabase
            AppDatabase.MIGRATION_22_23.migrate(db)
            db.query(
                "SELECT distance, isBroadcasted, liveShareMode, liveShareIntervalsJson FROM rides WHERE id=1"
            ).use {
                assertTrue(it.moveToFirst())
                assertEquals(15000.0, it.getDouble(0), 0.0)
                assertEquals(1, it.getInt(1))
                assertTrue(it.isNull(2))
                assertTrue(it.isNull(3))
            }
            db.execSQL("UPDATE rides SET liveShareMode='PARTIAL', liveShareIntervalsJson='[[1000,2000]]' WHERE id=1")
            db.query("SELECT liveShareMode, liveShareIntervalsJson FROM rides WHERE id=1").use {
                assertTrue(it.moveToFirst())
                assertEquals("PARTIAL", it.getString(0))
                assertEquals("[[1000,2000]]", it.getString(1))
            }
        } finally { helper.close() }
    }

    /**
     * Every version between the oldest supported database and the current one must be reachable.
     *
     * A gap here is not a subtle bug. `fallbackToDestructiveMigration()` is on, so the user does
     * not get a crash — they get a silently empty History, which is worse: their rides are gone and
     * nothing tells them why. Read from `TrackMeApp` rather than from a list in the test, because
     * registering a migration and *forgetting to add it to the builder* is exactly the mistake.
     */
    @Test
    fun `every schema version is reachable by a registered migration`() {
        val app = source("TrackMeApp.kt")
        val addMigrations = app.substringAfter(".addMigrations(").substringBefore(")")

        val registered = Regex("""MIGRATION_(\d+)_(\d+)""").findAll(addMigrations)
            .map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
            .toList()
        assertTrue("no migrations are registered at all", registered.isNotEmpty())

        val declared = Regex("""version\s*=\s*(\d+)""")
            .find(source("data/local/AppDatabase.kt"))
            ?.groupValues?.get(1)?.toInt()
        assertEquals("could not read the @Database version", 24, declared)

        val oldest = registered.minOf { it.first }
        val reachable = registered.toMap()
        var at = oldest
        while (at < declared!!) {
            val next = reachable[at]
            assertEquals(
                "no migration out of schema version $at — an install sitting on it loses its rides",
                at + 1,
                next,
            )
            at = next!!
        }
        assertEquals("the chain does not end at the declared version", declared, at)
    }

    /** Each step must move exactly one version; a MIGRATION_9_11 would skip a rung silently. */
    @Test
    fun `each registered migration advances exactly one version`() {
        val addMigrations = source("TrackMeApp.kt").substringAfter(".addMigrations(").substringBefore(")")
        Regex("""MIGRATION_(\d+)_(\d+)""").findAll(addMigrations).forEach {
            val (from, to) = it.groupValues[1].toInt() to it.groupValues[2].toInt()
            assertEquals("MIGRATION_${from}_$to does not advance one version", from + 1, to)
        }
    }

    /**
     * The migration that actually retired the emergency tables, run against real SQLite.
     *
     * It is also run twice. `DROP TABLE IF EXISTS` makes that safe, and it needs to be: a process
     * killed mid-upgrade re-runs the migration on the next launch.
     */
    @Test
    fun `the emergency tables are dropped and dropping them again is harmless`() {
        val file = File.createTempFile("trackme-migration-9-10", ".db").also { it.delete() }
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(
                ApplicationProvider.getApplicationContext()
            )
                .name(file.absolutePath)
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(9) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        db.execSQL(
                            "CREATE TABLE `emergency_contacts` (`contactId` INTEGER PRIMARY KEY " +
                                "AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, " +
                                "`phoneNumber` TEXT NOT NULL)"
                        )
                        db.execSQL(
                            "CREATE TABLE `emergency_settings` (`id` INTEGER PRIMARY KEY NOT NULL, " +
                                "`isSetupComplete` INTEGER NOT NULL, `messageTemplate` TEXT NOT NULL)"
                        )
                        db.execSQL(
                            "INSERT INTO `emergency_contacts` (name, phoneNumber) " +
                                "VALUES ('Legacy contact', '+15550100')"
                        )
                        db.execSQL(
                            "INSERT INTO `emergency_settings` (id, isSetupComplete, messageTemplate) " +
                                "VALUES (1, 1, 'EMERGENCY!')"
                        )
                    }

                    override fun onUpgrade(
                        db: androidx.sqlite.db.SupportSQLiteDatabase,
                        oldVersion: Int,
                        newVersion: Int
                    ) = Unit
                })
                .build()
        )

        val db = helper.writableDatabase
        assertTrue("the fixture did not create the legacy tables", tableExists(db, "emergency_contacts"))

        AppDatabase.MIGRATION_9_10.migrate(db)
        assertFalse(tableExists(db, "emergency_contacts"))
        assertFalse(tableExists(db, "emergency_settings"))

        AppDatabase.MIGRATION_9_10.migrate(db)
        assertFalse(tableExists(db, "emergency_contacts"))

        db.close()
        file.delete()
    }

    /** Nothing may quietly reintroduce an emergency entity to the shipped schema. */
    @Test
    fun `the shipped schema declares no emergency entity`() {
        val entities = source("data/local/AppDatabase.kt")
            .substringAfter("entities = [").substringBefore("]")
        val compact = entities.filter { !it.isWhitespace() }
        assertFalse("emergency entity must never reappear", compact.contains("Emergency", ignoreCase = true))
        assertEquals(
            "RideEntity::class,GPSPointEntity::class,RideGroupEntity::class,RideGroupLegEntity::class",
            compact,
        )
    }

    @Test
    fun `MIGRATION_23_24 upgrades a populated v23 Room db, passes schema validation, and enforces unique group legs`() {
        val file = File.createTempFile("trackme-migration-23-24", ".db").also { it.delete() }
        val context = ApplicationProvider.getApplicationContext<Application>()
        try {
            // Seed a real Room-created schema so downgrade matches v23 byte-for-byte, then let
            // Room execute MIGRATION_23_24 and run its strict onValidateSchema identity check.
            val seedDb = androidx.room.Room.databaseBuilder(context, AppDatabase::class.java, file.absolutePath)
                .allowMainThreadQueries()
                .build()
            val sql = seedDb.openHelper.writableDatabase
            sql.execSQL("DROP TABLE `ride_group_legs`")
            sql.execSQL("DROP TABLE `ride_groups`")
            // Robolectric SQLite (< 3.35) does not support ALTER TABLE DROP COLUMN; rebuild `rides`
            // from Room's own schema minus `earnedAchievementsJson` and keep the Room-created index.
            val ridesCreateSql = sql.query(
                "SELECT sql FROM sqlite_master WHERE type='table' AND name='rides'"
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                cursor.getString(0)
            }
            val ridesV23CreateSql = ridesCreateSql
                .replace("CREATE TABLE `rides`", "CREATE TABLE `rides_v23`")
                .replace(", `earnedAchievementsJson` TEXT", "")
                .replace("`earnedAchievementsJson` TEXT, ", "")
            assertFalse("rides_v23 schema must omit earnedAchievementsJson", ridesV23CreateSql.contains("earnedAchievementsJson"))
            sql.execSQL(ridesV23CreateSql)
            sql.execSQL("DROP TABLE `rides`")
            sql.execSQL("ALTER TABLE `rides_v23` RENAME TO `rides`")
            sql.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_rides_dashboard_summary` ON `rides` (`qualifiesForStats`, `pendingDelete`, `isSample`, `startTime`)"
            )
            sql.execSQL(
                "INSERT INTO `rides` (`id`, `startTime`, `endTime`, `sourceInfo`, `isBroadcasted`, `isSynced`, `pendingDelete`, `persona`, `isSample`, `dashboardActiveDurationMillis`, `dashboardPointCount`, `dashboardMetadataVersion`, `qualifiesForStats`, `source`, `wasGroupRide`, `liveShareMode`, `liveShareIntervalsJson`) " +
                    "VALUES (1, 1700000000000, 1700003600000, 'Android Device', 1, 1, 0, 'RUN', 0, 3500000, 1, 2, 1, 'RECORDED', 0, 'PARTIAL', '[[1700000000000,1700001800000]]')"
            )
            sql.execSQL(
                "INSERT INTO `gps_points` (`id`, `rideId`, `latitude`, `longitude`, `altitude`, `accuracy`, `speed`, `timestamp`, `isPaused`, `pauseOrigin`) " +
                    "VALUES (10, 1, 12.9, 77.6, 900.0, 4.0, 2.8, 1700000000000, 1, 'AUTO')"
            )
            sql.execSQL("PRAGMA user_version = 23")
            seedDb.close()

            val upgraded = androidx.room.Room.databaseBuilder(context, AppDatabase::class.java, file.absolutePath)
                .addMigrations(AppDatabase.MIGRATION_23_24)
                .allowMainThreadQueries()
                .build()
            try {
                kotlinx.coroutines.runBlocking {
                    val rideWithPoints = upgraded.rideDao().getRideWithPointsById(1L)
                    assertTrue("migrated v23 ride must exist", rideWithPoints != null)
                    assertEquals("RUN", rideWithPoints!!.ride.persona)
                    assertEquals("PARTIAL", rideWithPoints.ride.liveShareMode)
                    assertEquals(null, rideWithPoints.ride.earnedAchievementsJson)
                    assertEquals(1, rideWithPoints.points.size)
                    assertEquals(`in`.shvms.trackme.data.local.entity.PauseOrigin.AUTO, rideWithPoints.points[0].pauseOrigin)

                    upgraded.rideGroupDao().upsertGroup(
                        `in`.shvms.trackme.data.local.entity.RideGroupEntity(
                            groupId = "grp-1",
                            persona = "RUN",
                            createdAtMillis = 1700005000000L,
                            updatedAtMillis = 1700005000000L,
                        )
                    )
                    upgraded.rideGroupDao().insertLegs(
                        listOf(
                            `in`.shvms.trackme.data.local.entity.RideGroupLegEntity(groupId = "grp-1", sourceRideId = "1", legOrder = 0),
                            `in`.shvms.trackme.data.local.entity.RideGroupLegEntity(groupId = "grp-1", sourceRideId = "2", legOrder = 1),
                        )
                    )
                    assertEquals(1, upgraded.rideGroupDao().getActiveGroups().size)
                    assertEquals(2, upgraded.rideGroupDao().getLegsForGroup("grp-1").size)

                    var duplicateFailed = false
                    try {
                        upgraded.rideGroupDao().insertLegs(
                            listOf(`in`.shvms.trackme.data.local.entity.RideGroupLegEntity(groupId = "grp-1", sourceRideId = "1", legOrder = 2))
                        )
                    } catch (_: android.database.sqlite.SQLiteConstraintException) {
                        duplicateFailed = true
                    }
                    assertTrue("UNIQUE(sourceRideId) must reject duplicate active membership", duplicateFailed)

                    upgraded.rideGroupDao().deleteGroupById("grp-1")
                    assertEquals(0, upgraded.rideGroupDao().getLegsForGroup("grp-1").size)
                }
            } finally {
                upgraded.close()
            }
        } finally {
            file.delete()
        }
    }

    private fun tableExists(db: androidx.sqlite.db.SupportSQLiteDatabase, name: String): Boolean =
        db.query("SELECT name FROM sqlite_master WHERE type='table' AND name=?", arrayOf(name))
            .use { it.count > 0 }

    private fun source(name: String): String {
        var dir: File? = File("").absoluteFile
        val rel = "app/src/main/java/in/shvms/trackme/$name"
        while (dir != null) {
            File(dir, rel).takeIf { it.exists() }?.let { return it.readText() }
            File(dir, rel.removePrefix("app/")).takeIf { it.exists() }?.let { return it.readText() }
            dir = dir.parentFile
        }
        throw AssertionError("$name not found")
    }
}

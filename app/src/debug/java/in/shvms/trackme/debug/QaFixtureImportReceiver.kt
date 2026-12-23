package `in`.shvms.trackme.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.room.withTransaction
import `in`.shvms.trackme.TrackMeApp
import `in`.shvms.trackme.domain.qa.QaFixtureRides
import `in`.shvms.trackme.ui.onboarding.sampleRideWithMetadata
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * TASK-441 / SCOPE_1.9.6 §4: debug builds only (this source set never ships). Loads the synthetic
 * 1 h and 8 h rides Ride Details is measured on, or removes them. Nothing is synced: the rides are
 * local samples, so they also stay out of stats, awards and progress. Never import into a real
 * account's phone. Driven from adb (the shell holds DUMP, which this receiver requires):
 *
 *   adb shell am broadcast -a in.shvms.trackme.debug.QA_IMPORT_FIXTURES -n in.shvms.trackme/.debug.QaFixtureImportReceiver [--es length 1h|8h]
 *   adb shell am broadcast -a in.shvms.trackme.debug.QA_DELETE_FIXTURES -n in.shvms.trackme/.debug.QaFixtureImportReceiver
 *
 * Each ride also has History's one-tap delete, like every sample.
 */
class QaFixtureImportReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? TrackMeApp ?: return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    ACTION_IMPORT -> import(app, lengthsFor(intent.getStringExtra(EXTRA_LENGTH)))
                    ACTION_DELETE -> delete(app)
                }
            } catch (t: Throwable) {
                Log.e(TAG, "QA fixture ${intent.action} failed", t)
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun import(app: TrackMeApp, lengths: List<QaFixtureRides.Length>) {
        val database = app.database
        val dao = database.rideDao()
        // Ends a minute ago, so it sorts as the newest ride without overlapping a real one in progress.
        val now = System.currentTimeMillis() - 60_000L
        for (length in lengths) {
            val fixture = QaFixtureRides.build(length, startTimeMillis = now - length.hours * 3_600_000L)
            val ride = sampleRideWithMetadata(fixture)
            val rideId = database.withTransaction {
                dao.insertRide(ride).also { id -> dao.insertGPSPoints(fixture.points.map { it.copy(rideId = id) }) }
            }
            Log.i(TAG, "Imported ${length.title}: ride $rideId, ${fixture.points.size} points")
        }
    }

    private suspend fun delete(app: TrackMeApp) {
        val dao = app.database.rideDao()
        val ids = dao.getQaFixtureRideIds()
        for (id in ids) {
            dao.deletePointsForRide(id)
            dao.deleteRide(id)
        }
        Log.i(TAG, "Deleted ${ids.size} QA fixture ride(s)")
    }

    companion object {
        const val ACTION_IMPORT = "in.shvms.trackme.debug.QA_IMPORT_FIXTURES"
        const val ACTION_DELETE = "in.shvms.trackme.debug.QA_DELETE_FIXTURES"
        const val EXTRA_LENGTH = "length"
        private const val TAG = "QaFixtures"

        internal fun lengthsFor(extra: String?): List<QaFixtureRides.Length> = when (extra?.lowercase()) {
            "1h" -> listOf(QaFixtureRides.Length.ONE_HOUR)
            "8h" -> listOf(QaFixtureRides.Length.EIGHT_HOURS)
            else -> QaFixtureRides.Length.entries
        }
    }
}

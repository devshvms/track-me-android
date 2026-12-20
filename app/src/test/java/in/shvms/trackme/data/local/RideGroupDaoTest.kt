package `in`.shvms.trackme.data.local

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import `in`.shvms.trackme.data.local.entity.RideGroupEntity
import `in`.shvms.trackme.data.local.entity.RideGroupLegEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class RideGroupDaoTest {
    private fun group(id: String, title: String? = null, synced: Boolean = false) =
        RideGroupEntity(
            groupId = id,
            persona = "RUN",
            createdAtMillis = 1,
            updatedAtMillis = 2,
            title = title,
            isSynced = synced,
        )

    private fun legs(id: String) = listOf("1", "2").mapIndexed { i, r ->
        RideGroupLegEntity(groupId = id, sourceRideId = r, legOrder = i)
    }

    private fun db() = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(),
        AppDatabase::class.java,
    ).allowMainThreadQueries().build()

    @Test
    fun updatingAGroupKeepsItsLegs() = runBlocking {
        val db = db()
        try {
            val dao = db.rideGroupDao()
            dao.upsertGroup(group("g1"))
            dao.insertLegs(legs("g1"))

            dao.upsertGroup(group("g1", title = "Renamed", synced = true))

            assertEquals("Renamed", dao.getGroupById("g1")?.title)
            assertEquals(true, dao.getGroupById("g1")?.isSynced)
            assertEquals(2, dao.getLegsForGroup("g1").size)
        } finally {
            db.close()
        }
    }

    @Test
    fun ridesCanBeJoinedAgainAfterUndo() = runBlocking {
        val db = db()
        try {
            val dao = db.rideGroupDao()
            dao.upsertGroup(group("g1"))
            dao.insertLegs(legs("g1"))

            assertEquals(1, dao.deactivateGroup("g1", 3))
            assertFalse(dao.getGroupById("g1")!!.isActive)
            assertEquals(0, dao.getLegsForGroup("g1").size)

            dao.upsertGroup(group("g2"))
            dao.insertLegs(legs("g2"))
            assertEquals(2, dao.getLegsForGroup("g2").size)
        } finally {
            db.close()
        }
    }
}

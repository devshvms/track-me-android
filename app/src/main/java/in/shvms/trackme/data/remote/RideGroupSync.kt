package `in`.shvms.trackme.data.remote

import androidx.room.withTransaction
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.Source
import `in`.shvms.trackme.data.local.AppDatabase
import `in`.shvms.trackme.data.local.entity.RideGroupEntity
import `in`.shvms.trackme.data.local.entity.RideGroupLegEntity
import kotlinx.coroutines.tasks.await

private data class GroupDocument(
    val group: RideGroupEntity,
    val ids: List<String>,
    val imports: List<String>,
) {
    fun encode() = mapOf(
        "schemaVersion" to 1,
        "groupId" to group.groupId,
        "persona" to group.persona,
        "createdAtMillis" to group.createdAtMillis,
        "updatedAtMillis" to group.updatedAtMillis,
        "isActive" to group.isActive,
        "sourceRideIds" to ids,
        "importedSourceRideIds" to imports,
        "seamsJson" to group.seamsJson,
        "title" to group.title,
    )
}

private fun decodeGroup(id: String, data: Map<String, Any>): GroupDocument? {
    if ((data["schemaVersion"] as? Number)?.toInt() != 1) return null
    val active = data["isActive"] as? Boolean ?: return null
    val ids = (data["sourceRideIds"] as? List<*>)?.map {
        if (it !is String || it.isBlank() || '/' in it) return null
        it
    }.orEmpty()
    if (active && (ids.size < 2 || ids.distinct().size != ids.size)) return null
    val imports = (data["importedSourceRideIds"] as? List<*>)?.filterIsInstance<String>().orEmpty()
    return GroupDocument(
        RideGroupEntity(
            groupId = id, persona = data["persona"] as? String ?: return null,
            createdAtMillis = (data["createdAtMillis"] as? Number)?.toLong() ?: return null,
            updatedAtMillis = (data["updatedAtMillis"] as? Number)?.toLong() ?: return null,
            isActive = active, isSynced = true,
            seamsJson = data["seamsJson"] as? String ?: "[]", title = data["title"] as? String,
        ), ids, imports.filter(ids::contains)
    )
}

/** Only metadata travels here. Missing parent documents invalidate the projection, never the legs. */
internal suspend fun AppDatabase.syncRideGroups(user: DocumentReference, enabled: () -> Boolean) {
    if (!enabled()) return
    val dao = rideGroupDao()
    val groups = user.collection("ride_groups")
    for (row in dao.unsynced()) {
        if (!enabled()) return
        val ids = dao.getLegsForGroup(row.groupId).map { it.sourceRideId }
        if (row.isActive && (ids.size < 2 || ids.any { !dao.isUploaded(it) })) continue
        val doc = GroupDocument(row, ids, ids.filter { dao.isImported(it) })
        val ref = groups.document(row.groupId)
        val written = user.firestore.runTransaction { txn ->
            val stored = txn.get(ref)
            val prior = stored.data?.let { decodeGroup(row.groupId, it) }
            if (stored.exists() && (prior == null || !prior.group.isActive ||
                    prior.group.updatedAtMillis > row.updatedAtMillis)) false
            else {
                txn.set(ref, doc.encode())
                true
            }
        }.await()
        if (written) dao.markSynced(row.groupId, row.updatedAtMillis, row.isActive)
    }
    val remote = groups.get(Source.SERVER).await().documents.mapNotNull { snapshot ->
        snapshot.data?.let { decodeGroup(snapshot.id, it) }
    }.sortedWith(compareBy<GroupDocument> { it.group.isActive }.thenByDescending { it.group.updatedAtMillis }
        .thenByDescending { it.group.groupId })
    for ((group, ids, imports) in remote) {
        if (!enabled()) return
        val missing = group.isActive && ids.any {
            !user.collection("rides").document(it).get(Source.SERVER).await().exists()
        }
        withTransaction {
            if (!enabled()) return@withTransaction
            val old = dao.getGroupById(group.groupId)
            if (old != null && group.isActive && (!old.isActive || old.updatedAtMillis > group.updatedAtMillis)) {
                return@withTransaction
            }
            val conflicts = if (group.isActive && !missing) ids.mapNotNull { dao.owner(it) }
                .distinct().filter { it.groupId != group.groupId } else emptyList()
            if (conflicts.any { it.updatedAtMillis > group.updatedAtMillis ||
                    (it.updatedAtMillis == group.updatedAtMillis && it.groupId > group.groupId) }) return@withTransaction
            for (other in conflicts) dao.deactivateGroup(other.groupId, group.updatedAtMillis)
            dao.deleteLegsForGroup(group.groupId)
            dao.upsertGroup(group.copy(isActive = group.isActive && !missing))
            if (group.isActive && !missing) {
                imports.forEach { dao.restoreImported(it) }
                dao.insertLegs(ids.mapIndexed { index, key ->
                    RideGroupLegEntity(groupId = group.groupId, sourceRideId = key, legOrder = index)
                })
            }
        }
    }
}

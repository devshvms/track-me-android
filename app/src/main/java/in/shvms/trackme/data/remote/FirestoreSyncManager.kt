package `in`.shvms.trackme.data.remote

import androidx.room.withTransaction
import `in`.shvms.trackme.data.local.AppDatabase
import android.util.Log
import `in`.shvms.trackme.auth.AuthManager
import `in`.shvms.trackme.data.local.HOME_DASHBOARD_METADATA_VERSION
import `in`.shvms.trackme.data.local.dao.RideDao
import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import `in`.shvms.trackme.data.local.entity.PauseOrigin
import `in`.shvms.trackme.data.local.entity.PostRideCalculation
import `in`.shvms.trackme.data.local.entity.RideEntity
import `in`.shvms.trackme.domain.sync.RideChunking
import `in`.shvms.trackme.domain.sync.RideDeletion
import `in`.shvms.trackme.utils.RideUtils
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.tasks.await
import java.util.concurrent.atomic.AtomicLong

/**
 * Coerce a Firestore-decoded value into epoch-milliseconds.
 * Handles Android-written Long (ms), iOS-written com.google.firebase.Timestamp,
 * and defensively a numeric Double (seconds vs ms heuristic) or a java.util.Date.
 * Returns null only when the value is genuinely absent/uninterpretable.
 */
internal fun coerceEpochMillis(value: Any?): Long? = when (value) {
    null -> null
    is Long -> value
    is Int -> value.toLong()
    is com.google.firebase.Timestamp -> value.toDate().time
    is java.util.Date -> value.time
    is Double -> {
        // Firestore may surface a whole number as Double. Disambiguate s vs ms:
        // anything below ~10^11 is implausible as ms (that's year 1973) → treat as seconds.
        if (value < 100_000_000_000.0) (value * 1000.0).toLong() else value.toLong()
    }
    is Number -> value.toLong()   // fallback for any other numeric wrapper
    else -> null
}

// Pure. distanceMeters mirrors GPSProcessor's GeoDistanceCalculator seam so tests inject haversine.
internal fun computeCalcFromPoints(
    points: List<GPSPointEntity>,
    persona: `in`.shvms.trackme.domain.model.RidePersona,
    distanceMeters: (a: GPSPointEntity, b: GPSPointEntity) -> Float
): PostRideCalculation {
    if (points.size < 2) return PostRideCalculation(0f, 0.0, 0f, 0L, rawPointCount = points.size)
    var totalDistance = 0.0
    var activeTimeMs = 0L
    var maxSpeed = 0f
    for (i in 1 until points.size) {
        val prev = points[i - 1]; val cur = points[i]
        if (cur.speed > maxSpeed) maxSpeed = cur.speed
        // TASK-257 left this policy alone deliberately. This path counts the distance across a gap
        // and books the time as pause; GPSProcessor drops the distance instead. **The two have
        // disagreed since before this task** and a ride's distance can therefore change depending on
        // which path last computed it. That is worth settling, but it is not shvm's reported bug --
        // a manual pause now leaves a flagged point, so `isPaused` below excludes it on both paths.
        // Changing the gap policy here as a side effect would be a silent behaviour change.
        if (!prev.isPaused && !cur.isPaused) {
            totalDistance += distanceMeters(prev, cur)
            val gap = cur.timestamp - prev.timestamp
            // TASK-259: was `gap in 1..60_000`, behind a comment claiming it matched the
            // processor's intent. It never did -- the processor capped at 15s. Now the shared rule.
            if (`in`.shvms.trackme.data.local.countsAsMovingTime(prev, cur)) activeTimeMs += gap
        }
    }
    if (points[0].speed > maxSpeed) maxSpeed = points[0].speed
    val avgSpeed = if (activeTimeMs > 0) (totalDistance / (activeTimeMs / 1000f)).toFloat() else 0f
    val total = points.last().timestamp - points.first().timestamp
    val pauseMs = maxOf(0L, total - activeTimeMs)
    return PostRideCalculation(
        maxSpeed,
        totalDistance,
        avgSpeed,
        pauseMs,
        rawPointCount = points.size,
        elevationGainMeters = `in`.shvms.trackme.domain.processor.calculateElevationGainMeters(points),
    )
}

/** Sample rides and local tombstones are never candidates for any bulk upload pass. */
internal fun isRideEligibleForCloudSync(ride: RideEntity): Boolean =
    !ride.isSample && !ride.pendingDelete

/** Additive cross-device dashboard facts. No user copy or location coordinates are included. */
internal fun dashboardCloudMetadata(ride: RideEntity, pointCount: Int): Map<String, Any?> = buildMap {
    put("rawPointCount", pointCount.coerceAtLeast(0))
    put("startZoneId", ride.startZoneId)
    put("trackingAlgorithmVersion", ride.trackingAlgorithmVersion)
    // A pre-v2 row's zero is a migration placeholder, not an observed active duration. Omitting the
    // field lets another client reconstruct it from points instead of freezing that placeholder.
    if (ride.dashboardMetadataVersion >= HOME_DASHBOARD_METADATA_VERSION) {
        put("activeDurationMillis", ride.dashboardActiveDurationMillis)
    }
}

sealed class SyncResult {
    object Idle : SyncResult()
    object Syncing : SyncResult()
    data class Success(val uploaded: Int, val downloaded: Int) : SyncResult()
    data class Error(val message: String) : SyncResult()
}

/**
 * Outcome of one [FirestoreSyncManager.downloadNextBatch] step.
 * [insertedCount] counts rides that actually landed in Room — a page can be non-empty and still
 * insert nothing when every document on it is already local.
 * [reachedEnd] is true once the cursor has walked past the last document in the collection.
 */
data class CloudPageResult(val insertedCount: Int, val reachedEnd: Boolean)

/**
 * Pure. Decide whether the paginator should stop after a page, or keep skipping ahead because the
 * page held nothing new. Returns null to mean "fetch another page".
 */
internal fun cloudPageOutcome(
    documentsOnPage: Int,
    batchSize: Int,
    insertedSoFar: Int,
    pagesFetched: Int,
    maxPagesPerCall: Int
): CloudPageResult? = when {
    // Firestore only under-fills a limit at the end of the collection.
    documentsOnPage < batchSize -> CloudPageResult(insertedSoFar, reachedEnd = true)
    insertedSoFar > 0 -> CloudPageResult(insertedSoFar, reachedEnd = false)
    pagesFetched >= maxPagesPerCall -> CloudPageResult(insertedSoFar, reachedEnd = false)
    else -> null
}

/**
 * TASK-395: Result of isolating per-ride uploads across a sync pass so one failing ride never
 * starves subsequent eligible rides or downstream cloud history hydration.
 */
internal data class UploadPassOutcome(
    val uploadedCount: Int,
    val failedCount: Int,
    val firstFailureMessage: String?,
)

/**
 * Pure per-ride isolation runner: catches [Exception] per ride while rethrowing
 * [CancellationException] immediately so structured concurrency cancellation stays intact.
 */
internal suspend fun uploadRidesWithIsolation(
    rideIds: List<Long>,
    uploadOne: suspend (Long) -> Boolean,
): UploadPassOutcome {
    var uploaded = 0
    var failed = 0
    var firstError: String? = null
    for (rideId in rideIds) {
        try {
            if (uploadOne(rideId)) uploaded++
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed++
            if (firstError == null) {
                firstError = e.localizedMessage ?: "Failed to upload ride $rideId"
            }
        }
    }
    return UploadPassOutcome(
        uploadedCount = uploaded,
        failedCount = failed,
        firstFailureMessage = firstError,
    )
}

/**
 * TASK-395: Prevents rapid OEM JobScheduler constraint churn from hammering Room and Firestore cache
 * allocations every few seconds after a failure.
 */
internal class PeriodicSyncThrottle(
    private val minFailureCooldownMs: Long = 60_000L,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private val lastFailureAtMs = AtomicLong(Long.MIN_VALUE)

    fun shouldSkipDueToCooldown(): Boolean {
        val failedAt = lastFailureAtMs.get()
        if (failedAt == Long.MIN_VALUE) return false
        val elapsed = clockMs() - failedAt
        return elapsed in 0 until minFailureCooldownMs
    }

    fun recordFailure() {
        lastFailureAtMs.set(clockMs())
    }

    fun recordSuccess() {
        lastFailureAtMs.set(Long.MIN_VALUE)
    }
}

class FirestoreSyncManager(
    private val rideDao: RideDao,
    private val authManager: AuthManager,
    private val errorLogger: `in`.shvms.trackme.utils.logger.ErrorLogger,
    private val preferencesManager: `in`.shvms.trackme.data.local.AppPreferencesManager? = null,
    private val database: AppDatabase,
    private val flags: FeatureFlagsManager? = null,
) {
    private suspend fun syncGroups(uid: String) {
        try {
            database.syncRideGroups(firestore.collection("users").document(uid)) {
                flags?.isEnabled(FeatureFlag.RX_JOIN_RIDES) == true && authManager.currentUser.value?.uid == uid
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // Join metadata can be retried independently of a successful ride backup.
            errorLogger.recordException(error)
        }
    }

    fun requestGroupSync() {
        val uid = authManager.currentUser.value?.uid ?: return
        syncScope.launch { syncGroups(uid) }
    }

    private val firestore = FirebaseFirestore.getInstance()

    // A background sync failure must never kill the process: an unhandled exception
    // in a launch {} on this scope is fatal on Android (v1.5.11 signed-out crash).
    private val syncScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e ->
            errorLogger.log("Unhandled sync coroutine failure")
            errorLogger.recordException(e)
        }
    )

    private val _syncResult = MutableStateFlow<SyncResult>(SyncResult.Idle)
    val syncResult: StateFlow<SyncResult> = _syncResult.asStateFlow()

    val totalCloudRidesCount = MutableStateFlow(0)

    /**
     * TASK-422 Slice 2b: the rider's cloud ride count from a SERVER read in this session, or null
     * until one succeeds. [totalCloudRidesCount] starts at 0 and stays 0 when its read fails, so the
     * achievement "Wait" gate (`HistoryCompleteness`) can't tell "no cloud rides" from "unknown" by it.
     * TASK-440: tagged with the account it was read for, so it never stands in for another account.
     */
    val serverCloudRideCount = MutableStateFlow<`in`.shvms.trackme.domain.achievements.ServerCloudRideCount?>(null)

    private val periodicSyncMutex = Mutex()
    private val periodicSyncThrottle = PeriodicSyncThrottle()

    // History pagination cursor. Held as a DocumentSnapshot, not a startTime value: Firestore
    // range filters are scoped to one value type, so a numeric `whereLessThan("startTime", ...)`
    // silently skips every ride whose startTime iOS wrote as a Timestamp. A snapshot cursor is a
    // position in the ordered result set, so it walks across that type boundary and sees both.
    private var pageCursorUid: String? = null
    private var pageCursor: com.google.firebase.firestore.DocumentSnapshot? = null

    init {
        syncScope.launch {
            authManager.currentUser.collect { user ->
                resetCloudPagination()
                refreshCloudCount()
                if (user != null) resumePendingDeletes()
            }
        }
    }

    /**
     * Finishes any deletion that was interrupted between its two halves — SCOPE_1.7.3 §0 contract 5.
     *
     * The order is `pendingDelete` locally → cloud batch → local delete, and a process death can
     * land in either gap. §2(a) is explicit that an offline delete must be *"durable across app
     * restart — a cloud delete that exists only in memory is an orphan waiting for a process
     * death."* Firestore's own persistence covers a batch that was already committed; this covers
     * the ride that never got that far, and the ride whose cloud half succeeded while the local
     * half did not.
     *
     * Re-running the whole delete is safe because a Firestore delete is idempotent: deleting an
     * already-absent document succeeds. Retrying is therefore always the right move, and doing
     * nothing is the only wrong one — a stranded flag makes the ride invisible to the uploader and
     * still present in History, and it would never resolve itself.
     */
    private suspend fun resumePendingDeletes() {
        val stranded = runCatching { rideDao.getPendingDeleteRides() }.getOrNull().orEmpty()
        for (ride in stranded) {
            val docId = ride.firestoreId?.takeIf { it.isNotBlank() }
                ?: ride.id.toString().takeIf { ride.isSynced }
                ?: run {
                    // Never reached the cloud. Nothing to cascade; just finish locally.
                    rideDao.deletePointsForRide(ride.id)
                    rideDao.deleteRide(ride.id)
                    continue
                }
            when (val outcome = deleteRide(docId)) {
                is RideDeletion.Outcome.Rejected -> {
                    // Still refused. Restore the row rather than leaving it stranded again —
                    // contract 6: only rejected restores, and a flag that survives two attempts is
                    // a ride the user can see and retry rather than one lost between states.
                    errorLogger.log("Resumed ride deletion still rejected (${outcome.cause.bucket})")
                    rideDao.setPendingDelete(ride.id, false)
                }
                else -> {
                    rideDao.deletePointsForRide(ride.id)
                    rideDao.deleteRide(ride.id)
                }
            }
        }
    }

    /** Rewind the history paginator to the top of the collection (sign-in/out, full re-sync). */
    fun resetCloudPagination() {
        pageCursorUid = null
        pageCursor = null
    }

    fun refreshCloudCount() {
        val user = authManager.currentUser.value ?: run {
            totalCloudRidesCount.value = 0
            serverCloudRideCount.value = null
            preferencesManager?.clearCloudLifetimeTotals()
            return
        }
        syncScope.launch {
            try {
                val aggregateQuery = firestore.collection("users")
                    .document(user.uid)
                    .collection("rides")
                    .aggregate(
                        com.google.firebase.firestore.AggregateField.count(),
                        com.google.firebase.firestore.AggregateField.sum("activeDurationMillis"),
                        com.google.firebase.firestore.AggregateField.sum("distance"),
                    )
                val snapshot = aggregateQuery.get(com.google.firebase.firestore.AggregateSource.SERVER).await()
                val count = snapshot.count.toInt()
                val activeDuration = (snapshot.get(com.google.firebase.firestore.AggregateField.sum("activeDurationMillis")) as? Number)?.toLong() ?: 0L
                val distance = (snapshot.get(com.google.firebase.firestore.AggregateField.sum("distance")) as? Number)?.toDouble() ?: 0.0

                totalCloudRidesCount.value = count
                serverCloudRideCount.value = `in`.shvms.trackme.domain.achievements.ServerCloudRideCount(user.uid, count)
                preferencesManager?.setCloudLifetimeTotals(activeDuration, distance, count)
            } catch (e: Exception) {
                errorLogger.log("Failed to refresh cloud count: ${e.message}")
            }
        }
    }

    fun syncAll() {
        syncScope.launch {
            val user = authManager.currentUser.value ?: run {
                _syncResult.value = SyncResult.Error("Not signed in")
                return@launch
            }
            _syncResult.value = SyncResult.Syncing
            try {
                // --- UPSTREAM: Local → Cloud (ID-only query; never materialize all GPS points) ---
                val unsyncedRideIds = rideDao.getUnsyncedEligibleRideIds()
                val uploadOutcome = uploadRidesWithIsolation(unsyncedRideIds, ::uploadRideInternal)

                // --- DOWNSTREAM: Cloud → Local (Full Sync All) ---
                val downloaded = downloadFromCloud(user.uid, null)
                syncGroups(user.uid)
                refreshCloudCount()
                _syncResult.value = if (uploadOutcome.failedCount > 0) {
                    SyncResult.Error(uploadOutcome.firstFailureMessage ?: "Some rides failed to upload")
                } else {
                    SyncResult.Success(uploadOutcome.uploadedCount, downloaded)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorLogger.log("Sync failed")
                errorLogger.recordException(e)
                _syncResult.value = SyncResult.Error(e.localizedMessage ?: "Unknown error")
            }
        }
    }

    suspend fun syncPeriodic(): SyncResult {
        val user = authManager.currentUser.value ?: return SyncResult.Error("Not signed in")
        if (!periodicSyncMutex.tryLock()) {
            return SyncResult.Error("Periodic sync already in progress")
        }
        try {
            if (periodicSyncThrottle.shouldSkipDueToCooldown()) {
                return SyncResult.Error("Periodic sync cooling down")
            }
            _syncResult.value = SyncResult.Syncing
            // --- UPSTREAM: Local → Cloud (ID-only query + per-ride isolation) ---
            val unsyncedRideIds = rideDao.getUnsyncedEligibleRideIds()
            val uploadOutcome = uploadRidesWithIsolation(unsyncedRideIds, ::uploadRideInternal)

            // --- DOWNSTREAM: Cloud → Local (Lazy Load Top 10 for Periodic Sync) ---
            val downloaded = downloadFromCloud(user.uid, 10)
            syncGroups(user.uid)
            refreshCloudCount()

            return if (uploadOutcome.failedCount > 0) {
                periodicSyncThrottle.recordFailure()
                val message = uploadOutcome.firstFailureMessage ?: "Failed to upload ${uploadOutcome.failedCount} ride(s)"
                errorLogger.log("Periodic sync partial failure: $message")
                SyncResult.Error(message).also { _syncResult.value = it }
            } else {
                periodicSyncThrottle.recordSuccess()
                SyncResult.Success(uploadOutcome.uploadedCount, downloaded).also { _syncResult.value = it }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            periodicSyncThrottle.recordFailure()
            errorLogger.log("Periodic sync failed")
            errorLogger.recordException(e)
            return SyncResult.Error(e.localizedMessage ?: "Unknown error").also { _syncResult.value = it }
        } finally {
            periodicSyncMutex.unlock()
        }
    }

    fun syncRecent(limit: Int) {
        syncScope.launch {
            val user = authManager.currentUser.value ?: return@launch
            _syncResult.value = SyncResult.Syncing
            try {
                val downloaded = downloadFromCloud(user.uid, limit)
                refreshCloudCount()
                _syncResult.value = SyncResult.Success(0, downloaded)
            } catch (e: Exception) {
                errorLogger.log("Sync recent failed")
                errorLogger.recordException(e)
                _syncResult.value = SyncResult.Error(e.localizedMessage ?: "Unknown error")
            }
        }
    }

    private suspend fun downloadFromCloud(uid: String, limit: Int? = null): Int {
        var count = 0
        val existingFirestoreIds = rideDao.getKnownFirestoreIds().toSet()

        var query: com.google.firebase.firestore.Query = firestore.collection("users")
            .document(uid)
            .collection("rides")
            .orderBy("startTime", com.google.firebase.firestore.Query.Direction.DESCENDING)

        if (limit != null) {
            query = query.limit(limit.toLong())
        }

        val snapshot = query.get().await()

        for (doc in snapshot.documents) {
            if (existingFirestoreIds.contains(doc.id)) continue
            if (insertRideDocument(doc)) {
                count++
            }
        }
        return count
    }

    /**
     * Pull the next slice of cloud rides for the History list.
     *
     * Walks the `rides` collection with a DocumentSnapshot cursor rather than a startTime range
     * filter. That matters because `startTime` is mixed-type in practice — Android uploads a Long
     * (Firestore Number), iOS uploads a Date (Firestore Timestamp) — and range filters only ever
     * match one type group, so the old numeric cursor could never reach an iOS-written ride.
     *
     * Pages whose documents are all already local are skipped over rather than returned, so a
     * single call makes visible progress instead of burning a scroll gesture on a no-op page.
     * [maxPagesPerCall] bounds how far one call will skip ahead.
     */
    suspend fun downloadNextBatch(
        uid: String,
        batchSize: Int = 10,
        maxPagesPerCall: Int = 25
    ): CloudPageResult {
        if (pageCursorUid != uid) {
            pageCursorUid = uid
            pageCursor = null
        }

        val knownFirestoreIds = rideDao.getKnownFirestoreIds().toMutableSet()

        var inserted = 0
        var pagesFetched = 0

        while (true) {
            var query: com.google.firebase.firestore.Query = firestore.collection("users")
                .document(uid)
                .collection("rides")
                .orderBy("startTime", com.google.firebase.firestore.Query.Direction.DESCENDING)

            pageCursor?.let { query = query.startAfter(it) }

            val snapshot = query.limit(batchSize.toLong()).get().await()
            pagesFetched++

            if (snapshot.documents.isEmpty()) {
                return CloudPageResult(inserted, reachedEnd = true)
            }
            pageCursor = snapshot.documents.last()

            for (doc in snapshot.documents) {
                if (knownFirestoreIds.contains(doc.id)) continue
                if (insertRideDocument(doc)) {
                    knownFirestoreIds.add(doc.id)
                    inserted++
                }
            }

            cloudPageOutcome(
                documentsOnPage = snapshot.documents.size,
                batchSize = batchSize,
                insertedSoFar = inserted,
                pagesFetched = pagesFetched,
                maxPagesPerCall = maxPagesPerCall
            )?.let { return it }
        }
    }

    /**
     * Reads a ride's points from whichever shape the cloud copy is in — SCOPE_1.7.3 §2(a).
     *
     * **Both shapes are permanent, not a migration that ends.** Every ride uploaded before 1.7.3
     * keeps its `points` array, and rewriting them all would be a mass re-upload of the user's
     * entire history for no benefit they can see. The array is checked first because it is the
     * cheaper answer and needs no extra reads.
     *
     * Returns null when the ride must be **skipped rather than partially imported**. The parent is
     * written last, so a parent that exists should always have all its chunks; if one is missing
     * anyway, half a ride that reassembles into something plausible is worse than no ride — it
     * would look like a real ride that simply ended early, and the user would have no way to tell.
     */
    @Suppress("UNCHECKED_CAST")
    private suspend fun readPointMaps(
        doc: com.google.firebase.firestore.DocumentSnapshot
    ): List<Map<String, Any>>? {
        (doc.get("points") as? List<Map<String, Any>>)?.let { return it }

        val chunkCount = doc.getLong(RideChunking.CHUNK_COUNT_FIELD)?.toInt() ?: return emptyList()
        if (chunkCount <= 0) return emptyList()

        val pointsRef = doc.reference.collection(RideChunking.POINTS_SUBCOLLECTION)
        val assembled = mutableListOf<Map<String, Any>>()
        // Exactly chunkCount chunks, by constructed id, in order — never a query. That is what
        // makes a stale orphan from a re-upload inert, and what keeps reassembly ordered by
        // construction rather than by however the server happened to sort.
        for (id in RideChunking.chunkIds(chunkCount)) {
            val chunk = pointsRef.document(id).get().await()
            val slice = chunk.get(RideChunking.CHUNK_POINTS_FIELD) as? List<Map<String, Any>>
            if (!chunk.exists() || slice == null) {
                errorLogger.log("Ride ${doc.id} is missing chunk $id of $chunkCount; skipping it")
                return null
            }
            assembled += slice
        }
        return assembled
    }

    private suspend fun insertRideDocument(doc: com.google.firebase.firestore.DocumentSnapshot): Boolean {
        return try {
            val docId = doc.id
            val startTime = coerceEpochMillis(doc.get("startTime")) ?: return false
            val endTime = coerceEpochMillis(doc.get("endTime"))
            val sourceInfo = doc.getString("sourceInfo") ?: "Cloud Sync"
            val title = doc.getString("title") ?: RideUtils.getDefaultTitle(startTime)

            val maxSpeed = (doc.getDouble("maxSpeed") ?: 0.0).toFloat()
            val distance = doc.getDouble("distance") ?: 0.0
            val avgSpeed = (doc.getDouble("avgSpeed") ?: 0.0).toFloat()
            val pauseDuration = doc.getLong("pauseDuration") ?: 0L
            val elevationGainMeters = doc.getDouble("elevationGainMeters")
            val persistedActiveDuration = doc.getLong("activeDurationMillis")

            val docHasStats = doc.get("distance") != null

            val pointsList = readPointMaps(doc) ?: return false
            val gpsPoints = pointsList.mapIndexed { index, map ->
                GPSPointEntity(
                    rideId = 0L,
                    latitude = (map["lat"] as? Double) ?: 0.0,
                    longitude = (map["lng"] as? Double) ?: 0.0,
                    altitude = (map["altitude"] as? Double) ?: 0.0,
                    accuracy = ((map["accuracy"] as? Double) ?: 0.0).toFloat(),
                    speed = ((map["speed"] as? Double) ?: 0.0).toFloat(),
                    timestamp = coerceEpochMillis(map["timestamp"]) ?: (startTime + index * 1000L),
                    isPaused = (map["isPaused"] as? Boolean) ?: false,
                    pauseOrigin = PauseOrigin.fromStoredValue(map["pauseOrigin"] as? String),
                    cumulativeDistanceMeters = (map["cumulativeDistanceMeters"] as? Number)?.toDouble(),
                    displayLatitude = (map["displayLat"] as? Number)?.toDouble(),
                    displayLongitude = (map["displayLng"] as? Number)?.toDouble(),
                )
            }

            val calc = if (docHasStats) {
                PostRideCalculation(
                    maxSpeed,
                    distance,
                    avgSpeed,
                    pauseDuration,
                    rawPointCount = gpsPoints.size,
                    elevationGainMeters = elevationGainMeters,
                )
            } else if (gpsPoints.isNotEmpty()) {
                computeCalcFromPoints(
                    gpsPoints,
                    runCatching {
                        `in`.shvms.trackme.domain.model.RidePersona.valueOf(
                            doc.getString("persona") ?: "AUTO"
                        )
                    }.getOrDefault(`in`.shvms.trackme.domain.model.RidePersona.AUTO),
                ) { a, b ->
                    val r = FloatArray(1)
                    android.location.Location.distanceBetween(a.latitude, a.longitude, b.latitude, b.longitude, r)
                    r[0]
                }
            } else {
                PostRideCalculation(0f, 0.0, 0f, 0L, rawPointCount = gpsPoints.size)
            }

            val persona = doc.getString("persona") ?: "AUTO"
            val syncedLiveShareMode = doc.getString("liveShareMode")
            val syncedLiveShareIntervalsJson = doc.getString("liveShareIntervalsJson")
            val syncedIsBroadcasted = doc.getBoolean("isBroadcasted") == true || syncedLiveShareMode != null
            val ride = RideEntity(
                startTime = startTime,
                endTime = endTime,
                sourceInfo = sourceInfo,
                source = doc.getString("source") ?: "RECORDED",
                isBroadcasted = syncedIsBroadcasted,
                isSynced = true,
                firestoreId = docId,
                title = title,
                persona = persona,
                startZoneId = doc.getString("startZoneId"),
                trackingAlgorithmVersion = doc.getLong("trackingAlgorithmVersion")?.toInt(),
                revealKind = doc.getString("revealKind"),
                revealPreviousBest = doc.getDouble("revealPreviousBest"),
                revealMilestoneCount = doc.getLong("revealMilestoneCount")?.toInt(),
                liveShareMode = syncedLiveShareMode,
                liveShareIntervalsJson = syncedLiveShareIntervalsJson,
                earnedAchievementsJson = doc.getString("earnedAchievementsJson"),
                postRideCalculation = calc
            )
            val reconstructedActiveDuration =
                `in`.shvms.trackme.data.local.dashboardActiveDurationFromPoints(gpsPoints)
            val activeDuration = persistedActiveDuration ?: reconstructedActiveDuration
            // TASK-246: the route shape must be built here too. Omitting it let a downloaded ride
            // land with points, a null polyline and the *current* metadata version, which the
            // backfill's version gate then skipped forever -- so every cloud ride kept the generic
            // glyph. `ride` is freshly constructed, so the parameter's default (the existing
            // polyline) is always null on this path.
            val downloadedPolyline =
                `in`.shvms.trackme.data.local.dashboardRoutePolylineFromPoints(gpsPoints)
            val newRide = if (activeDuration != null) {
                `in`.shvms.trackme.data.local.withDashboardMetadata(
                    ride,
                    activeDuration,
                    gpsPoints.size,
                    downloadedPolyline,
                    `in`.shvms.trackme.domain.`import`.RideContentHash.of(gpsPoints),
                )
            } else {
                `in`.shvms.trackme.data.local.withUnavailableDashboardMetadata(
                    ride,
                    gpsPoints.size,
                    downloadedPolyline,
                )
            }
            database.restoreCloudRide(newRide, gpsPoints)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errorLogger.log("Failed to download ride ${doc.id}")
            errorLogger.recordException(e)
            false
        }
    }

    fun uploadRide(rideId: Long) {
        // uploadRideInternal rethrows failures for syncAll()/syncPeriodic() to report;
        // this fire-and-forget path must swallow them — the ride stays local and is
        // retried by the next full sync pass.
        syncScope.launchSyncTask(errorLogger, "uploadRide") {
            uploadRideInternal(rideId)
        }
    }

    /**
     * Serialises one GPS point exactly as the wire format has always had it.
     *
     * Unchanged from the single-document shape on purpose: only the *container* changed, so an
     * existing array-shaped ride and a new chunk hold byte-identical point maps and the reader
     * below can take either without a second decoder.
     */
    private fun pointToMap(point: GPSPointEntity): Map<String, Any> = buildMap {
        put("lat", point.latitude)
        put("lng", point.longitude)
        put("altitude", point.altitude)
        put("accuracy", point.accuracy)
        put("speed", point.speed)
        put("timestamp", point.timestamp)
        put("isPaused", point.isPaused)
        point.pauseOrigin?.let { put("pauseOrigin", it.name) }
        point.cumulativeDistanceMeters?.let { put("cumulativeDistanceMeters", it) }
        point.displayLatitude?.let { put("displayLat", it) }
        point.displayLongitude?.let { put("displayLng", it) }
    }

    /**
     * Uploads a ride as **N chunk documents plus a parent** — SCOPE_1.7.3 §2(a), contracts 3–4.
     *
     * The 1 MiB ceiling was a property of the storage *shape*, not of the data: every point went
     * into one `points` array, and at the measured 100 bytes per point (§9) that shape dies at
     * 10,483 points. A subcollection removes the ceiling entirely and permanently, at any ride
     * length, with post-processing left exactly where it is.
     *
     * **Write order is the whole design.** Chunks first, parent last:
     *
     * - The parent is the **commit marker**. `isSynced` is set only after it lands, so an upload
     *   interrupted halfway leaves chunks with no parent — invisible to every query, rather than a
     *   half-ride that reassembles into something plausible and wrong.
     * - Surplus chunks from a previous, longer upload are removed afterwards. Readers take exactly
     *   `chunkCount` chunks, so a stale orphan is inert even before it is cleaned up — which is
     *   what makes doing this last safe.
     *
     * @return true if this call uploaded the ride, false if it was skipped.
     */
    private suspend fun uploadRideInternal(rideId: Long): Boolean {
        val user = authManager.currentUser.value ?: run {
            // Signed-out is a normal state, not an error: the ride is already saved
            // locally and will sync after the next sign-in.
            errorLogger.log("Skipped upload of ride $rideId: not signed in")
            return false
        }
        try {
            val rideWithPoints = rideDao.getRideWithPointsById(rideId)
                ?: throw IllegalStateException("Ride $rideId was not found")
            if (rideWithPoints.ride.isSynced) return false
            if (rideWithPoints.ride.isSample) {
                errorLogger.log("Skipped upload of local sample ride $rideId")
                return false
            }
            // §0 contract 5: "the uploader must refuse to upload anything carrying it." Without
            // this, deleting a ride while an upload is in flight re-creates it in the cloud after
            // the batch has already removed it — the ride returns from the dead.
            if (rideWithPoints.ride.pendingDelete) {
                errorLogger.log("Skipped upload of ride $rideId: it is pending deletion")
                return false
            }

            val rideDocRef = firestore.collection("users")
                .document(user.uid)
                .collection("rides")
                .document(rideWithPoints.ride.firestoreId ?: rideId.toString())
            val pointsRef = rideDocRef.collection(RideChunking.POINTS_SUBCOLLECTION)

            // How many chunks the cloud copy currently has, so surplus can be cleaned up after.
            // Read before anything is written; a missing/absent parent simply means none.
            val previousChunkCount = runCatching {
                rideDocRef.get().await().getLong(RideChunking.CHUNK_COUNT_FIELD)?.toInt()
            }.getOrNull() ?: 0

            val chunkCount = RideChunking.chunkCount(rideWithPoints.points.size)
            for (index in 0 until chunkCount) {
                val start = index * RideChunking.CHUNK_SIZE
                val end = minOf(start + RideChunking.CHUNK_SIZE, rideWithPoints.points.size)
                val chunkMaps = rideWithPoints.points.subList(start, end).map(::pointToMap)
                pointsRef.document(RideChunking.chunkId(index))
                    .set(mapOf(RideChunking.CHUNK_POINTS_FIELD to chunkMaps))
                    .await()
            }

            val calc = rideWithPoints.ride.postRideCalculation
            val rideData = mapOf<String, Any?>(
                "startTime" to rideWithPoints.ride.startTime,
                "endTime" to rideWithPoints.ride.endTime,
                "sourceInfo" to rideWithPoints.ride.sourceInfo,
                "source" to rideWithPoints.ride.source,
                "title" to (rideWithPoints.ride.title ?: RideUtils.getDefaultTitle(rideWithPoints.ride.startTime)),
                "persona" to rideWithPoints.ride.persona,
                "maxSpeed" to (calc?.maxSpeed ?: 0f),
                "distance" to (calc?.distance ?: 0.0),
                "avgSpeed" to (calc?.avgSpeed ?: 0f),
                "pauseDuration" to (calc?.pauseDuration ?: 0L),
                "elevationGainMeters" to calc?.elevationGainMeters,
                // SCOPE_1.8.9 §13.5: synced because it cannot be recomputed — a restore-from-cloud
                // that dropped it would silently un-earn an Award. Place labels stay local: they are
                // a re-derivable cache of a lookup the user opted into on this device.
                "revealKind" to rideWithPoints.ride.revealKind,
                "revealPreviousBest" to rideWithPoints.ride.revealPreviousBest,
                "revealMilestoneCount" to rideWithPoints.ride.revealMilestoneCount,
                "isBroadcasted" to rideWithPoints.ride.isBroadcasted,
                "liveShareMode" to rideWithPoints.ride.liveShareMode,
                "liveShareIntervalsJson" to rideWithPoints.ride.liveShareIntervalsJson,
                "earnedAchievementsJson" to rideWithPoints.ride.earnedAchievementsJson,
                RideChunking.CHUNK_COUNT_FIELD to chunkCount
            ) + dashboardCloudMetadata(rideWithPoints.ride, rideWithPoints.points.size)

            // LAST. Everything above can be retried; this is what makes the ride real.
            rideDocRef.set(rideData).await()

            val updatedRide = rideWithPoints.ride.copy(isSynced = true, firestoreId = rideDocRef.id)
            rideDao.updateRide(updatedRide)

            // Surplus from a longer previous upload (post-processing compressed 10 chunks to 2).
            // Best-effort: readers already ignore anything past chunkCount, so failing here leaves
            // inert documents rather than a corrupt ride.
            if (previousChunkCount > chunkCount) {
                for (index in chunkCount until previousChunkCount) {
                    runCatching { pointsRef.document(RideChunking.chunkId(index)).delete().await() }
                }
            }
            return true
        } catch (e: Exception) {
            errorLogger.log("Failed to upload ride $rideId")
            errorLogger.recordException(e)
            throw e
        }
    }

    /**
     * Deletes a ride and **every one of its chunks**, as one atomic batched write —
     * SCOPE_1.7.3 §2(a), contracts 5–6.
     *
     * ### Why a batch and not a transaction
     *
     * A Firestore **transaction cannot enumerate a subcollection** — transactions operate on
     * document references known up front and cannot run a collection query, so "read all chunks,
     * then delete them and the parent" is not expressible as one at all. A [WriteBatch] needs no
     * reads, is genuinely atomic server-side, and gets its references from the parent's
     * `chunkCount` rather than from a query.
     *
     * ### Why this is urgent rather than tidy
     *
     * `deleteRide` used to delete only the parent, and **Firestore does not cascade**. The moment
     * chunks exist, that leaves every chunk behind — and because the parent was the only thing
     * pointing at them, they become *unreachable*: no screen lists them, no query finds them, and
     * the app can never delete them again. Location data the user believes they erased would
     * persist indefinitely. For a product that promises deletability and declares it in Play Data
     * Safety, that is a privacy and compliance failure, not untidiness.
     *
     * The chunk count comes from the **parent document**, not from the local point count. Those can
     * legitimately disagree — a re-upload whose surplus cleanup failed leaves more chunks in the
     * cloud than the local ride has points to explain — and deleting the smaller number is exactly
     * how an unreachable orphan is made. Reading the parent also works offline, since it is already
     * in Firestore's local cache from the query that listed it.
     */
    suspend fun deleteRide(firestoreDocId: String): RideDeletion.Outcome {
        val user = authManager.currentUser.value
            ?: return RideDeletion.Outcome.Rejected(RideDeletion.Cause.PERMISSION, null)

        val rideDocRef = firestore.collection("users")
            .document(user.uid)
            .collection("rides")
            .document(firestoreDocId)
        val pointsRef = rideDocRef.collection(RideChunking.POINTS_SUBCOLLECTION)

        // A legacy array-shaped ride has no chunkCount, and correctly resolves to zero: it is a
        // parent document and nothing else.
        val chunkCount = runCatching {
            rideDocRef.get().await().getLong(RideChunking.CHUNK_COUNT_FIELD)?.toInt()
        }.getOrNull() ?: 0

        return try {
            // Children before the parent, always, and the parent in the LAST batch. Violating that
            // in either direction produces the unreachable-orphan state above. Realistic rides are
            // one batch (§2(a): ~499,000 points); the paging path exists so a ride beyond that
            // degrades to non-atomic rather than to wrong.
            val chunkIds = RideChunking.chunkIds(chunkCount)
            val perBatch = RideChunking.DELETE_BATCH_LIMIT
            var index = 0
            while (index < chunkIds.size) {
                val slice = chunkIds.subList(index, minOf(index + perBatch, chunkIds.size))
                val isFinalSlice = index + slice.size >= chunkIds.size
                val batch = firestore.batch()
                slice.forEach { batch.delete(pointsRef.document(it)) }
                // The parent joins the last batch only if it fits; otherwise it gets its own.
                val parentFitsHere = isFinalSlice && slice.size < perBatch
                if (parentFitsHere) batch.delete(rideDocRef)
                commitAwaitingAck(batch)?.let { return it }
                if (isFinalSlice && !parentFitsHere) {
                    val parentBatch = firestore.batch()
                    parentBatch.delete(rideDocRef)
                    commitAwaitingAck(parentBatch)?.let { return it }
                }
                index += slice.size
            }
            if (chunkIds.isEmpty()) {
                val batch = firestore.batch()
                batch.delete(rideDocRef)
                commitAwaitingAck(batch)?.let { return it }
            }
            RideDeletion.Outcome.Acknowledged
        } catch (e: Exception) {
            val status = (e as? com.google.firebase.firestore.FirebaseFirestoreException)?.code?.name
            val cause = RideDeletion.causeOf(status)
            errorLogger.log("Ride deletion rejected (${cause.bucket})")
            // §2(a): only a genuine rejection reaches Crashlytics. The chunk count goes with it —
            // the one number that makes an orphan diagnosable and is not personal.
            errorLogger.recordException(
                IllegalStateException("Cascade delete rejected with $chunkCount chunks", e)
            )
            RideDeletion.Outcome.Rejected(cause, e)
        }
    }

    /**
     * Commits a batch, distinguishing "the server has it" from "it is queued offline".
     *
     * **Offline is not an error, and this is the trap most likely to produce a false message.**
     * Firestore's offline persistence is on by default; when offline the batch is queued locally,
     * survives app restart, and applies on reconnect — but the completion callback does not fire
     * until the *server* acknowledges. Awaiting it and treating the wait as failure would tell the
     * user "couldn't delete, try again" for a deletion that is queued and will succeed, and the
     * retry would then try to delete documents already pending deletion.
     *
     * The timeout is therefore not a network timeout. The write is already durable when it
     * expires, and abandoning the wait does not abandon the write.
     *
     * @return null when the server acknowledged (carry on), or the outcome to return immediately.
     */
    private suspend fun commitAwaitingAck(
        batch: com.google.firebase.firestore.WriteBatch
    ): RideDeletion.Outcome? {
        val acknowledged = kotlinx.coroutines.withTimeoutOrNull(RideDeletion.ACK_TIMEOUT_MS) {
            batch.commit().await()
            true
        }
        return if (acknowledged == null) RideDeletion.Outcome.Queued else null
    }

    suspend fun deleteAllCloudData(): Result<Unit> {
        return try {
            val user = authManager.currentUser.value ?: throw Exception("Not signed in")
            val uid = user.uid
            
            // Delete rides and their chunk subcollections.
            //
            // This path was already shaped correctly — it iterated the `points` subcollection back
            // when nothing wrote one, as dead defensive code. §2(a) notes that the *single-ride*
            // path was the wrong one, and that this must stay correct as chunk counts grow. It
            // queries the subcollection rather than trusting `chunkCount`, deliberately: a wipe is
            // the one place that must also remove orphans left by an interrupted upload, whose
            // parent carries no count at all.
            val ridesRef = firestore.collection("users").document(uid).collection("rides")
            val ridesSnapshot = ridesRef.get().await()
            for (rideDoc in ridesSnapshot) {
                val pointsSnapshot = rideDoc.reference
                    .collection(RideChunking.POINTS_SUBCOLLECTION).get().await()
                // Children before the parent, in batches that respect the 500-operation limit.
                pointsSnapshot.documents
                    .chunked(RideChunking.DELETE_BATCH_LIMIT)
                    .forEach { slice ->
                        val batch = firestore.batch()
                        slice.forEach { batch.delete(it.reference) }
                        batch.commit().await()
                    }
                rideDoc.reference.delete().await()
            }

            val groups = firestore.collection("users").document(uid).collection("ride_groups")
            for (group in groups.get().await()) group.reference.delete().await()
            database.rideGroupDao().clearGroups()

            // Delete emergency configuration and delivery logs owned by this user.
            val emergencyConfigSnapshot = firestore.collection("users").document(uid)
                .collection("emergency_config").get().await()
            for (document in emergencyConfigSnapshot.documents) {
                document.reference.delete().await()
            }

            val emergencyLogsSnapshot = firestore.collection("users").document(uid)
                .collection("emergency_logs").get().await()
            for (document in emergencyLogsSnapshot.documents) {
                document.reference.delete().await()
            }

            // Feedback is user-owned and may be deleted only through the matching UID query.
            val feedbackSnapshot = firestore.collection("feedbacks")
                .whereEqualTo("uid", uid)
                .get().await()
            for (document in feedbackSnapshot.documents) {
                document.reference.delete().await()
            }
            preferencesManager?.clearCloudLifetimeTotals()
            Result.success(Unit)
        } catch (e: Exception) {
            errorLogger.log("Delete all cloud data failed")
            errorLogger.recordException(e)
            Result.failure(e)
        }
    }

    suspend fun submitFeedback(text: String, type: String): Result<Unit> {
        return try {
            val user = authManager.currentUser.value
            val data = hashMapOf(
                "text" to text,
                "type" to type,
                "timestamp" to com.google.firebase.firestore.FieldValue.serverTimestamp(),
                "uid" to (user?.uid ?: "anonymous")
            )
            firestore.collection("feedbacks").add(data).await()
            Result.success(Unit)
        } catch (e: Exception) {
            errorLogger.log("Submit feedback failed")
            errorLogger.recordException(e)
            Result.failure(e)
        }
    }
}

/**
 * Launches a fire-and-forget background task that must never crash the process:
 * an exception escaping a bare launch {} is fatal on Android. Failures are
 * breadcrumb-logged and swallowed; they are recorded at their throw sites.
 */
internal fun CoroutineScope.launchSyncTask(
    errorLogger: `in`.shvms.trackme.utils.logger.ErrorLogger,
    taskName: String,
    block: suspend () -> Unit
): Job = launch {
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        errorLogger.log("Background task '$taskName' failed: ${e.message}")
    }
}

// Recent, full, periodic and paged downloads can all snapshot IDs before any writes.
// Recheck in the same transaction as the parent and points, including pending deletes.
internal suspend fun AppDatabase.restoreCloudRide(
    ride: RideEntity,
    points: List<GPSPointEntity>,
): Boolean = withTransaction {
    val documentId = requireNotNull(ride.firestoreId)
    require(documentId.isNotEmpty() && ride.id == 0L)
    val dao = rideDao()
    if (dao.hasCloudRide(documentId)) return@withTransaction false
    val rideId = dao.insertRide(ride)
    if (points.isNotEmpty()) dao.insertGPSPoints(points.map { it.copy(id = 0L, rideId = rideId) })
    true
}

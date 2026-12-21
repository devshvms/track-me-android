package `in`.shvms.trackme.ui.history

import `in`.shvms.trackme.config.AppConfig
import `in`.shvms.trackme.data.local.entity.RideWithPoints
import `in`.shvms.trackme.domain.RideSplit
import `in`.shvms.trackme.domain.UnitFormatter
import `in`.shvms.trackme.domain.achievements.EarnedAchievement
import `in`.shvms.trackme.domain.export.artifactDeepLink
import `in`.shvms.trackme.domain.export.card.ShareCardFacts
import `in`.shvms.trackme.domain.export.card.ShareCardField
import `in`.shvms.trackme.domain.export.card.ShareCardFigure
import `in`.shvms.trackme.domain.export.card.ShareCardRoute
import `in`.shvms.trackme.domain.export.card.ShareCardSplitRow
import `in`.shvms.trackme.domain.export.template.elevationProfile
import `in`.shvms.trackme.domain.export.template.fastestSplitSegment
import `in`.shvms.trackme.domain.export.template.paceIntensities
import `in`.shvms.trackme.domain.export.template.splitBars
import `in`.shvms.trackme.domain.export.trimGpsPointsWithOutcome
import `in`.shvms.trackme.domain.fastestSplit
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.domain.model.usesPace
import `in`.shvms.trackme.domain.processor.RideGaps
import `in`.shvms.trackme.domain.processor.RouteRenderPlan
import `in`.shvms.trackme.domain.rideSplits
import `in`.shvms.trackme.ui.achievements.shareCardBadges
import `in`.shvms.trackme.ui.localization.AppStrings
import `in`.shvms.trackme.utils.RideUtils
import java.util.Locale

/**
 * TASK-421 Slice 2d-1: turns a ride into [ShareCardFacts], the one input the share studio's three
 * compositions draw from. Choices are applied later, by `ShareCardContent.of`.
 *
 * Every label and value is the Ride Details screen's own (EXPORT_SHARE_CONTRACTS §1–2: the parity target
 * is the screen the share action lives on): the same strings, `UnitFormatter` calls and arguments, and its
 * `HH:MM:SS` durations. The route is always privacy-trimmed; a route too short to trim comes back with
 * `endsTrimmed = false`, which `ShareCardContent.of` treats as no route at all.
 */
internal object ShareCardFactsBuilder {

    fun build(
        ride: RideWithPoints,
        /** `earnedAwardsFor(...)`, already gated by `rx_achievements` / `rx_fastest_splits`. */
        awards: List<EarnedAchievement>,
        strings: AppStrings,
        imperial: Boolean,
        /** The card's date, e.g. "Sun 20 Dec", in the rider's locale. */
        formatDate: (Long) -> String,
        locale: Locale = Locale.getDefault(),
    ): ShareCardFacts {
        val entity = ride.ride
        val persona = RideUtils.personaFromStoredName(entity.persona)
        val points = ride.points
        val calc = entity.postRideCalculation
        val splits = rideSplits(points, imperial)

        val figures = buildMap {
            put(ShareCardField.DISTANCE, ShareCardFigure(strings.distance, UnitFormatter.rideDistance(calc?.distance ?: 0.0, imperial, locale)))
            displayActiveDurationMillis(entity)?.let { put(ShareCardField.MOVING_TIME, ShareCardFigure(strings.duration, rideClock(it, locale))) }
            val averageMps = (calc?.avgSpeed ?: 0f).toDouble()
            if (averageMps > 0.0) {
                put(
                    ShareCardField.EFFORT,
                    if (persona.usesPace) ShareCardFigure(strings.avgPace, UnitFormatter.pace(averageMps, imperial, locale))
                    else ShareCardFigure(strings.avgSpeed, UnitFormatter.speed(averageMps, imperial, locale)),
                )
            }
            displayTotalElapsedMillis(entity)?.let { put(ShareCardField.ELAPSED_TIME, ShareCardFigure(strings.total, rideClock(it, locale))) }
            calc?.elevationGainMeters?.let {
                put(ShareCardField.ELEVATION_GAIN, ShareCardFigure(strings.elevationGain, UnitFormatter.elevation(it, imperial, locale)))
            }
            fastestSplit(splits)?.let { fastest ->
                val label = if (imperial) strings.templateFastestMi else strings.templateFastestKm
                val value = if (persona.usesPace) UnitFormatter.pace(fastest.averageSpeedMps, imperial, locale)
                else UnitFormatter.speed(fastest.averageSpeedMps, imperial, locale)
                put(ShareCardField.FASTEST_SPLIT, ShareCardFigure(label, value))
            }
        }

        // Splits with no moving time draw no bar, so they get no row either: rows and bars stay aligned.
        val bars = splitBars(splits)
        val rows = if (bars.isEmpty()) emptyList() else splits.filter { it.averageSpeedMps > 0.0 }.map { splitRow(it, imperial, locale) }

        return ShareCardFacts(
            title = cardTitle(ride),
            figures = figures,
            route = route(ride, persona, imperial),
            placeStart = entity.placeLabelStart,
            placeFinish = entity.placeLabelEnd,
            dateLine = formatDate(entity.startTime),
            badges = shareCardBadges(awards, strings, imperial, locale),
            // No stored rider condition yet (the v24 field is a follow-up); never inferred.
            riderCondition = null,
            elevation = elevationProfile(points, calc?.elevationGainMeters),
            splits = bars,
            splitRows = rows,
            rideLink = artifactDeepLink(entity),
        )
    }

    /** Ride Details' title rule: a generated title is re-derived, so the card says what the screen says. */
    fun cardTitle(ride: RideWithPoints): String {
        val entity = ride.ride
        val persona = RideUtils.personaFromStoredName(entity.persona)
        val maxKmh = (entity.postRideCalculation?.maxSpeed ?: 0f) * 3.6f
        val stored = entity.title
        return if (stored == null || RideUtils.isGeneratedTitle(stored, entity.startTime, persona)) {
            RideUtils.getDefaultTitle(entity.startTime, persona, maxKmh)
        } else {
            stored
        }
    }

    private fun route(ride: RideWithPoints, persona: RidePersona, imperial: Boolean): ShareCardRoute? {
        val trimmed = trimGpsPointsWithOutcome(ride.points, AppConfig.PRIVACY_TRIM_METERS)
        val drawn = trimmed.points
        val plan = RouteRenderPlan.build(drawn, persona)
        if (plan.solidRuns.none { it.size > 1 }) {
            // Nothing drawable. Too short to trim is the one case that must say so: it is never shown.
            return if (trimmed.hiddenTooShortToTrim) ShareCardRoute(emptyList(), emptyList(), endsTrimmed = false) else null
        }
        val recorded = RideGaps.recordedRuns(drawn, persona)
        val intensities = recorded
            .takeIf { runs -> runs.size == plan.solidRuns.size && runs.indices.all { runs[it].size == plan.solidRuns[it].size } }
            ?.map(::paceIntensities)
        return ShareCardRoute(
            runs = plan.solidRuns,
            joins = plan.dottedJoins,
            runIntensities = intensities,
            fastestSegment = fastestSplitSegment(ride.points, imperial, drawn),
            endsTrimmed = !trimmed.hiddenTooShortToTrim,
        )
    }

    /** "km 3" · "6:02" for a full split; a partial one is labelled with its real distance. */
    private fun splitRow(split: RideSplit, imperial: Boolean, locale: Locale): ShareCardSplitRow {
        val label = if (split.isPartial) UnitFormatter.rideDistance(split.distanceMeters, imperial, locale)
        else "${UnitFormatter.distanceUnitLabel(imperial)} ${split.index}"
        return ShareCardSplitRow(label, splitClock(split.movingMillis, locale))
    }
}

/** Ride Details' `HH:MM:SS` (RideDetailScreen's private `formatDuration`, same arguments). */
internal fun rideClock(durationMillis: Long, locale: Locale = Locale.getDefault()): String {
    if (durationMillis <= 0) return "00:00:00"
    val totalSeconds = durationMillis / 1000
    return String.format(locale, "%02d:%02d:%02d", totalSeconds / 3600, (totalSeconds % 3600) / 60, totalSeconds % 60)
}

/** A split's time, "6:02" (or "1:02:10" past an hour): the stopwatch form split tables use. */
internal fun splitClock(durationMillis: Long, locale: Locale = Locale.getDefault()): String {
    val totalSeconds = (durationMillis / 1000).coerceAtLeast(0)
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) String.format(locale, "%d:%02d:%02d", hours, minutes, seconds)
    else String.format(locale, "%d:%02d", minutes, seconds)
}

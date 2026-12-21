package `in`.shvms.trackme.domain.export.card

import `in`.shvms.trackme.domain.export.isTrackMeArtifactDeepLink
import `in`.shvms.trackme.config.AppConfig
import `in`.shvms.trackme.domain.export.template.ElevationProfile
import `in`.shvms.trackme.domain.export.template.PlaceLabelPolicy
import `in`.shvms.trackme.domain.export.template.PlaceReference
import `in`.shvms.trackme.domain.export.template.SplitBar
import `in`.shvms.trackme.domain.export.template.TemplateCanvas
import `in`.shvms.trackme.domain.processor.RouteCoordinate

/** TASK-421: the share studio's three compositions. [analyticsValue] is identical on iOS. */
enum class ShareCardComposition(val analyticsValue: String) {
    POSTCARD("postcard"),
    RECEIPT("receipt"),
    PHOTO_STICKERS("photo_stickers"),
}

enum class ShareCardSize(val canvas: TemplateCanvas, val analyticsValue: String) {
    SQUARE(TemplateCanvas.SQUARE, "square"),
    STORY(TemplateCanvas.STORY, "story"),
}

/** Every figure a card can carry. EFFORT is pace for Run and Walk and speed for everything else. */
enum class ShareCardField { DISTANCE, MOVING_TIME, EFFORT, ELAPSED_TIME, ELEVATION_GAIN, FASTEST_SPLIT }

/**
 * What the rider picked. One value for all three compositions and both sizes, so changing the focus
 * or the size never loses a choice. The defaults are the signed-off ones (SCOPE_1.9.6 §4).
 */
internal data class ShareCardChoices(
    val composition: ShareCardComposition = ShareCardComposition.POSTCARD,
    val size: ShareCardSize = ShareCardSize.SQUARE,
    val showRoute: Boolean = true,
    val place: PlaceReference = PlaceReference.OFF,
    val showDate: Boolean = true,
    val showBadge: Boolean = true,
    /** The rider's own words about the conditions. Separate from every other choice. */
    val showCondition: Boolean = true,
    /**
     * Which award, when an activity earned several. Null means the leading one. A chosen award that
     * the activity no longer holds shows no badge, never a different one the rider did not pick.
     */
    val badgeKey: String? = null,
    /** In the rider's order. */
    val fields: List<ShareCardField> = listOf(ShareCardField.DISTANCE, ShareCardField.MOVING_TIME, ShareCardField.EFFORT),
) {
    /** The fields that will draw: chosen, supported by this activity, in order, within the limit. */
    fun shownFields(supported: Set<ShareCardField>): List<ShareCardField> =
        fields.filter { it in supported }.take(composition.figureLimit)

    /** Whether [field] can be switched on: a full card takes no more until one is switched off (§11). */
    fun canAdd(field: ShareCardField, supported: Set<ShareCardField>): Boolean =
        field in fields || shownFields(supported).size < composition.figureLimit

    /** [field] switched on or off. Switching on past the limit changes nothing. */
    fun withField(field: ShareCardField, on: Boolean, supported: Set<ShareCardField>): ShareCardChoices = when {
        !on -> copy(fields = fields - field)
        field in fields || !canAdd(field, supported) -> this
        else -> copy(fields = fields + field)
    }

    /** [composition] chosen, keeping the first fields that fit, so every toggle that reads on draws. */
    fun withComposition(composition: ShareCardComposition, supported: Set<ShareCardField>): ShareCardChoices {
        val next = copy(composition = composition)
        val shown = next.shownFields(supported)
        return next.copy(fields = fields.filter { it !in supported || it in shown })
    }
}

/** SCOPE_1.9.6 §11: up to 3 figures on the postcard and stickers, 4 on the receipt. */
internal val ShareCardComposition.figureLimit: Int
    get() = if (this == ShareCardComposition.RECEIPT) 4 else 3

internal data class ShareCardFigure(val label: String, val value: String)

internal data class ShareCardBadge(val key: String, val headline: String, val subline: String?)

/**
 * One split as finished text, in the same order as `splits`: "km 3" · "6:02". A partial last split is
 * labelled with its real distance ("0.4 km"). The receipt's story table and its partial bar read these.
 */
internal data class ShareCardSplitRow(val label: String, val value: String)

/** Everything that could reveal where an activity went, kept in one place so it is removed as one. */
internal data class ShareCardRoute(
    val runs: List<List<RouteCoordinate>>,
    val joins: List<List<RouteCoordinate>>,
    val runIntensities: List<List<Float>>? = null,
    val fastestSegment: List<RouteCoordinate>? = null,
    /**
     * Whether both ends were really cut back. When trim is on, `trimGpsPointsForExport` returns
     * empty points for a route of 400 m or less (and `trimGpsPointsWithOutcome` flags it hidden).
     */
    val endsTrimmed: Boolean,
)

/** What is known about the activity: finished, localised text and geometry, before any choice. */
internal data class ShareCardFacts(
    val title: String,
    /** Only figures this activity supports. */
    val figures: Map<ShareCardField, ShareCardFigure>,
    val route: ShareCardRoute?,
    val placeStart: String?,
    val placeFinish: String?,
    val dateLine: String,
    /** Only awards the stored activity still supports, leading one first. */
    val badges: List<ShareCardBadge>,
    /** What the rider wrote about the conditions, such as "Rainy". Never inferred, null when they didn't. */
    val riderCondition: String?,
    val elevation: ElevationProfile?,
    val splits: List<SplitBar>,
    /** Text for [splits], same order. Empty when not supplied: the receipt then draws bars only. */
    val splitRows: List<ShareCardSplitRow> = emptyList(),
    /** `artifactDeepLink(ride)`. Identifies the activity, so it travels only with the route. */
    val rideLink: String?,
)

/**
 * Exactly what a card may show, and the only thing a renderer is given.
 *
 * Preview, save and share all draw from one of these, and its equality is the render cache key: a
 * picture made while the route was on can never be reused once it is off. A basemap may only be
 * requested for [route]; with no route there are no coordinates to request one for.
 */
internal data class ShareCardContent(
    val composition: ShareCardComposition,
    val size: ShareCardSize,
    val title: String,
    val figures: List<ShareCardFigure>,
    val route: ShareCardRoute?,
    val placeLine: String?,
    val dateLine: String?,
    val badge: ShareCardBadge?,
    /** To be labelled as the rider's observation, not as a measurement. */
    val conditionLine: String?,
    val elevation: ElevationProfile?,
    val splits: List<SplitBar>,
    /** Text for [splits], same order. Empty when not supplied: the receipt then draws bars only. */
    val splitRows: List<ShareCardSplitRow> = emptyList(),
    val link: String,
) {
    /**
     * For `export_saved_to_gallery` and `export_shared`. Reports what the card shows rather than what
     * was switched on, and never a value: no place, title, date or figure.
     */
    val telemetryProperties: Map<String, Any>
        get() = mapOf(
            "composition" to composition.analyticsValue,
            "size" to size.analyticsValue,
            "route" to (route != null),
            "place" to (placeLine != null),
            "badge" to (badge != null),
        )

    companion object {
        /** Applies the rider's choices to the facts. The one place disclosure is decided. */
        fun of(facts: ShareCardFacts, choices: ShareCardChoices): ShareCardContent {
            val route = facts.route?.takeIf { choices.showRoute && it.endsTrimmed && it.runs.any { run -> run.size > 1 } }
            return ShareCardContent(
                composition = choices.composition,
                size = choices.size,
                title = facts.title,
                figures = choices.fields.distinct().mapNotNull(facts.figures::get),
                route = route,
                placeLine = PlaceLabelPolicy.line(choices.place, facts.placeStart, facts.placeFinish),
                dateLine = facts.dateLine.takeIf { choices.showDate },
                badge = facts.badges
                    .takeIf { choices.showBadge }
                    ?.firstOrNull { choices.badgeKey == null || it.key == choices.badgeKey },
                conditionLine = facts.riderCondition?.trim()?.takeIf { choices.showCondition && it.isNotEmpty() },
                elevation = facts.elevation,
                splits = facts.splits,
                splitRows = facts.splitRows,
                link = shareCardLink(facts.rideLink.takeIf { route != null }),
            )
        }
    }
}

/**
 * The link printed on a card, attributed to it. Without [rideLink] it is the install page, which says
 * nothing about the activity.
 */
internal fun shareCardLink(rideLink: String?): String =
    (rideLink?.takeIf(::isTrackMeArtifactDeepLink) ?: AppConfig.REPLAY_DEEP_LINK_BASE_URL) + "?utm_source=share_card"

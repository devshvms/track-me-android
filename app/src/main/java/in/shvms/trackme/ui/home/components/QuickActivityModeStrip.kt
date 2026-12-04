package `in`.shvms.trackme.ui.home.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.ui.components.icon
import `in`.shvms.trackme.ui.localization.LocalAppStrings

/**
 * TASK-381: Ordered quick-select modes paired with [RadialStartRideButton].
 * Keeps `AUTO` first followed by explicit activity intents in a single scrollable strip.
 */
internal val QUICK_ACTIVITY_MODE_ORDER: List<RidePersona> = listOf(
    RidePersona.AUTO,
    RidePersona.CAR_DRIVE,
    RidePersona.BIKE_DRIVE,
    RidePersona.WALK,
    RidePersona.CYCLING,
    RidePersona.RUN,
)

/**
 * Resolves a chip tap against the active dashboard persona, suppressing redundant selections
 * so telemetry and preference updates fire only when the user actually changes mode.
 */
internal fun resolveQuickActivityModeTap(
    current: RidePersona,
    tapped: RidePersona,
): RidePersona? = tapped.takeIf { it != current }

/**
 * TASK-396: First-run discoverability gate — auto-expands the mode selector tray once when a
 * zero-ride user is still on passive `AUTO`, while keeping returning riders' Home uncluttered.
 */
internal fun shouldAutoExpandQuickActivityModes(
    isSummaryResolved: Boolean,
    lifetimeActivityCount: Int,
    selectedPersona: RidePersona,
    hasInteractedThisSession: Boolean,
): Boolean =
    isSummaryResolved &&
        lifetimeActivityCount == 0 &&
        selectedPersona == RidePersona.AUTO &&
        !hasInteractedThisSession

/**
 * Symmetrical tap-to-expand activity mode control docked cleanly above the Play button.
 * Reads and writes `selectedDashboardPersona` without creating a parallel store.
 */
@Composable
fun QuickActivityModeStrip(
    selectedPersona: RidePersona,
    onSelectPersona: (RidePersona) -> Unit,
    modifier: Modifier = Modifier,
    expanded: Boolean = true,
    onToggleExpanded: () -> Unit = {},
) {
    val strings = LocalAppStrings.current
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = expanded,
            transitionSpec = {
                (fadeIn(spring()) + scaleIn(initialScale = 0.94f, animationSpec = spring()))
                    .togetherWith(fadeOut(spring()))
            },
            contentAlignment = Alignment.Center,
            label = "quickActivityModeTray",
        ) { isExpanded ->
            if (!isExpanded) {
                val personaLabel = strings.personaLabel(selectedPersona)
                Surface(
                    onClick = onToggleExpanded,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 4.dp,
                    shadowElevation = 6.dp,
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f),
                    ),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("quick_mode_pill")
                        .semantics(mergeDescendants = true) {
                            contentDescription = "$personaLabel, ${strings.dashboardChangeActivity}"
                        },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = selectedPersona.icon(),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = personaLabel,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f),
                    ),
                    modifier = Modifier
                        .padding(horizontal = 12.dp)
                        .testTag("quick_mode_tray"),
                ) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        items(items = QUICK_ACTIVITY_MODE_ORDER, key = { it.name }) { persona ->
                            val selected = persona == selectedPersona
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectPersona(persona) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = persona.icon(),
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                label = {
                                    Text(
                                        text = strings.personaLabel(persona),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                                    labelColor = MaterialTheme.colorScheme.onSurface,
                                    iconColor = MaterialTheme.colorScheme.primary,
                                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                    selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = selected,
                                    borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                                ),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("quick_mode_chip_${persona.name.lowercase()}"),
                            )
                        }
                    }
                }
            }
        }
    }
}

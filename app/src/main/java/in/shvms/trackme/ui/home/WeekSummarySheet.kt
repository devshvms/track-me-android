package `in`.shvms.trackme.ui.home

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.shvms.trackme.domain.UnitFormatter
import `in`.shvms.trackme.ui.localization.AppStrings
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

internal const val WEEK_GOAL_MIN = 1
internal const val WEEK_GOAL_MAX = 7

internal fun formatWeekDateRange(
    locale: Locale = Locale.getDefault(),
    nowMillis: Long = System.currentTimeMillis(),
): String {
    val start = Calendar.getInstance(locale).apply {
        timeInMillis = nowMillis
        val daysSinceMonday = (get(Calendar.DAY_OF_WEEK) - Calendar.MONDAY + 7) % 7
        add(Calendar.DAY_OF_MONTH, -daysSinceMonday)
    }
    val end = (start.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, 6) }
    val pattern = runCatching {
        DateFormat.getBestDateTimePattern(locale, "EEEdMMM")
    }.getOrNull()?.takeIf { it.isNotBlank() && it != "EEEdMMM" } ?: "EEE d MMM"
    val fmt = SimpleDateFormat(pattern, locale)
    return "${fmt.format(start.time)} – ${fmt.format(end.time)}"
}

internal fun formatWeekSheetSubtitle(
    done: Int,
    goal: Int,
    strings: AppStrings,
    locale: Locale = Locale.getDefault(),
): String {
    val remaining = goal - done
    val raw = when {
        remaining <= 0 -> strings.homeWeekGoalDone
        remaining == 1 -> strings.homeWeekNudgeOne
        else -> String.format(locale, strings.homeWeekNudgeOther, remaining)
    }
    return raw.replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
}

internal fun formatWeekSheetGoalValue(
    goal: Int,
    strings: AppStrings,
    locale: Locale = Locale.getDefault(),
): String = if (goal == 1) {
    String.format(locale, strings.weekSheetGoalValueOne, 1)
} else {
    String.format(locale, strings.weekSheetGoalValueOther, goal)
}

/**
 * Shared "This week" bottom sheet for both 2027 World Home (dark) and Classic Home
 * (light on Classic light, dark on Classic dark), built to `qa/1.9.8/canvas/WeekSheet.jpg`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WeekSummarySheet(
    tripsDone: Int,
    goal: Int,
    distanceMeters: Double,
    activeDurationMillis: Long,
    imperial: Boolean,
    strings: AppStrings,
    darkSurface: Boolean,
    onSelectGoal: (Int) -> Unit,
    onDismiss: () -> Unit,
    locale: Locale = Locale.getDefault(),
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val sheetBg = if (darkSurface) Color(0xFF131A24) else Color.White
    val handleColor = if (darkSurface) Color(0xFF475569) else Color(0xFFCBD5E1)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = sheetBg,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 12.dp, bottom = 8.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .background(handleColor, RoundedCornerShape(2.dp)),
            )
        },
    ) {
        WeekSummarySheetContent(
            tripsDone = tripsDone,
            goal = goal,
            distanceMeters = distanceMeters,
            activeDurationMillis = activeDurationMillis,
            imperial = imperial,
            strings = strings,
            darkSurface = darkSurface,
            onSelectGoal = onSelectGoal,
            onDismiss = onDismiss,
            locale = locale,
        )
    }
}

@Composable
internal fun WeekSummarySheetContent(
    tripsDone: Int,
    goal: Int,
    distanceMeters: Double,
    activeDurationMillis: Long,
    imperial: Boolean,
    strings: AppStrings,
    darkSurface: Boolean,
    onSelectGoal: (Int) -> Unit,
    onDismiss: () -> Unit,
    locale: Locale = Locale.getDefault(),
    nowMillis: Long = System.currentTimeMillis(),
) {
    val safeGoal = goal.coerceIn(WEEK_GOAL_MIN, WEEK_GOAL_MAX)
    val safeDone = tripsDone.coerceAtLeast(0)
    val fill = (safeDone.toFloat() / safeGoal).coerceIn(0f, 1f)
    val sheetBg = if (darkSurface) Color(0xFF131A24) else Color.White
    val tileBg = if (darkSurface) Color(0xFF1D2634) else Color(0xFFF1F5F9)
    val dividerColor = if (darkSurface) Color(0xFF243041) else Color(0xFFE2E8F0)
    val trackColor = if (darkSurface) Color(0xFF273244) else Color(0xFFDCE4EE)
    val accent = if (darkSurface) Color(0xFF38BDF8) else Color(0xFF046EB8)
    val onAccent = if (darkSurface) Color(0xFF0B1220) else Color.White
    val primary = if (darkSurface) Color.White else Color(0xFF0F172A)
    val secondary = if (darkSurface) Color(0xFF94A3B8) else Color(0xFF475569)
    val stepperBtnBg = if (darkSurface) Color(0xFF2A3547) else Color.White
    val dateRange = remember(locale, nowMillis / 3_600_000L) { formatWeekDateRange(locale, nowMillis) }
    val doneTitle = String.format(locale, strings.weekSheetDone, safeDone, safeGoal)
    val doneSubtitle = formatWeekSheetSubtitle(safeDone, safeGoal, strings, locale)
    val goalValueText = formatWeekSheetGoalValue(safeGoal, strings, locale)
    val ratioA11y = String.format(locale, strings.classicWeeklyGoalRatioA11y, safeDone, safeGoal)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(sheetBg)
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(top = 6.dp, bottom = 20.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = strings.dashboardThisWeek,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = dateRange,
                style = MaterialTheme.typography.bodySmall,
                color = secondary,
                maxLines = 1,
            )
        }

        Spacer(Modifier.height(20.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(80.dp)
                    .semantics { contentDescription = ratioA11y },
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(80.dp)) {
                    val stroke = 8.dp.toPx()
                    val inset = stroke / 2f
                    val arcSize = Size(size.width - stroke, size.height - stroke)
                    val topLeft = Offset(inset, inset)
                    drawArc(
                        color = trackColor,
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Round),
                    )
                    if (fill > 0f) {
                        drawArc(
                            color = accent,
                            startAngle = -90f,
                            sweepAngle = fill * 360f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = stroke, cap = StrokeCap.Round),
                        )
                    }
                }
                Text(
                    text = "$safeDone/$safeGoal",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = primary,
                )
            }

            Spacer(Modifier.width(16.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = doneTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = primary,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = doneSubtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = secondary,
                )
            }
        }

        Spacer(Modifier.height(20.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            WeekMetricTile(
                value = UnitFormatter.rideDistance(distanceMeters, imperial, locale),
                label = strings.distance,
                bg = tileBg,
                primary = primary,
                secondary = secondary,
                modifier = Modifier.weight(1f),
            )
            WeekMetricTile(
                value = formatDashboardDuration(activeDurationMillis, strings),
                label = strings.movingTimeAxis,
                bg = tileBg,
                primary = primary,
                secondary = secondary,
                modifier = Modifier.weight(1f),
            )
        }

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 20.dp),
            color = dividerColor,
        )

        Text(
            text = strings.weekSheetGoal,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = primary,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = strings.weekSheetGoalAsk,
            style = MaterialTheme.typography.bodySmall,
            color = secondary,
        )

        Spacer(Modifier.height(14.dp))

        Surface(
            shape = RoundedCornerShape(28.dp),
            color = tileBg,
            modifier = Modifier.fillMaxWidth().height(56.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(
                    onClick = { if (safeGoal > WEEK_GOAL_MIN) onSelectGoal(safeGoal - 1) },
                    enabled = safeGoal > WEEK_GOAL_MIN,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = stepperBtnBg,
                        contentColor = primary,
                        disabledContainerColor = stepperBtnBg.copy(alpha = 0.45f),
                        disabledContentColor = secondary.copy(alpha = 0.45f),
                    ),
                    modifier = Modifier.size(44.dp).semantics {
                        contentDescription = strings.weekSheetGoalLess
                    },
                ) {
                    Icon(Icons.Default.Remove, contentDescription = null)
                }

                Text(
                    text = goalValueText,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(horizontal = 8.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )

                IconButton(
                    onClick = { if (safeGoal < WEEK_GOAL_MAX) onSelectGoal(safeGoal + 1) },
                    enabled = safeGoal < WEEK_GOAL_MAX,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = stepperBtnBg,
                        contentColor = primary,
                        disabledContainerColor = stepperBtnBg.copy(alpha = 0.45f),
                        disabledContentColor = secondary.copy(alpha = 0.45f),
                    ),
                    modifier = Modifier.size(44.dp).semantics {
                        contentDescription = strings.weekSheetGoalMore
                    },
                ) {
                    Icon(Icons.Default.Add, contentDescription = null)
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Text(
            text = strings.weekSheetResets,
            style = MaterialTheme.typography.bodySmall,
            color = secondary,
        )

        Spacer(Modifier.height(20.dp))
        Button(
            onClick = onDismiss,
            shape = RoundedCornerShape(26.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = accent,
                contentColor = onAccent,
            ),
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) {
            Text(
                text = strings.done,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun WeekMetricTile(
    value: String,
    label: String,
    bg: Color,
    primary: Color,
    secondary: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = bg,
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

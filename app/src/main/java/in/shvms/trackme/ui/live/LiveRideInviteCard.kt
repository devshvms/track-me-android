package `in`.shvms.trackme.ui.live

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import `in`.shvms.trackme.data.remote.WatcherInboxInvite
import `in`.shvms.trackme.domain.live.LiveRideActivity
import `in`.shvms.trackme.domain.live.LiveRideCopy
import `in`.shvms.trackme.ui.localization.AppStrings
import java.util.Locale

/**
 * SCOPE_1.9.8 §14 — Invitation card for both Gamified Home's top floating slot (TASK-455/468)
 * and Classic Home when a trusted watcher has an active Live ride.
 */
@Composable
fun LiveRideInviteCard(
    invite: WatcherInboxInvite,
    strings: AppStrings,
    onWatch: () -> Unit,
    modifier: Modifier = Modifier,
    activity: LiveRideActivity = LiveRideActivity.CYCLE,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        tonalElevation = 4.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Sensors,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = String.format(
                        Locale.getDefault(),
                        strings.liveRideInviteCardTitle,
                        invite.riderName,
                        LiveRideCopy.liveNoun(activity, strings),
                    ),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = strings.liveRideWatchOnlyBadge,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FilledTonalButton(
                onClick = onWatch,
                modifier = Modifier.heightIn(min = 40.dp),
            ) {
                Text(strings.liveRideWatchAction)
            }
        }
    }
}

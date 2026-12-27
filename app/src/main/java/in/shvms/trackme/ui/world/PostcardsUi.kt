package `in`.shvms.trackme.ui.world

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.ui.localization.AppStrings
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val PostcardInk = Color(0xFF10293D)
private val PostcardGlow = Color(0xFF68EAF1)
private val PostcardGold = Color(0xFFEAB308)

/**
 * TASK-458 / SCOPE_1.9.8 §16: 3-column postcard album shown inside the level sheet when
 * `rx_home_world` is enabled. Locked tiles intentionally omit checkpoint names.
 */
@Composable
internal fun PostcardAlbumSection(
    states: List<PostcardState>,
    strings: AppStrings,
    store: PostcardStore,
    refreshVersion: Int,
    formatMinutesToGo: (Int) -> String = { "$it min" },
    onSelect: (PostcardState) -> Unit,
    modifier: Modifier = Modifier,
) {
    val locale = remember(Locale.getDefault()) { Locale.getDefault() }
    Column(modifier.fillMaxWidth()) {
        val unlockedCount = states.count { it.unlocked }
        Row(
            Modifier.fillMaxWidth().padding(bottom = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                strings.postcardsTitle,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                "$unlockedCount / ${states.size}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            strings.postcardsAlbumSub,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 10.dp),
        )

        val rows = remember(states) { states.chunked(3) }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            rows.forEach { rowItems ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    rowItems.forEach { item ->
                        PostcardTile(
                            state = item,
                            total = states.size,
                            strings = strings,
                            store = store,
                            locale = locale,
                            refreshVersion = refreshVersion,
                            formatMinutesToGo = formatMinutesToGo,
                            onClick = { onSelect(item) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    repeat(3 - rowItems.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun PostcardTile(
    state: PostcardState,
    total: Int,
    strings: AppStrings,
    store: PostcardStore,
    locale: Locale,
    refreshVersion: Int,
    formatMinutesToGo: (Int) -> String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    if (state.unlocked) {
        val appContext = LocalContext.current.applicationContext
        val name = Postcards.checkpointName(state.id, strings)
        val countLabel = Postcards.countLabel(state, total, strings, locale)
        val image by produceState<Bitmap?>(null, state.id, refreshVersion) {
            value = withContext(Dispatchers.IO) {
                store.loadCachedBitmap(state.id) ?: store.loadBundledCheckpointBitmap(appContext, state.id)
            }
        }
        Box(
            modifier = modifier
                .aspectRatio(0.8f)
                .clip(shape)
                .background(PostcardInk)
                .border(
                    width = if (!state.seen) 1.5.dp else 1.dp,
                    color = if (!state.seen) PostcardGold else MaterialTheme.colorScheme.outlineVariant,
                    shape = shape,
                )
                .clickable(onClick = onClick)
                .semantics(mergeDescendants = true) {
                    contentDescription = if (!state.seen) {
                        "$name, $countLabel, ${strings.postcardNew}"
                    } else {
                        "$name, $countLabel"
                    }
                },
        ) {
            val bmp = image
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, PostcardInk.copy(alpha = 0.88f)),
                        ),
                    )
                    .padding(horizontal = 6.dp, vertical = 6.dp),
            ) {
                Text(
                    name,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!state.seen) {
                // Board (`#artboard-Postcards`, Product 12:08): "New" tag replaces gold dot on tiles.
                Surface(
                    shape = CircleShape,
                    color = PostcardGold,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp),
                ) {
                    Text(
                        text = strings.postcardsNewTag,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = PostcardInk,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
    } else {
        val lockedDesc = Postcards.lockedA11yLabel(state, strings, locale)
        Box(
            modifier = modifier
                .aspectRatio(0.8f)
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .border(
                    width = if (state.isNext) 1.5.dp else 1.dp,
                    color = if (state.isNext) PostcardGlow else MaterialTheme.colorScheme.outlineVariant,
                    shape = shape,
                )
                .semantics(mergeDescendants = true) { contentDescription = lockedDesc },
            contentAlignment = Alignment.Center,
        ) {
            if (state.isNext) {
                CircularProgressIndicator(
                    progress = { state.progressToNext },
                    modifier = Modifier.size(48.dp),
                    color = PostcardGlow,
                    trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                    strokeWidth = 3.dp,
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    Icons.Default.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "${state.index + 1}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (state.isNext) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        formatMinutesToGo(state.minutesToGo),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
        }
    }
}

/**
 * Full-screen viewer for an unlocked postcard with Share (UTM link) and Close actions.
 * Emits `postcard_viewed` on open and `postcard_shared` on share with only `checkpoint_index`.
 */
@Composable
internal fun PostcardDetailDialog(
    state: PostcardState,
    total: Int,
    strings: AppStrings,
    store: PostcardStore,
    passedPersona: RidePersona? = null,
    showPassedLine: Boolean = false,
    onSeenMarked: () -> Unit = {},
    onSeeAll: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val locale = remember(Locale.getDefault()) { Locale.getDefault() }
    val name = Postcards.checkpointName(state.id, strings)
    val line = Postcards.postcardLine(state.id, strings)
    val countText = Postcards.countLabel(state, total, strings, locale)
    val maxLineCount = if (LocalDensity.current.fontScale >= 1.3f) 3 else 2
    val cardDescription = listOfNotNull(name, line.takeIf { it.isNotBlank() }, countText).joinToString(", ")

    LaunchedEffect(state.id) {
        worldEvent("postcard_viewed", "checkpoint_index" to state.index)
        if (!state.seen) {
            store.markSeen(state.id)
            onSeenMarked()
        }
    }

    val framedBitmap by produceState<Bitmap?>(null, state.id, state.unlockDateMillis, name, line, countText, maxLineCount) {
        val appContext = context.applicationContext
        value = withContext(Dispatchers.IO) {
            val photo = store.loadCachedBitmap(state.id) ?: store.loadBundledCheckpointBitmap(appContext, state.id)
            Postcards.renderFramedBitmap(
                photo = photo,
                title = name,
                countText = countText,
                unlockDateMillis = state.unlockDateMillis,
                locale = locale,
                line = line,
                maxLineCount = maxLineCount,
            )
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = PostcardInk,
            contentColor = Color.White,
        ) {
            Column(
                modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                if (showPassedLine) {
                    Surface(
                        shape = CircleShape,
                        color = PostcardGold.copy(alpha = 0.16f),
                        modifier = Modifier.padding(bottom = 12.dp),
                    ) {
                        Text(
                            text = strings.postcardNew,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = PostcardGold,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        )
                    }
                }
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    val bmp = framedBitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = cardDescription,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp)),
                        )
                    } else {
                        CircularProgressIndicator(color = PostcardGlow)
                    }
                }
                if (showPassedLine && passedPersona != null) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        Postcards.passedText(passedPersona, name, strings, locale),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                    )
                }
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                    ) {
                        Text(strings.close)
                    }
                    Button(
                        onClick = {
                            val bmp = framedBitmap ?: return@Button
                            scope.launch {
                                val intent = withContext(Dispatchers.IO) {
                                    store.sharePostcardIntent(context, state, bmp, strings.postcardShare)
                                }
                                worldEvent("postcard_shared", "checkpoint_index" to state.index)
                                runCatching { context.startActivity(intent) }
                            }
                        },
                        enabled = framedBitmap != null,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = PostcardGlow,
                            contentColor = PostcardInk,
                        ),
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(strings.postcardShare, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.height(8.dp))
                androidx.compose.material3.TextButton(
                    onClick = { (onSeeAll ?: onDismiss)() },
                ) {
                    Text(
                        text = strings.postcardsSeeAll,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = PostcardGlow,
                    )
                }
                Text(
                    text = strings.postcardsPrivacy,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.6f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

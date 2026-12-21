package `in`.shvms.trackme.ui.gamification

import android.provider.Settings
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import `in`.shvms.trackme.R
import `in`.shvms.trackme.theme.Navy900

private val trailStageArt = listOf(
    R.drawable.progress_trail_starter_town,
    R.drawable.progress_trail_moving_river_bridge,
    R.drawable.progress_trail_regular_hills,
    R.drawable.progress_trail_explorer_mountains,
    R.drawable.progress_trail_enduring_desert,
    R.drawable.progress_trail_pathfinder_harbour,
)

@Composable
internal fun GamificationLandscape(
    currentLevel: Int,
    inspectedLevel: Int,
    dark: Boolean,
    modifier: Modifier = Modifier,
) {
    val pager = rememberPagerState(initialPage = currentLevel) { trailStageArt.size }
    LaunchedEffect(currentLevel, inspectedLevel) {
        if (inspectedLevel >= 0) pager.scrollToPage(inspectedLevel)
    }
    val futureTint = remember {
        ColorFilter.colorMatrix(ColorMatrix().apply {
            setToSaturation(0.35f)
            timesAssign(ColorMatrix().apply { setToScale(0.7f, 0.7f, 0.7f, 1f) })
        })
    }
    Box(
        modifier.clip(RoundedCornerShape(16.dp)).background(if (dark) Navy900 else Color(0xFFF8FAFC))
    ) {
        TrailCloud(dark, Modifier.align(Alignment.TopCenter).offset(y = 20.dp))
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxSize().semantics { hideFromAccessibility() },
        ) { stage ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                Image(
                    painter = painterResource(trailStageArt[stage]),
                    contentDescription = null,
                    modifier = Modifier.fillMaxWidth(),
                    alignment = Alignment.BottomCenter,
                    contentScale = ContentScale.FillWidth,
                    colorFilter = if (stage > currentLevel) futureTint else null,
                )
            }
        }
    }
}

@Composable
private fun TrailCloud(dark: Boolean, modifier: Modifier) {
    val resolver = LocalContext.current.contentResolver
    val animationsEnabled = remember(resolver) {
        Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
    }
    val drift = if (animationsEnabled) {
        val transition = rememberInfiniteTransition(label = "trailCloud")
        val offset by transition.animateFloat(
            initialValue = -7f,
            targetValue = 7f,
            animationSpec = infiniteRepeatable(tween(6_000), RepeatMode.Reverse),
            label = "trailCloudDrift",
        )
        offset
    } else 0f
    val color = if (dark) Color(0xFF94A3B8).copy(alpha = 0.23f) else Color(0xFFE2E8F0)
    Box(modifier.offset(x = drift.dp).size(width = 52.dp, height = 18.dp)) {
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(10.dp).background(color, RoundedCornerShape(10.dp)))
        Box(Modifier.align(Alignment.TopCenter).size(width = 29.dp, height = 13.dp).background(color, RoundedCornerShape(12.dp)))
    }
}

package `in`.shvms.trackme.ui.achievements

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import `in`.shvms.trackme.domain.achievements.RunWalkRecords
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.ui.localization.AppStrings
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** "Run / Walk", from the existing persona names, so it needs no new translation. */
internal fun runWalkTitle(strings: AppStrings): String = "${strings.personaRun} / ${strings.personaWalk}"

/**
 * TASK-422: My Progress → Run / Walk. Each persona's awards, the current record labelled, each one
 * opening the activity that earned it. [sections] is null while loading.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RunWalkRecordsScreen(
    sections: List<RunWalkRecords.Section>?,
    strings: AppStrings,
    imperial: Boolean,
    onOpenRide: (Long) -> Unit,
    onNavigateBack: () -> Unit,
) {
    val locale = Locale.getDefault()
    val dateFormat = remember(locale) { DateFormat.getDateInstance(DateFormat.MEDIUM, locale) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(runWalkTitle(strings)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            sections.orEmpty().forEach { section ->
                item(key = "persona-${section.persona}") {
                    Text(
                        text = if (section.persona == RidePersona.RUN) strings.personaRun else strings.personaWalk,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = 8.dp).semantics { heading() },
                    )
                }
                items(section.entries, key = { "${it.rideId}-${it.award.type}" }) { entry ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button) { onOpenRide(entry.rideId) },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    ) {
                        Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                            AwardRow(
                                awardLine(entry.award, strings, imperial, locale) { dateFormat.format(Date(it)) },
                                lead = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

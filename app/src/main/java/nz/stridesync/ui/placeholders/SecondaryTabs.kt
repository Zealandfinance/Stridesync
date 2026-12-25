package nz.stridesync.ui.placeholders

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nz.stridesync.AppContainer
import nz.stridesync.core.database.entity.RaceEventEntity
import nz.stridesync.ui.components.StrideSyncCard
import nz.stridesync.ui.components.StrideSyncPill
import nz.stridesync.ui.theme.StrideSyncDimens
import nz.stridesync.ui.theme.StrideSyncTheme
import nz.stridesync.ui.theme.tnum

@Composable
fun InsightsPlaceholderScreen(
    container: AppContainer,
    onOpenRecordsAndTests: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = StrideSyncTheme.colors
    val loadSeries by container.database.wellnessAndLoadDao().observeAllLoadSeries()
        .collectAsStateWithLifecycle(initialValue = emptyList())

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background),
        contentPadding = PaddingValues(StrideSyncDimens.screenHorizontalPadding),
        verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.sectionSpacing),
    ) {
        item {
            StrideSyncCard {
                StrideSyncPill(text = "Insights Module", accentColor = colors.enginePrimary)
                Text("Dual Load & Physiology Charts", style = MaterialTheme.typography.headlineMedium, color = colors.textPrimary)
                Text(
                    text = "Vico 3.4.0 Dual Engine vs Chassis CTL/TSB, 3-Bucket Load Focus bullet rails, Aerobic Efficiency & Decoupling, and Q1–Q4 Biomechanical Fatigue heatmap will live here.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
                Text(
                    text = "Tracked daily load series rows: ${loadSeries.size}",
                    style = MaterialTheme.typography.labelLarge.tnum(),
                    color = colors.enginePrimary,
                )
            }
        }
        item {
            StrideSyncCard(onClick = onOpenRecordsAndTests) {
                Text("Personal Bests & Fitness Tests", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Text(
                    text = "Review lifetime/distance PBs, pending GPS candidates, Bronco, 20m Beep, Cooper 12-min, and 30-min LTHR tests.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
            }
        }
    }
}

@Composable
fun PlanPlaceholderScreen(
    container: AppContainer,
    onOpenWorkoutDetail: (String) -> Unit,
    onOpenRaceDetail: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = StrideSyncTheme.colors
    val activePlan by container.database.planningAndEventsDao().observeActiveTrainingPlan()
        .collectAsStateWithLifecycle(initialValue = null)
    val races by container.database.planningAndEventsDao().observeUpcomingRaceEvents()
        .collectAsStateWithLifecycle(initialValue = emptyList())

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background),
        contentPadding = PaddingValues(StrideSyncDimens.screenHorizontalPadding),
        verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.sectionSpacing),
    ) {
        item {
            StrideSyncCard {
                StrideSyncPill(text = "Plan & Taper Timeline", accentColor = colors.statusReady)
                Text(
                    text = activePlan?.let { "Active Method: ${it.methodId}" } ?: "Training Plan",
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.textPrimary,
                )
                Text(
                    text = "Visual Race Timeline, exponential PRIMARY_A taper bands, SECONDARY_B BIG_WK/MINI_TAPER, and Smart Queue editor will live here.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
                activePlan?.let { plan ->
                    Text(
                        text = "${plan.startLocalDate} -> ${plan.endLocalDate} (${plan.microcycleLengthDays}-day cycle)",
                        style = MaterialTheme.typography.labelLarge.tnum(),
                        color = colors.enginePrimary,
                    )
                }
            }
        }

        if (races.isNotEmpty()) {
            item {
                StrideSyncCard {
                    Text("Upcoming Events", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                    races.forEach { race ->
                        Button(
                            onClick = { onOpenRaceDetail(race.id) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = StrideSyncDimens.minTouchTarget),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.surfaceElevated,
                                contentColor = colors.textPrimary,
                            ),
                        ) {
                            Text("${race.name} · ${race.eventDateLocal} (${race.priority})")
                        }
                    }
                }
            }
        } else {
            item {
                StrideSyncCard {
                    Text("No upcoming races", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                    Text(
                        text = "General Fitness base progression active.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                    activePlan?.let { plan ->
                        Button(
                            onClick = { onOpenWorkoutDetail("${plan.id}-d1") },
                            modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.enginePrimary,
                                contentColor = colors.onSolidAccent(),
                            ),
                        ) { Text("Inspect Next Workout") }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RaceEventDetailScreen(
    eventId: String,
    container: AppContainer,
    onBack: () -> Unit,
    onEditRace: (String) -> Unit = {},
) {
    val colors = StrideSyncTheme.colors
    val event by produceState<RaceEventEntity?>(initialValue = null, eventId) {
        value = container.database.planningAndEventsDao().getRaceEventById(eventId)
    }

    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text("Race Event") },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.defaultMinSize(48.dp, 48.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                windowInsets = WindowInsets(0, 0, 0, 0),
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.surface),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(StrideSyncDimens.screenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.sectionSpacing),
        ) {
            StrideSyncCard {
                if (event == null) {
                    Text("Event ID: $eventId", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                    Text("Event not found in local race calendar.", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                } else {
                    val e = event!!
                    StrideSyncPill(text = e.priority, accentColor = colors.statusReady)
                    Text(e.name, style = MaterialTheme.typography.headlineMedium, color = colors.textPrimary)
                    Text(
                        text = "${e.eventDateLocal} · ${e.distanceM / 1000.0} km · ${e.sportKey}",
                        style = MaterialTheme.typography.bodyMedium.tnum(),
                        color = colors.textSecondary,
                    )
                    Text(
                        text = "Taper: ${e.taperDaysOverride ?: e.taperDaysComputed}d · Recovery: ${e.recoveryDaysOverride ?: e.recoveryDaysComputed}d",
                        style = MaterialTheme.typography.labelLarge.tnum(),
                        color = colors.enginePrimary,
                    )
                    Button(
                        onClick = { onEditRace(e.id) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = StrideSyncDimens.minTouchTarget),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.enginePrimary,
                            contentColor = colors.onSolidAccent(),
                        ),
                    ) { Text("Edit Race & Taper") }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GenericStubDetailScreen(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.defaultMinSize(48.dp, 48.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                windowInsets = WindowInsets(0, 0, 0, 0),
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.surface),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(StrideSyncDimens.screenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.sectionSpacing),
        ) {
            StrideSyncCard {
                Text(title, style = MaterialTheme.typography.titleLarge, color = colors.textPrimary)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
            }
        }
    }
}

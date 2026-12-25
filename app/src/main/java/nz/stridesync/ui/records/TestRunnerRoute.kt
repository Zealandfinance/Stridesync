package nz.stridesync.ui.records

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioManager
import android.media.ToneGenerator
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import nz.stridesync.core.database.UnitSystem
import nz.stridesync.engine.tests.BroncoResult
import nz.stridesync.engine.tests.FitnessTestType
import nz.stridesync.engine.tests.FitnessTestsCalculator
import nz.stridesync.ui.components.StrideSyncCard
import nz.stridesync.ui.components.StrideSyncPill
import nz.stridesync.ui.theme.StrideSyncDimens
import nz.stridesync.ui.theme.StrideSyncTheme
import nz.stridesync.ui.theme.tnum
import nz.stridesync.ui.util.UnitFormatter
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt

private enum class RunnerStage {
    READY,
    COUNTDOWN,
    RUNNING,
    COMPLETED,
    SAVED,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TestRunnerScreen(
    testTypeRaw: String,
    viewModel: RecordsAndTestsViewModel,
    onBack: () -> Unit,
) {
    val testType = remember(testTypeRaw) {
        runCatching { FitnessTestType.valueOf(testTypeRaw) }.getOrDefault(FitnessTestType.BRONCO)
    }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = StrideSyncTheme.colors
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val snackbarHostState = remember { SnackbarHostState() }

    // Screen-awake FLAG_KEEP_SCREEN_ON throughout live test runner session
    DisposableEffect(activity) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    var muted by remember { mutableStateOf(false) }
    val audioPlayer = remember { LocalTestAudioPlayer() }
    DisposableEffect(Unit) {
        onDispose { audioPlayer.release() }
    }

    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = when (testType) {
                            FitnessTestType.BRONCO -> "Bronco 15-Tap Timer"
                            FitnessTestType.BEEP_20M -> "20 m Beep Test Audio"
                            else -> "Live Test Console"
                        },
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.defaultMinSize(48.dp, 48.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { muted = !muted },
                        modifier = Modifier.defaultMinSize(48.dp, 48.dp),
                    ) {
                        Icon(
                            imageVector = if (muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                            contentDescription = if (muted) "Unmute local audio" else "Mute local audio",
                            tint = if (muted) colors.textMuted else colors.enginePrimary,
                        )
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
                .verticalScroll(rememberScrollState())
                .padding(StrideSyncDimens.screenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(StrideSyncDimens.sectionSpacing),
        ) {
            when (testType) {
                FitnessTestType.BEEP_20M -> {
                    BeepTestConsole(
                        unitSystem = state.unitSystem,
                        muted = muted,
                        audioPlayer = audioPlayer,
                        onSaveResult = { lvl, sh, avgHr ->
                            viewModel.saveScoredFitnessTest(
                                testType = FitnessTestType.BEEP_20M,
                                performedDate = LocalDate.now().toString(),
                                finishTimeS = null,
                                distanceM = null,
                                beepLevel = lvl,
                                beepShuttle = sh,
                                avgHrBpm = avgHr,
                                surface = "TURF",
                                notes = "Local audio console",
                            )
                        },
                        onDone = onBack,
                    )
                }

                else -> {
                    val priorBestBronco = remember(state.allTestResults) {
                        state.allTestResults
                            .filter { it.testType == FitnessTestType.BRONCO.name && it.finishTimeS != null }
                            .minOfOrNull { it.finishTimeS!! }
                    }
                    Bronco15TapConsole(
                        priorBestSeconds = priorBestBronco,
                        unitSystem = state.unitSystem,
                        muted = muted,
                        audioPlayer = audioPlayer,
                        onSaveResult = { totalSec, splitsJson ->
                            viewModel.saveScoredFitnessTest(
                                testType = FitnessTestType.BRONCO,
                                performedDate = LocalDate.now().toString(),
                                finishTimeS = totalSec,
                                distanceM = FitnessTestsCalculator.BRONCO_DISTANCE_M,
                                beepLevel = null,
                                beepShuttle = null,
                                avgHrBpm = null,
                                surface = "TURF",
                                notes = "15-tap live timer",
                                splitsJson = splitsJson,
                            )
                        },
                        onDone = onBack,
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun Bronco15TapConsole(
    priorBestSeconds: Double?,
    unitSystem: UnitSystem,
    muted: Boolean,
    audioPlayer: LocalTestAudioPlayer,
    onSaveResult: (totalSeconds: Double, splitsJson: String) -> Unit,
    onDone: () -> Unit,
) {
    val colors = StrideSyncTheme.colors

    var stage by remember { mutableStateOf(RunnerStage.READY) }
    var countdownValue by remember { mutableIntStateOf(3) }
    var startEpochMs by remember { mutableLongStateOf(0L) }
    var elapsedMs by remember { mutableLongStateOf(0L) }
    val splitTimesSec = remember { mutableStateListOf<Double>() }
    var evaluated by remember { mutableStateOf<BroncoResult?>(null) }

    val totalTapsRequired = 15
    val currentTap = splitTimesSec.size
    val currentRound = ((currentTap / 3) + 1).coerceAtMost(5)
    val currentShuttleIndex = (currentTap % 3) + 1
    val shuttleLegLabel = when (currentShuttleIndex) {
        1 -> "0 -> 20 -> 0 m (40 m)"
        2 -> "0 -> 40 -> 0 m (80 m)"
        else -> "0 -> 60 -> 0 m (120 m)"
    }

    LaunchedEffect(stage) {
        if (stage == RunnerStage.COUNTDOWN) {
            for (c in 3 downTo 1) {
                countdownValue = c
                if (!muted) audioPlayer.playCountdownTick()
                delay(700L)
                if (stage != RunnerStage.COUNTDOWN) return@LaunchedEffect
            }
            if (!muted) audioPlayer.playGoBeep()
            startEpochMs = System.currentTimeMillis()
            elapsedMs = 0L
            stage = RunnerStage.RUNNING
        } else if (stage == RunnerStage.RUNNING) {
            while (stage == RunnerStage.RUNNING) {
                elapsedMs = (System.currentTimeMillis() - startEpochMs).coerceAtLeast(0L)
                delay(50L)
            }
        }
    }

    fun recordLapTap() {
        if (stage != RunnerStage.RUNNING) return
        val nowMs = (System.currentTimeMillis() - startEpochMs).coerceAtLeast(100L)
        val nowSec = nowMs / 1000.0
        splitTimesSec += nowSec
        elapsedMs = nowMs

        if (splitTimesSec.size >= totalTapsRequired) {
            if (!muted) audioPlayer.playCompleteBeep()
            evaluated = FitnessTestsCalculator.evaluateBronco(
                finishTimeSeconds = nowSec,
                priorFinishTimeSeconds = priorBestSeconds,
            )
            stage = RunnerStage.COMPLETED
        } else {
            if (!muted) {
                if (splitTimesSec.size % 3 == 0) audioPlayer.playLevelUpBeep()
                else audioPlayer.playShuttleBeep()
            }
        }
    }

    val targetTotalSeconds = priorBestSeconds ?: 300.0
    val elapsedSec = elapsedMs / 1000.0
    val exactCompletedDistM = (0 until currentTap).sumOf { tapIdx ->
        when (tapIdx % 3) {
            0 -> 40.0
            1 -> 80.0
            else -> 120.0
        }
    }
    val expectedElapsedAtTap = targetTotalSeconds * (exactCompletedDistM / FitnessTestsCalculator.BRONCO_DISTANCE_M)
    val lastSplitSec = splitTimesSec.lastOrNull() ?: elapsedSec
    val pbPaceDeltaSec = lastSplitSec - expectedElapsedAtTap

    StrideSyncCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StrideSyncPill(
                text = "Screen Awake · 0-20-40-60 m",
                accentColor = colors.statusReady,
            )
            Text(
                text = "PB Target: ${UnitFormatter.formatDuration(targetTotalSeconds.roundToInt())}",
                style = MaterialTheme.typography.labelMedium.tnum(),
                color = colors.textSecondary,
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (stage == RunnerStage.COUNTDOWN) {
                    Text(
                        text = "$countdownValue",
                        style = MaterialTheme.typography.displayLarge.tnum(),
                        fontWeight = FontWeight.Bold,
                        color = colors.statusCaution,
                    )
                    Text("Get set at 0 m cone", style = MaterialTheme.typography.titleMedium, color = colors.textSecondary)
                } else {
                    Text(
                        text = formatElapsedTenths(elapsedMs),
                        style = MaterialTheme.typography.displayLarge.tnum(),
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = if (stage == RunnerStage.COMPLETED || stage == RunnerStage.SAVED) {
                            "15 / 15 Taps · 1,200 m Complete"
                        } else {
                            "Round $currentRound / 5 · $shuttleLegLabel"
                        },
                        style = MaterialTheme.typography.titleSmall.tnum(),
                        color = colors.enginePrimary,
                    )
                }
            }
        }

        // PB Pacing Bar
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val progress = (currentTap.toFloat() / totalTapsRequired.toFloat()).coerceIn(0f, 1f)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("PB Pacing Bar", style = MaterialTheme.typography.labelSmall, color = colors.textMuted)
                val deltaText = if (currentTap == 0) "Tap 1..15 at 0 m line" else {
                    String.format(Locale.US, "%+.1fs vs PB pace", pbPaceDeltaSec)
                }
                Text(
                    text = deltaText,
                    style = MaterialTheme.typography.labelSmall.tnum(),
                    color = if (pbPaceDeltaSec <= 0.0) colors.statusReady else colors.chassisSecondary,
                )
            }
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(RoundedCornerShape(5.dp)),
                color = if (pbPaceDeltaSec <= 0.0) colors.statusReady else colors.chassisSecondary,
                trackColor = colors.surfaceElevated,
            )
        }

        // Primary daylight-friendly Controls (>= 72 dp height)
        when (stage) {
            RunnerStage.READY -> {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { stage = RunnerStage.COUNTDOWN },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 76.dp)
                            .testTag("bronco_start_btn"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.statusReady,
                            contentColor = colors.onSolidAccent(),
                        ),
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Start (3-2-1)", style = MaterialTheme.typography.titleMedium)
                    }
                    OutlinedButton(
                        onClick = {
                            if (!muted) audioPlayer.playGoBeep()
                            startEpochMs = System.currentTimeMillis()
                            elapsedMs = 0L
                            stage = RunnerStage.RUNNING
                        },
                        modifier = Modifier.heightIn(min = 76.dp),
                    ) { Text("Instant Go") }
                }
            }

            RunnerStage.COUNTDOWN -> {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            if (!muted) audioPlayer.playGoBeep()
                            startEpochMs = System.currentTimeMillis()
                            elapsedMs = 0L
                            stage = RunnerStage.RUNNING
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 76.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.enginePrimary,
                            contentColor = colors.onSolidAccent(),
                        ),
                    ) { Text("Skip Countdown & Go") }
                    OutlinedButton(
                        onClick = { stage = RunnerStage.READY },
                        modifier = Modifier.heightIn(min = 76.dp),
                    ) { Text("Cancel") }
                }
            }

            RunnerStage.RUNNING -> {
                Button(
                    onClick = { recordLapTap() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 96.dp)
                        .testTag("bronco_lap_btn"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.enginePrimary,
                        contentColor = colors.onSolidAccent(),
                    ),
                ) {
                    Icon(Icons.Rounded.Flag, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "LAP (${currentTap + 1} / 15)",
                        style = MaterialTheme.typography.headlineSmall.tnum(),
                    )
                }

                OutlinedButton(
                    onClick = {
                        splitTimesSec.clear()
                        elapsedMs = 0L
                        evaluated = null
                        stage = RunnerStage.READY
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = StrideSyncDimens.minTouchTarget),
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Reset Timer")
                }
            }

            RunnerStage.COMPLETED, RunnerStage.SAVED -> {
                val res = evaluated
                if (res != null) {
                    Surface(
                        shape = RoundedCornerShape(StrideSyncDimens.chipRadius),
                        color = colors.surfaceElevated,
                        border = BorderStroke(1.2.dp, colors.enginePrimary),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "Finish: ${UnitFormatter.formatDuration(res.finishTimeSeconds.roundToInt())} (${String.format(Locale.US, "%.1f s", res.finishTimeSeconds)})",
                                style = MaterialTheme.typography.titleMedium.tnum(),
                                color = colors.textPrimary,
                            )
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "Turn-adjusted speed: %.2f m/s (%s) · Chassis %.2fx",
                                    res.turnAdjustedSpeedMps,
                                    UnitFormatter.formatPace(res.turnAdjustedPaceSecPerKm, unitSystem),
                                    res.chassisTurnMultiplier,
                                ),
                                style = MaterialTheme.typography.bodyMedium.tnum(),
                                color = colors.enginePrimary,
                            )
                            if (res.noiseFlag == 1) {
                                StrideSyncPill(text = "Noise Flag (< 2.4% vs prior)", accentColor = colors.statusCaution)
                            }
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = {
                            splitTimesSec.clear()
                            elapsedMs = 0L
                            evaluated = null
                            stage = RunnerStage.READY
                        },
                        modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                    ) { Text("Redo") }

                    if (stage == RunnerStage.COMPLETED) {
                        Button(
                            onClick = {
                                val resVal = evaluated ?: return@Button
                                val roundSplits = computeBroncoRoundDurations(splitTimesSec)
                                val json = """{"taps":[${splitTimesSec.joinToString(",") { String.format(Locale.US, "%.2f", it) }}],"rounds":[${roundSplits.joinToString(",") { String.format(Locale.US, "%.2f", it) }}]}"""
                                onSaveResult(resVal.finishTimeSeconds, json)
                                stage = RunnerStage.SAVED
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 56.dp)
                                .testTag("bronco_save_btn"),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.statusReady,
                                contentColor = colors.onSolidAccent(),
                            ),
                        ) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Save Bronco Result")
                        }
                    } else {
                        Button(
                            onClick = onDone,
                            modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.enginePrimary,
                                contentColor = colors.onSolidAccent(),
                            ),
                        ) { Text("Done") }
                    }
                }
            }
        }
    }

    // Round 1..5 Fade Comparison
    val roundDurations = computeBroncoRoundDurations(splitTimesSec)
    StrideSyncCard {
        Text("Round 1–5 Fade Comparison", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
        val r1 = roundDurations.firstOrNull()
        val maxRoundSec = (roundDurations.maxOrNull() ?: 60.0).coerceAtLeast(1.0)
        for (roundIdx in 1..5) {
            val dur = roundDurations.getOrNull(roundIdx - 1)
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 28.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "R$roundIdx",
                    style = MaterialTheme.typography.labelLarge.tnum(),
                    color = colors.textPrimary,
                    modifier = Modifier.width(28.dp),
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(14.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(colors.surfaceElevated),
                ) {
                    if (dur != null) {
                        val frac = (dur / maxRoundSec).toFloat().coerceIn(0.15f, 1f)
                        val fadeRatio = if (r1 != null && r1 > 0.0) (dur - r1) / r1 else 0.0
                        val barColor = if (fadeRatio > 0.06) colors.chassisSecondary else colors.enginePrimary
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(frac)
                                .fillMaxHeight()
                                .background(barColor),
                        )
                    }
                }
                val label = if (dur == null) "--" else {
                    val deltaStr = if (roundIdx > 1 && r1 != null) {
                        String.format(Locale.US, " (%+.1fs)", dur - r1)
                    } else ""
                    String.format(Locale.US, "%.1fs%s", dur, deltaStr)
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium.tnum(),
                    color = colors.textSecondary,
                    modifier = Modifier.width(108.dp),
                )
            }
        }
    }
}

@Composable
private fun BeepTestConsole(
    unitSystem: UnitSystem,
    muted: Boolean,
    audioPlayer: LocalTestAudioPlayer,
    onSaveResult: (level: Int, shuttle: Int, avgHr: Double?) -> Unit,
    onDone: () -> Unit,
) {
    val colors = StrideSyncTheme.colors
    val schedule = FitnessTestsCalculator.BEEP_20M_SCHEDULE

    var stage by remember { mutableStateOf(RunnerStage.READY) }
    var countdownValue by remember { mutableIntStateOf(3) }
    var levelIdx by remember { mutableIntStateOf(0) } // 0-based into schedule (Level 1..21)
    var shuttleInLevel by remember { mutableIntStateOf(1) } // 1..shuttlesInLevel
    var misses by remember { mutableIntStateOf(0) }
    var shuttleProgress by remember { mutableDoubleStateOf(0.0) }

    val currentStage = schedule[levelIdx]
    val eval = remember(levelIdx, shuttleInLevel) {
        FitnessTestsCalculator.evaluateBeep20m(currentStage.level, shuttleInLevel)
    }

    LaunchedEffect(stage) {
        if (stage == RunnerStage.COUNTDOWN) {
            for (c in 3 downTo 1) {
                countdownValue = c
                if (!muted) audioPlayer.playCountdownTick()
                delay(700L)
                if (stage != RunnerStage.COUNTDOWN) return@LaunchedEffect
            }
            if (!muted) audioPlayer.playGoBeep()
            stage = RunnerStage.RUNNING
        } else if (stage == RunnerStage.RUNNING) {
            while (stage == RunnerStage.RUNNING) {
                val st = schedule[levelIdx]
                val shuttleDurationMs = ((20.0 / (st.speedKmh / 3.6)) * 1000.0).toLong().coerceAtLeast(1000L)
                val stepMs = 50L
                var elapsed = 0L
                while (elapsed < shuttleDurationMs && stage == RunnerStage.RUNNING) {
                    shuttleProgress = (elapsed.toDouble() / shuttleDurationMs.toDouble()).coerceIn(0.0, 1.0)
                    delay(stepMs)
                    elapsed += stepMs
                }
                if (stage != RunnerStage.RUNNING) break
                if (shuttleInLevel < st.shuttlesInLevel) {
                    shuttleInLevel += 1
                    if (!muted) audioPlayer.playShuttleBeep()
                } else if (levelIdx < schedule.lastIndex) {
                    levelIdx += 1
                    shuttleInLevel = 1
                    if (!muted) audioPlayer.playLevelUpBeep()
                } else {
                    if (!muted) audioPlayer.playCompleteBeep()
                    stage = RunnerStage.COMPLETED
                }
            }
        }
    }

    StrideSyncCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StrideSyncPill(text = "Local Audio · Zero Network", accentColor = colors.statusReady)
            StrideSyncPill(
                text = "Misses: $misses / 2",
                accentColor = when (misses) {
                    0 -> colors.textSecondary
                    1 -> colors.statusCaution
                    else -> colors.statusAlert
                },
            )
        }

        if (stage == RunnerStage.COUNTDOWN) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "$countdownValue",
                        style = MaterialTheme.typography.displayLarge.tnum(),
                        fontWeight = FontWeight.Bold,
                        color = colors.statusCaution,
                    )
                    Text("Line up at Cone A (20 m shuttle)", style = MaterialTheme.typography.titleMedium, color = colors.textSecondary)
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                BeepMetricTile("LEVEL", "${eval.level}", colors.enginePrimary)
                BeepMetricTile("SHUTTLE", "${eval.shuttle}/${currentStage.shuttlesInLevel}", colors.textPrimary)
                BeepMetricTile("SPEED", String.format(Locale.US, "%.1f km/h", eval.speedKmh), colors.chassisSecondary)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                BeepMetricTile("DISTANCE", UnitFormatter.formatDistance(eval.totalDistanceMeters.toDouble(), unitSystem), colors.statusReady)
                BeepMetricTile("VO2 EST", String.format(Locale.US, "%.1f", eval.roughVo2Max), colors.bucketHighAer)
            }

            LinearProgressIndicator(
                progress = { shuttleProgress.toFloat() },
                modifier = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)),
                color = colors.enginePrimary,
                trackColor = colors.surfaceElevated,
            )
        }

        when (stage) {
            RunnerStage.READY -> {
                Button(
                    onClick = {
                        levelIdx = 0
                        shuttleInLevel = 1
                        misses = 0
                        shuttleProgress = 0.0
                        stage = RunnerStage.COUNTDOWN
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 76.dp).testTag("beep_start_btn"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.statusReady,
                        contentColor = colors.onSolidAccent(),
                    ),
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Start 20 m Beep Test", style = MaterialTheme.typography.titleMedium)
                }
            }

            RunnerStage.COUNTDOWN -> {
                OutlinedButton(
                    onClick = { stage = RunnerStage.READY },
                    modifier = Modifier.fillMaxWidth().heightIn(min = StrideSyncDimens.minTouchTarget),
                ) { Text("Cancel Countdown") }
            }

            RunnerStage.RUNNING -> {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            misses += 1
                            if (misses >= 2) {
                                if (!muted) audioPlayer.playCompleteBeep()
                                stage = RunnerStage.COMPLETED
                            }
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 76.dp).testTag("beep_miss_btn"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (misses == 0) colors.statusCaution else colors.statusAlert,
                            contentColor = colors.onSolidAccent(),
                        ),
                    ) {
                        Icon(Icons.Rounded.Warning, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Miss ($misses/2)", style = MaterialTheme.typography.titleMedium.tnum())
                    }

                    OutlinedButton(
                        onClick = {
                            if (!muted) audioPlayer.playCompleteBeep()
                            stage = RunnerStage.COMPLETED
                        },
                        modifier = Modifier.heightIn(min = 76.dp),
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Stop")
                    }
                }
            }

            RunnerStage.COMPLETED -> {
                Text(
                    text = "Finished at Level ${eval.level}.${eval.shuttle} (${eval.totalDistanceMeters} m · VO2max ~${String.format(Locale.US, "%.1f", eval.roughVo2Max)})",
                    style = MaterialTheme.typography.titleSmall.tnum(),
                    color = colors.enginePrimary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = {
                            levelIdx = 0
                            shuttleInLevel = 1
                            misses = 0
                            shuttleProgress = 0.0
                            stage = RunnerStage.READY
                        },
                        modifier = Modifier.heightIn(min = StrideSyncDimens.minTouchTarget),
                    ) { Text("Reset") }

                    Button(
                        onClick = {
                            onSaveResult(eval.level, eval.shuttle, null)
                            stage = RunnerStage.SAVED
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 56.dp).testTag("beep_save_btn"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.statusReady,
                            contentColor = colors.onSolidAccent(),
                        ),
                    ) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Instant Save")
                    }
                }
            }

            RunnerStage.SAVED -> {
                StrideSyncPill(text = "Saved Level ${eval.level}.${eval.shuttle}", accentColor = colors.statusReady)
                Button(
                    onClick = onDone,
                    modifier = Modifier.fillMaxWidth().heightIn(min = StrideSyncDimens.minTouchTarget),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.enginePrimary,
                        contentColor = colors.onSolidAccent(),
                    ),
                ) { Text("Done") }
            }
        }
    }
}

@Composable
private fun BeepMetricTile(
    label: String,
    value: String,
    accent: androidx.compose.ui.graphics.Color,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = StrideSyncTheme.colors.textMuted)
        Text(value, style = MaterialTheme.typography.headlineSmall.tnum(), fontWeight = FontWeight.Bold, color = accent)
    }
}

internal fun computeBroncoRoundDurations(cumulativeSplits: List<Double>): List<Double> {
    if (cumulativeSplits.isEmpty()) return emptyList()
    val rounds = mutableListOf<Double>()
    var prevRoundEnd = 0.0
    var idx = 2
    while (idx < cumulativeSplits.size) {
        val endSec = cumulativeSplits[idx]
        rounds += (endSec - prevRoundEnd).coerceAtLeast(0.0)
        prevRoundEnd = endSec
        idx += 3
    }
    return rounds
}

private fun formatElapsedTenths(ms: Long): String {
    val totalTenths = (ms / 100L).coerceAtLeast(0L)
    val tenths = totalTenths % 10L
    val totalSec = totalTenths / 10L
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return String.format(Locale.US, "%02d:%02d.%d", mins, secs, tenths)
}

private class LocalTestAudioPlayer {
    private val generator: ToneGenerator? = runCatching {
        ToneGenerator(AudioManager.STREAM_MUSIC, 90)
    }.getOrNull()

    fun playCountdownTick() = play(ToneGenerator.TONE_PROP_BEEP, 120)
    fun playGoBeep() = play(ToneGenerator.TONE_PROP_BEEP2, 320)
    fun playShuttleBeep() = play(ToneGenerator.TONE_PROP_ACK, 180)
    fun playLevelUpBeep() = play(ToneGenerator.TONE_PROP_BEEP2, 360)
    fun playCompleteBeep() = play(ToneGenerator.TONE_PROP_PROMPT, 500)

    private fun play(toneType: Int, durationMs: Int) {
        runCatching { generator?.startTone(toneType, durationMs) }
    }

    fun release() {
        runCatching { generator?.release() }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

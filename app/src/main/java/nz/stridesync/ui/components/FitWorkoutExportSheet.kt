package nz.stridesync.ui.components

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import nz.stridesync.engine.coach.CanonicalWorkoutPlan
import nz.stridesync.engine.garmin.WorkoutPayloadMapper
import nz.stridesync.fit.FitWorkoutExporter
import nz.stridesync.sync.WorkoutPushCoordinator

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FitWorkoutExportSheet(
    plan: CanonicalWorkoutPlan,
    lthrBpm: Int?,
    maxHrBpm: Int?,
    portalConstantsVerified: Boolean = WorkoutPushCoordinator.isPortalConstantsVerified(),
    exporter: FitWorkoutExporter = FitWorkoutExporter(),
    onDismiss: () -> Unit,
    onExportLaunched: (String) -> Unit = {},
) {
    val context = LocalContext.current
    ModalBottomSheet(onDismissRequest = onDismiss) {
        FitWorkoutExportSheetContent(
            plan = plan,
            lthrBpm = lthrBpm,
            maxHrBpm = maxHrBpm,
            portalConstantsVerified = portalConstantsVerified,
            onShareFitClick = {
                launchFitShareSheet(
                    context = context,
                    exporter = exporter,
                    plan = plan,
                    lthrBpm = lthrBpm,
                    maxHrBpm = maxHrBpm,
                )
                onExportLaunched(FitWorkoutExporter.sanitizeFilename(plan.title) + ".fit")
            },
            onDismiss = onDismiss,
        )
    }
}

@Composable
fun FitWorkoutExportSheetContent(
    plan: CanonicalWorkoutPlan,
    lthrBpm: Int?,
    maxHrBpm: Int?,
    portalConstantsVerified: Boolean,
    onShareFitClick: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val flattenedSteps = WorkoutPayloadMapper.flattenToFitSteps(plan, lthrBpm, maxHrBpm)
    val fileName = "${FitWorkoutExporter.sanitizeFilename(plan.title)}.fit"

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "Export .FIT to Watch",
            style = MaterialTheme.typography.titleLarge,
        )
        Text(
            text = "${plan.title} • ${flattenedSteps.size} watch steps",
            style = MaterialTheme.typography.bodyMedium.merge(
                TextStyle(fontFeatureSettings = "tnum"),
            ),
        )

        if (!portalConstantsVerified) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = MaterialTheme.shapes.medium,
            ) {
                Text(
                    text = WorkoutPushCoordinator.UNVERIFIED_PORTAL_NOTICE,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }

        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = MaterialTheme.shapes.medium,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "USB Copy Guide (\\GARMIN\\NewFiles)",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = "1. Tap Share .FIT below to save $fileName to your phone or PC.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = "2. Connect your Garmin watch via USB and open the \\GARMIN\\NewFiles folder.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = "3. Copy $fileName into \\GARMIN\\NewFiles, safely eject, and select it under Training -> Workouts.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp),
            ) {
                Text("Close")
            }
            Button(
                onClick = onShareFitClick,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp),
            ) {
                Text("Share .FIT")
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
    }
}

private fun launchFitShareSheet(
    context: Context,
    exporter: FitWorkoutExporter,
    plan: CanonicalWorkoutPlan,
    lthrBpm: Int?,
    maxHrBpm: Int?,
) {
    val file = exporter.writeShareableFitFile(
        context = context,
        plan = plan,
        lthrBpm = lthrBpm,
        maxHrBpm = maxHrBpm,
    )
    val chooser = exporter.buildShareIntent(context, file, plan.title)
    context.startActivity(chooser)
}

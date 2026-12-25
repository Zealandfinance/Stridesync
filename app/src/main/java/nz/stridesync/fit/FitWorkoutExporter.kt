package nz.stridesync.fit

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.garmin.fit.DateTime
import com.garmin.fit.File as FitFileType
import com.garmin.fit.FileEncoder
import com.garmin.fit.FileIdMesg
import com.garmin.fit.Fit
import com.garmin.fit.Manufacturer
import com.garmin.fit.Sport
import com.garmin.fit.WktStepDuration
import com.garmin.fit.WktStepTarget
import com.garmin.fit.WorkoutHr
import com.garmin.fit.WorkoutMesg
import com.garmin.fit.WorkoutStepMesg
import nz.stridesync.engine.coach.CanonicalWorkoutPlan
import nz.stridesync.engine.coach.WorkoutStepType
import nz.stridesync.engine.garmin.FlattenedFitWorkoutStep
import nz.stridesync.engine.garmin.WorkoutPayloadMapper
import java.io.File
import java.util.Date

/**
 * Exports canonical structured workouts to Garmin binary .FIT workout files via
 * com.garmin:fit 21.223.0, using WorkoutHr.BPM_OFFSET (100) for custom HR bounds
 * and REPEAT_UNTIL_STEPS_CMPLT back-references matching F10.
 */
class FitWorkoutExporter(
    private val uriResolver: (Context, String, File) -> Uri = FileProvider::getUriForFile,
) {

    fun exportToFitBytes(
        plan: CanonicalWorkoutPlan,
        lthrBpm: Int?,
        maxHrBpm: Int?,
        createdAt: Date = Date(),
    ): ByteArray {
        val resolvedMaxHr = maxHrBpm ?: if (lthrBpm == null) 186 else null
        val flattened = WorkoutPayloadMapper.flattenToFitSteps(
            plan = plan,
            lthrBpm = lthrBpm,
            maxHrBpm = resolvedMaxHr,
        )
        val tempFile = File.createTempFile("stridesync-wkt-", ".fit")
        try {
            val encoder = FileEncoder(tempFile, Fit.ProtocolVersion.V2_0)

            val fileId = FileIdMesg().apply {
                type = FitFileType.WORKOUT
                manufacturer = Manufacturer.DEVELOPMENT
                product = 1
                serialNumber = (plan.title.hashCode().toLong() and 0x7FFFFFFFL).coerceAtLeast(1L)
                timeCreated = DateTime(createdAt)
            }
            encoder.write(fileId)

            val workout = WorkoutMesg().apply {
                messageIndex = 0
                sport = mapSport(plan.sport)
                wktName = plan.title.take(MAX_WORKOUT_NAME_CHARS)
                numValidSteps = flattened.size
            }
            encoder.write(workout)

            for (row in flattened) {
                encoder.write(buildWorkoutStepMesg(row))
            }

            encoder.close()
            return tempFile.readBytes()
        } finally {
            tempFile.delete()
        }
    }

    fun writeShareableFitFile(
        context: Context,
        plan: CanonicalWorkoutPlan,
        lthrBpm: Int?,
        maxHrBpm: Int?,
        createdAt: Date = Date(),
    ): File {
        val bytes = exportToFitBytes(plan, lthrBpm, maxHrBpm, createdAt)
        val exportDir = File(context.cacheDir, FIT_EXPORTS_DIR).apply { mkdirs() }
        val fileName = "${sanitizeFilename(plan.title)}.fit"
        val outFile = File(exportDir, fileName)
        outFile.writeBytes(bytes)
        return outFile
    }

    fun buildShareIntent(
        context: Context,
        fitFile: File,
        title: String,
        mimeType: String = MIME_OCTET_STREAM,
    ): Intent {
        val authority = "${context.packageName}.fileprovider"
        val uri = uriResolver(context, authority, fitFile)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "$title (.FIT)")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(sendIntent, "Export .FIT file")
    }

    private fun buildWorkoutStepMesg(row: FlattenedFitWorkoutStep): WorkoutStepMesg {
        return WorkoutStepMesg().apply {
            messageIndex = row.messageIndex
            if (row.stepType == WorkoutStepType.REPEAT) {
                durationType = WktStepDuration.REPEAT_UNTIL_STEPS_CMPLT
                durationStep = row.durationValue
                repeatSteps = row.targetValue
            } else {
                intensity = row.intensity
                durationType = row.fitDurationType
                when (row.fitDurationType) {
                    WktStepDuration.TIME -> durationTime = row.durationValue.toFloat()
                    WktStepDuration.DISTANCE -> durationDistance = row.durationValue.toFloat()
                    else -> durationValue = row.durationValue
                }

                val hr = row.hrBoundsBpm
                val spd = row.speedBoundsMps
                if (hr != null) {
                    targetType = WktStepTarget.HEART_RATE
                    targetValue = 0L // 0 = custom HR range; values use WorkoutHr.BPM_OFFSET (+100)
                    customTargetHeartRateLow = hr.first.toLong() + WorkoutHr.BPM_OFFSET
                    customTargetHeartRateHigh = hr.second.toLong() + WorkoutHr.BPM_OFFSET
                } else if (spd != null) {
                    targetType = WktStepTarget.SPEED
                    targetValue = 0L
                    customTargetSpeedLow = spd.first.toFloat()
                    customTargetSpeedHigh = spd.second.toFloat()
                } else {
                    targetType = WktStepTarget.OPEN
                    targetValue = 0L
                }
            }
        }
    }

    private fun mapSport(sport: String): Sport = when (sport.uppercase()) {
        "CYCLING" -> Sport.CYCLING
        "SWIMMING" -> Sport.SWIMMING
        else -> Sport.RUNNING
    }

    companion object {
        const val FIT_EXPORTS_DIR = "fit_exports"
        const val MIME_OCTET_STREAM = "application/octet-stream"
        const val MAX_WORKOUT_NAME_CHARS = 64

        fun sanitizeFilename(title: String): String {
            val cleaned = title.lowercase()
                .replace(Regex("[^a-z0-9]+"), "_")
                .trim('_')
            return cleaned.ifBlank { "stridesync_workout" }.take(48)
        }
    }
}

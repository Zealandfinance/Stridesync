package nz.stridesync.ui.components

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nz.stridesync.ui.theme.StrideSyncDimens
import nz.stridesync.ui.theme.StrideSyncTheme
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipInputStream

private val importSequence = AtomicInteger(0)

/**
 * Secondary/fallback single-document SAF picker button (`OpenDocument`) that copies the selected
 * `.fit` file or zipped Garmin export into `files/fits/` off the main thread, verifies `.zip`
 * archives contain at least one `.fit` entry via [ZipInputStream], and invokes [onFitImported].
 */
@Composable
fun ImportFitButton(
    context: Context,
    onFitImported: (File) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onImportError: (String) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val colors = StrideSyncTheme.colors
    var isCopying by remember { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        isCopying = true
        scope.launch {
            val savedFile = withContext(Dispatchers.IO) {
                copyFitToAppStorage(context, uri)
            }
            isCopying = false
            if (savedFile != null) {
                onFitImported(savedFile)
            } else {
                onImportError("Selected file was empty, unreadable, or a .zip without .fit entries.")
            }
        }
    }

    OutlinedButton(
        onClick = { launcher.launch(arrayOf("*/*")) },
        enabled = enabled && !isCopying,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = StrideSyncDimens.minTouchTarget),
        shape = RoundedCornerShape(StrideSyncDimens.buttonRadius),
        border = BorderStroke(1.dp, colors.outlineSubtle),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.enginePrimary),
    ) {
        Text(if (isCopying) "Copying FIT / ZIP..." else "Select FIT / ZIP File (Fallback)")
    }
}

/**
 * Copies [uri] into `context.filesDir/fits/` so background workers retain read access after
 * transient SAF permissions expire. Verifies `.zip` archives via [ZipInputStream] for `.fit` entries.
 */
fun copyFitToAppStorage(context: Context, uri: Uri): File? {
    val fitsDir = File(context.filesDir, "fits").apply { mkdirs() }
    val seq = importSequence.incrementAndGet()
    val stamp = System.currentTimeMillis()
    val tempFile = File(fitsDir, "import_${stamp}_${seq}.tmp")

    val copied = runCatching {
        val stream = if (uri.scheme == ContentResolver.SCHEME_FILE) {
            uri.path?.let { FileInputStream(File(it)) }
        } else {
            context.contentResolver.openInputStream(uri)
        }
        stream?.use { input ->
            FileOutputStream(tempFile).use { output ->
                input.copyTo(output)
            }
        }
    }.getOrNull()

    if (copied == null || tempFile.length() == 0L) {
        tempFile.delete()
        return null
    }

    val ext = resolveImportExtension(context, uri, tempFile)
    if (ext == ".zip" && !containsFitEntryInZip(tempFile)) {
        tempFile.delete()
        return null
    }

    val finalFile = File(fitsDir, "import_${stamp}_${seq}$ext")
    return if (tempFile.renameTo(finalFile)) finalFile else tempFile
}

/**
 * Checks with [ZipInputStream] that a zipped Garmin export contains at least one `.fit` entry.
 */
fun containsFitEntryInZip(zipFile: File): Boolean {
    return runCatching {
        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                val isFit = !entry.isDirectory &&
                    !name.startsWith("__MACOSX/") &&
                    name.endsWith(".fit", ignoreCase = true)
                zip.closeEntry()
                if (isFit) return@use true
            }
            false
        }
    }.getOrDefault(false)
}

/**
 * Stages any `content://` URIs into `files/fits/` while keeping already-local `file://` URIs intact.
 */
fun stageInputUrisToAppStorage(context: Context, uris: List<Uri>): List<Uri> {
    return uris.mapNotNull { uri ->
        if (uri.scheme == ContentResolver.SCHEME_FILE) {
            val local = uri.path?.let(::File)
            if (local != null && local.exists() && local.length() > 0L) {
                uri
            } else {
                null
            }
        } else {
            copyFitToAppStorage(context, uri)?.let(Uri::fromFile)
        }
    }
}

private fun resolveImportExtension(context: Context, uri: Uri, copiedFile: File): String {
    val displayName = queryDisplayName(context, uri) ?: uri.lastPathSegment.orEmpty()
    if (displayName.endsWith(".zip", ignoreCase = true)) {
        return ".zip"
    }
    val hasZipMagic = runCatching {
        FileInputStream(copiedFile).use { fis ->
            val header = ByteArray(2)
            fis.read(header) == 2 && header[0] == 0x50.toByte() && header[1] == 0x4B.toByte()
        }
    }.getOrDefault(false)
    return if (hasZipMagic) ".zip" else ".fit"
}

private fun queryDisplayName(context: Context, uri: Uri): String? {
    if (uri.scheme == ContentResolver.SCHEME_FILE) {
        return uri.lastPathSegment
    }
    return runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) cursor.getString(idx) else null
            } else {
                null
            }
        }
    }.getOrNull()
}

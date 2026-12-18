package karvat.app.debug

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Persists validation trial rows (V3/V4/V5/V8) and shares via FileProvider. */
object TrialCsvStore {

    const val CSV_HEADER =
        "trial_type,trial_no,operator_time,detected_time,latency_ms,view_lost_fired,clock_reset,notes"

    fun trialsDir(context: Context): File {
        val dir = context.getExternalFilesDir(TRIALS_FOLDER)
            ?: File(context.filesDir, TRIALS_FOLDER)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    fun createSessionFile(context: Context, nowMs: Long = System.currentTimeMillis()): File {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(nowMs))
        val file = File(trialsDir(context), "karvat_trials_$stamp.csv")
        if (!file.exists()) {
            FileOutputStream(file, false).use { stream ->
                stream.write((CSV_HEADER + "\n").toByteArray(Charsets.UTF_8))
                stream.flush()
            }
        }
        return file
    }

    fun appendRow(file: File, row: TrialRow) {
        FileOutputStream(file, true).use { stream ->
            stream.write((row.toCsvLine() + "\n").toByteArray(Charsets.UTF_8))
            stream.flush()
        }
    }

    fun shareCsv(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Karvat validation trials CSV (${file.name})")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(sendIntent, "Share trials CSV").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    private const val TRIALS_FOLDER = "trials"
}

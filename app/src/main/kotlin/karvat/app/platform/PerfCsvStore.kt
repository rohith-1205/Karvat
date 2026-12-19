package karvat.app.platform

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import karvat.app.data.PerfSampleEntity
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Exports `perf_sample` rows and benchmark tables as CSV/Markdown via FileProvider. */
object PerfCsvStore {

    const val CSV_HEADER =
        "t,p50_ms,p95_ms,backend,sample_ms,battery_pct,is_charging,battery_temp_c,thermal_status"

    fun perfDir(context: Context): File {
        val dir = context.getExternalFilesDir(PERF_FOLDER)
            ?: File(context.filesDir, PERF_FOLDER)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    fun writePerfCsv(
        context: Context,
        samples: List<PerfSampleEntity>,
        nowMs: Long = System.currentTimeMillis()
    ): File {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(nowMs))
        val file = File(perfDir(context), "karvat_perf_$stamp.csv")
        val content = buildString {
            append(CSV_HEADER).append('\n')
            for (s in samples) {
                append(s.t).append(',')
                append(s.p50Ms).append(',')
                append(s.p95Ms).append(',')
                append(s.backend).append(',')
                append(s.sampleMs).append(',')
                append(s.batteryPct).append(',')
                append(s.isCharging).append(',')
                append(String.format(Locale.US, "%.1f", s.batteryTempC)).append(',')
                append(s.thermalStatusName).append('\n')
            }
        }
        FileOutputStream(file, false).use { stream ->
            stream.write(content.toByteArray(Charsets.UTF_8))
            stream.flush()
        }
        return file
    }

    fun saveBenchmarkSummary(context: Context, markdown: String): File {
        val file = File(perfDir(context), "benchmark_latest.md")
        FileOutputStream(file, false).use { stream ->
            stream.write(markdown.toByteArray(Charsets.UTF_8))
            stream.flush()
        }
        return file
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
            putExtra(Intent.EXTRA_SUBJECT, "Karvat performance CSV (${file.name})")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(sendIntent, "Export performance CSV").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    private const val PERF_FOLDER = "perf"
}

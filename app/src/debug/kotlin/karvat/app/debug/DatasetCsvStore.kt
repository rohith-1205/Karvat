package karvat.app.debug

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Stores numerical posture-feature CSVs in app-specific storage and shares them via FileProvider.
 * Never writes images, bitmaps, pixel landmarks, or video.
 */
object DatasetCsvStore {

    fun datasetsDir(context: Context): File {
        val dir = context.getExternalFilesDir(DATASETS_FOLDER)
            ?: File(context.filesDir, DATASETS_FOLDER)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    fun newSessionId(nowMs: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("HHmmss", Locale.US).format(Date(nowMs))

    fun createSessionFile(context: Context, sessionId: String, nowMs: Long = System.currentTimeMillis()): File {
        val datePart = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(nowMs))
        val file = File(datasetsDir(context), "karvat_${datePart}_$sessionId.csv")
        if (!file.exists()) {
            FileOutputStream(file, false).use { stream ->
                stream.write((DatasetSchema.CSV_HEADER + "\n").toByteArray(Charsets.UTF_8))
                stream.flush()
                stream.fd.sync()
            }
        }
        return file
    }

    /** Appends all rows for a completed/stopped clip and fsyncs to survive app crashes. */
    fun appendAndFlushClip(sessionFile: File, rows: List<DatasetRow>) {
        if (rows.isEmpty()) return
        FileOutputStream(sessionFile, true).use { stream ->
            val payload = buildString {
                for (row in rows) {
                    append(row.toCsvLine())
                    append('\n')
                }
            }
            stream.write(payload.toByteArray(Charsets.UTF_8))
            stream.flush()
            stream.fd.sync()
        }
    }

    /** Removes all rows matching [clipId] from [sessionFile] and syncs to disk. */
    fun discardClip(sessionFile: File, clipId: String) {
        if (!sessionFile.exists()) return
        val lines = sessionFile.readLines(Charsets.UTF_8)
        if (lines.isEmpty()) return

        val kept = ArrayList<String>(lines.size)
        kept.add(lines.first())
        for (i in 1 until lines.size) {
            val line = lines[i]
            val lineClipId = extractSecondCsvColumn(line)
            if (lineClipId != clipId) {
                kept.add(line)
            }
        }

        FileOutputStream(sessionFile, false).use { stream ->
            stream.write((kept.joinToString("\n") + "\n").toByteArray(Charsets.UTF_8))
            stream.flush()
            stream.fd.sync()
        }
    }

    fun listSessionFiles(context: Context): List<File> =
        datasetsDir(context)
            .listFiles { file -> file.isFile && file.name.startsWith("karvat_") && file.name.endsWith(".csv") }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()

    fun shareSessionFile(context: Context, file: File): Boolean {
        if (!file.exists()) return false
        val uri = uriFor(context, file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "Share dataset CSV").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
        return true
    }

    fun shareAllSessions(context: Context): Boolean {
        val files = listSessionFiles(context)
        if (files.isEmpty()) return false
        val uris = ArrayList<Uri>(files.map { uriFor(context, it) })
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "text/csv"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            putExtra(Intent.EXTRA_SUBJECT, "Karvat dataset sessions (${files.size})")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "Share all dataset CSVs").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
        return true
    }

    private fun uriFor(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.debug.datasetprovider", file)

    private fun extractSecondCsvColumn(line: String): String {
        val firstComma = line.indexOf(',')
        if (firstComma < 0) return ""
        val secondComma = line.indexOf(',', startIndex = firstComma + 1)
        if (secondComma < 0) return ""
        return line.substring(firstComma + 1, secondComma).trim('"')
    }

    private const val DATASETS_FOLDER = "datasets"
}

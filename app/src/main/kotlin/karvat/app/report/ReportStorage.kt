package karvat.app.report

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/** Metadata describing one saved local care report stored on-device. */
data class SavedReportFile(
    val file: File,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
    val modifiedAtMs: Long
)

/**
 * Manages PDF and CSV care reports inside app-private storage (`reports/`).
 * Nothing is uploaded; files are only exported when the caregiver taps Save, Open, or Share.
 */
object ReportStorage {

    private const val REPORTS_FOLDER = "reports"

    fun reportsDir(context: Context): File {
        val dir = File(context.applicationContext.filesDir, REPORTS_FOLDER)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun listReports(context: Context): List<SavedReportFile> =
        reportsDir(context)
            .listFiles { f -> f.isFile && (f.name.endsWith(".pdf") || f.name.endsWith(".csv")) }
            ?.sortedByDescending { it.lastModified() }
            ?.map { f ->
                SavedReportFile(
                    file = f,
                    name = f.name,
                    mimeType = if (f.name.endsWith(".pdf")) "application/pdf" else "text/csv",
                    sizeBytes = f.length(),
                    modifiedAtMs = f.lastModified()
                )
            }
            ?: emptyList()

    fun saveCsv(context: Context, fileName: String, content: String): File {
        val target = File(reportsDir(context), fileName)
        target.writeText(content, Charsets.UTF_8)
        return target
    }

    fun copyToUri(context: Context, sourceFile: File, targetUri: Uri): Boolean = try {
        context.contentResolver.openOutputStream(targetUri)?.use { out ->
            sourceFile.inputStream().use { input ->
                input.copyTo(out)
            }
        }
        true
    } catch (_: Throwable) {
        false
    }

    fun delete(file: File): Boolean = try {
        file.delete()
    } catch (_: Throwable) {
        false
    }

    fun openWithViewer(context: Context, file: File): Boolean {
        if (!file.exists()) return false
        val mime = if (file.name.endsWith(".pdf")) "application/pdf" else "text/csv"
        val uri = uriFor(context, file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(Intent.createChooser(intent, file.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun share(context: Context, file: File): Boolean {
        if (!file.exists()) return false
        val mime = if (file.name.endsWith(".pdf")) "application/pdf" else "text/csv"
        val uri = uriFor(context, file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return try {
            context.startActivity(Intent.createChooser(intent, file.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun uriFor(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
}

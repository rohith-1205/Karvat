package karvat.app.data

import java.util.UUID

/**
 * Per-patient profile so one bedside phone can monitor multiple patients with separate
 * turning clocks, consents, histories, and optional caregiver attribution.
 */
data class PatientProfile(
    val id: String = UUID.randomUUID().toString(),
    val alias: String,
    val createdAt: Long,
    val consentAt: Long? = null,
    val caregiverName: String? = null
) {
    val hasConsent: Boolean
        get() = consentAt != null
}

/** Well-known id assigned to pre-profile installs so Room migration keeps all legacy rows linked. */
const val LEGACY_PATIENT_ID = "legacy-patient"

/**
 * Pure-Kotlin line-escaped codec for [PatientProfile] lists stored in DataStore Preferences.
 * Avoids android.jar stubbed `org.json` so JVM unit tests run identically to device runtime.
 */
object PatientProfileCodec {
    private const val FIELD_SEP = "\t"
    private const val RECORD_SEP = "\n"

    fun encode(profiles: List<PatientProfile>): String =
        profiles.joinToString(RECORD_SEP) { p ->
            listOf(
                escape(p.id),
                escape(p.alias),
                p.createdAt.toString(),
                p.consentAt?.toString().orEmpty(),
                escape(p.caregiverName.orEmpty())
            ).joinToString(FIELD_SEP)
        }

    fun decode(raw: String?): List<PatientProfile> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(RECORD_SEP).mapNotNull { line ->
            if (line.isBlank()) return@mapNotNull null
            val parts = line.split(FIELD_SEP)
            if (parts.size < 4) return@mapNotNull null
            val id = unescape(parts[0])
            val alias = unescape(parts[1])
            val createdAt = parts[2].toLongOrNull() ?: return@mapNotNull null
            val consentAt = parts[3].takeIf { it.isNotBlank() }?.toLongOrNull()
            val caregiver = parts.getOrNull(4)?.let { unescape(it) }?.takeIf { it.isNotBlank() }
            if (id.isBlank()) return@mapNotNull null
            PatientProfile(
                id = id,
                alias = alias,
                createdAt = createdAt,
                consentAt = consentAt,
                caregiverName = caregiver
            )
        }
    }

    private fun escape(value: String): String =
        value
            .replace("\\", "\\\\")
            .replace("\t", "\\t")
            .replace("\n", "\\n")
            .replace("\r", "\\r")

    private fun unescape(value: String): String {
        val sb = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val ch = value[i]
            if (ch == '\\' && i + 1 < value.length) {
                when (value[i + 1]) {
                    '\\' -> sb.append('\\')
                    't' -> sb.append('\t')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    else -> sb.append(value[i + 1])
                }
                i += 2
            } else {
                sb.append(ch)
                i += 1
            }
        }
        return sb.toString()
    }
}

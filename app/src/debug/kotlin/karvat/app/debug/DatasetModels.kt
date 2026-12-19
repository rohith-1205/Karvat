package karvat.app.debug

import karvat.core.model.PoseFrame
import karvat.core.posture.CameraConfig
import karvat.core.posture.PostureEvaluation
import java.util.Locale

enum class DatasetLabel {
    SUPINE,
    LEFT,
    RIGHT,
    UNCLEAR_SET,
    EMPTY_BED,
    TRANSITION
}

enum class LightCondition {
    NORMAL,
    DIM
}

enum class CoverCondition {
    NONE,
    SHEET,
    BLANKET
}

/** Recorded clip metadata kept in memory for the session summary, checklist, and undo. */
data class RecordedClipMeta(
    val clipId: String,
    val subjectId: String,
    val label: DatasetLabel,
    val light: LightCondition,
    val cover: CoverCondition,
    val rowCount: Int
)

/** Checklist entry for one protocol cell (subject x position x lighting x cover). */
data class ProtocolChecklistItem(
    val title: String,
    val targetClips: Int,
    val recordedClips: Int
) {
    val isDone: Boolean
        get() = recordedClips >= targetClips
}

/** Single row matching the dataset CSV schema (30 legacy columns + appended f13..f15). */
data class DatasetRow(
    val sessionId: String,
    val clipId: String,
    val subjectId: String,
    val label: DatasetLabel,
    val light: LightCondition,
    val cover: CoverCondition,
    val placement: String,
    val timestampMs: Long,
    val features: FloatArray?,
    val torsoLen: Float?,
    val quality: String,
    val rulePosture: String,
    val ruleConfidence: Float,
    val inferenceMs: Int,
    val backend: String,
    val nPoses: Int,
    val pickedInRoi: Int,
    val sideSign: Int,
    val extraRotationDeg: Int,
    /** Appended columns: f13 rollDeg, f14 |rollDeg|, f15 perpShoulderWidth. */
    val rollDeg: Float? = null,
    val absRollDeg: Float? = null,
    val perpShoulderWidth: Float? = null
) {
    fun toCsvLine(): String {
        val cells = ArrayList<String>(33)
        cells.add(csvEscape(sessionId))
        cells.add(csvEscape(clipId))
        cells.add(csvEscape(subjectId))
        cells.add(label.name)
        cells.add(light.name)
        cells.add(cover.name)
        cells.add(csvEscape(placement))
        cells.add(timestampMs.toString())

        if (features != null && features.size >= FEATURE_COUNT) {
            for (idx in 0 until FEATURE_COUNT) {
                cells.add(formatFloat(features[idx]))
            }
            cells.add(torsoLen?.let(::formatFloat) ?: "")
        } else {
            repeat(FEATURE_COUNT + 1) { cells.add("") }
        }

        cells.add(quality)
        cells.add(rulePosture)
        cells.add(formatFloat(ruleConfidence))
        cells.add(inferenceMs.toString())
        cells.add(csvEscape(backend))
        cells.add(nPoses.toString())
        cells.add(pickedInRoi.toString())
        cells.add(sideSign.toString())
        cells.add(extraRotationDeg.toString())
        cells.add(rollDeg?.let(::formatFloat) ?: "")
        cells.add(absRollDeg?.let(::formatFloat) ?: "")
        cells.add(perpShoulderWidth?.let(::formatFloat) ?: "")
        return cells.joinToString(",")
    }

    private companion object {
        const val FEATURE_COUNT = 12
    }
}

object DatasetSchema {
    val SUBJECT_IDS: List<String> = (1..12).map { String.format(Locale.US, "S%02d", it) }

    const val DEFAULT_PLACEMENT = "Bedside stand ~1.2m, ~45deg"

    const val CSV_HEADER =
        "session_id,clip_id,subject_id,label,light,cover,placement,timestamp_ms," +
            "f1,f2,f3,f4,f5,f6,f7,f8,f9,f10,f11,f12,torso_len," +
            "quality,rule_posture,rule_confidence,inference_ms,backend,n_poses,picked_in_roi," +
            "side_sign,extra_rotation_deg,f13,f14,f15"

    fun buildRow(
        sessionId: String,
        clipId: String,
        subjectId: String,
        label: DatasetLabel,
        light: LightCondition,
        cover: CoverCondition,
        placement: String,
        timestampMs: Long,
        frame: PoseFrame,
        evaluation: PostureEvaluation,
        config: CameraConfig = CameraConfig()
    ): DatasetRow {
        val picked = evaluation.pickedPose != null
        val features = evaluation.features
        return DatasetRow(
            sessionId = sessionId,
            clipId = clipId,
            subjectId = subjectId,
            label = label,
            light = light,
            cover = cover,
            placement = placement,
            timestampMs = timestampMs,
            features = if (picked && features != null) features.toArray() else null,
            torsoLen = if (picked && features != null) features.torsoLen else null,
            quality = evaluation.observation.quality.name,
            rulePosture = evaluation.observation.posture.name,
            ruleConfidence = evaluation.observation.confidence,
            inferenceMs = frame.inferenceMs,
            backend = frame.backend,
            nPoses = frame.poses.size,
            pickedInRoi = if (picked) 1 else 0,
            sideSign = config.sideSign,
            extraRotationDeg = config.extraRotationDeg,
            rollDeg = if (picked && features != null && features.hasRoll) features.rollDeg else null,
            absRollDeg = if (picked && features != null && features.hasRoll) features.absRollDeg else null,
            perpShoulderWidth = if (picked && features != null) features.perpShoulderWidth else null
        )
    }

    fun rowsByLabelForSubject(
        subjectId: String,
        clips: List<RecordedClipMeta>
    ): Map<DatasetLabel, Int> {
        val counts = DatasetLabel.entries.associateWith { 0 }.toMutableMap()
        clips.filter { it.subjectId == subjectId }.forEach { clip ->
            counts[clip.label] = (counts[clip.label] ?: 0) + clip.rowCount
        }
        return counts
    }

    fun checklistForSubject(
        subjectId: String,
        clips: List<RecordedClipMeta>
    ): List<ProtocolChecklistItem> {
        val subjectClips = clips.filter { it.subjectId == subjectId }
        val items = mutableListOf<ProtocolChecklistItem>()

        val mainPositions = listOf(DatasetLabel.SUPINE, DatasetLabel.LEFT, DatasetLabel.RIGHT)
        for (pos in mainPositions) {
            items.add(
                ProtocolChecklistItem(
                    title = "${pos.name} · NORM/NONE",
                    targetClips = 1,
                    recordedClips = subjectClips.count {
                        it.label == pos && it.light == LightCondition.NORMAL && it.cover == CoverCondition.NONE
                    }
                )
            )
            items.add(
                ProtocolChecklistItem(
                    title = "${pos.name} · DIM/NONE",
                    targetClips = 1,
                    recordedClips = subjectClips.count {
                        it.label == pos && it.light == LightCondition.DIM && it.cover == CoverCondition.NONE
                    }
                )
            )
            items.add(
                ProtocolChecklistItem(
                    title = "${pos.name} · NORM/SHEET",
                    targetClips = 1,
                    recordedClips = subjectClips.count {
                        it.label == pos && it.light == LightCondition.NORMAL && it.cover == CoverCondition.SHEET
                    }
                )
            )
            items.add(
                ProtocolChecklistItem(
                    title = "${pos.name} · BLANKET",
                    targetClips = 1,
                    recordedClips = subjectClips.count {
                        it.label == pos && it.cover == CoverCondition.BLANKET
                    }
                )
            )
        }

        items.add(
            ProtocolChecklistItem(
                title = "UNCLEAR_SET",
                targetClips = 1,
                recordedClips = subjectClips.count { it.label == DatasetLabel.UNCLEAR_SET }
            )
        )
        items.add(
            ProtocolChecklistItem(
                title = "EMPTY_BED",
                targetClips = 1,
                recordedClips = subjectClips.count { it.label == DatasetLabel.EMPTY_BED }
            )
        )
        items.add(
            ProtocolChecklistItem(
                title = "TRANSITION (x2)",
                targetClips = 2,
                recordedClips = subjectClips.count { it.label == DatasetLabel.TRANSITION }
            )
        )
        return items
    }
}

private fun formatFloat(value: Float): String = String.format(Locale.US, "%.5f", value)

private fun csvEscape(raw: String): String {
    val needsQuotes = raw.contains(',') || raw.contains('"') || raw.contains('\n') || raw.contains('\r')
    if (!needsQuotes) return raw
    return "\"${raw.replace("\"", "\"\"")}\""
}

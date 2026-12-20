package karvat.app.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import karvat.app.R
import karvat.core.care.CareStateType
import karvat.core.care.Evidence
import karvat.core.model.Posture

/** Helpers for localized enum labels, color+symbol pairings, and reduced-motion checks. */
object AccessibilityHelpers {

    /** Returns true when the user enabled Android's "Remove animations" setting. */
    fun isRemoveAnimationsEnabled(context: Context): Boolean = try {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        ) == 0f
    } catch (_: Throwable) {
        false
    }

    /** Symbol paired with posture text so meaning never depends on color alone. */
    fun postureSymbol(posture: Posture): String = when (posture) {
        Posture.SUPINE -> "▲"
        Posture.LEFT_SIDE -> "◀"
        Posture.RIGHT_SIDE -> "▶"
        Posture.SIDE -> "◈"
        Posture.UNCLEAR -> "⚠"
        Posture.NO_PERSON -> "○"
    }

    /** Symbol paired with evidence text so meaning never depends on color alone. */
    fun evidenceSymbol(evidence: Evidence): String = when (evidence) {
        Evidence.VERIFIED -> "✓"
        Evidence.CAREGIVER_ONLY -> "✋"
        Evidence.AUTO_DETECTED -> "◎"
        Evidence.DETECTED_UNCONFIRMED -> "?"
        Evidence.REJECTED -> "✕"
        Evidence.MISSED -> "!"
    }
}

@Composable
fun localizedPostureLabel(posture: Posture): String = when (posture) {
    Posture.SUPINE -> stringResource(R.string.posture_supine)
    Posture.LEFT_SIDE -> stringResource(R.string.posture_left)
    Posture.RIGHT_SIDE -> stringResource(R.string.posture_right)
    Posture.SIDE -> stringResource(R.string.posture_side)
    Posture.UNCLEAR -> stringResource(R.string.posture_unclear)
    Posture.NO_PERSON -> stringResource(R.string.posture_no_person)
}

@Composable
fun localizedEvidenceLabel(evidence: Evidence): String = when (evidence) {
    Evidence.VERIFIED -> stringResource(R.string.evidence_verified)
    Evidence.CAREGIVER_ONLY -> stringResource(R.string.evidence_caregiver_only)
    Evidence.AUTO_DETECTED -> stringResource(R.string.evidence_auto_detected)
    Evidence.DETECTED_UNCONFIRMED -> stringResource(R.string.evidence_detected_unconfirmed)
    Evidence.REJECTED -> stringResource(R.string.evidence_rejected)
    Evidence.MISSED -> stringResource(R.string.evidence_missed)
}

@Composable
fun localizedCareStateLabel(stateType: CareStateType): String = when (stateType) {
    CareStateType.SETUP -> stringResource(R.string.state_setup)
    CareStateType.CALIBRATING -> stringResource(R.string.state_calibrating)
    CareStateType.MONITORING -> stringResource(R.string.state_monitoring)
    CareStateType.DUE -> stringResource(R.string.state_due)
    CareStateType.CHANGE_DETECTED -> stringResource(R.string.state_change_detected)
    CareStateType.VIEW_LOST -> stringResource(R.string.state_view_lost)
    CareStateType.PAUSED -> stringResource(R.string.state_paused)
}

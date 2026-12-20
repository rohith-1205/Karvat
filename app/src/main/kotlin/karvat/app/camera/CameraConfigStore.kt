package karvat.app.camera

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import karvat.core.posture.BedQuad
import karvat.core.posture.BedRoi
import karvat.core.posture.CameraConfig
import karvat.core.posture.Point2D
import karvat.core.posture.Vec3
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.cameraConfigDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "camera_config"
)

/** Persists bedside [CameraConfig] locally using Jetpack DataStore Preferences. */
class CameraConfigStore(private val context: Context) {

    /** Stream of saved [CameraConfig] values, migrating legacy rectangles to [BedQuad]. */
    val configFlow: Flow<CameraConfig> = context.cameraConfigDataStore.data.map { prefs ->
        val bedQuad = resolveBedQuad(
            schemaVersion = prefs[KEY_SCHEMA_VERSION] ?: SCHEMA_VERSION_LEGACY_RECT,
            tlX = prefs[KEY_QUAD_TL_X],
            tlY = prefs[KEY_QUAD_TL_Y],
            trX = prefs[KEY_QUAD_TR_X],
            trY = prefs[KEY_QUAD_TR_Y],
            brX = prefs[KEY_QUAD_BR_X],
            brY = prefs[KEY_QUAD_BR_Y],
            blX = prefs[KEY_QUAD_BL_X],
            blY = prefs[KEY_QUAD_BL_Y],
            legacyLeft = prefs[KEY_ROI_LEFT],
            legacyTop = prefs[KEY_ROI_TOP],
            legacyRight = prefs[KEY_ROI_RIGHT],
            legacyBottom = prefs[KEY_ROI_BOTTOM]
        )

        val supineNormalRef = if (prefs[KEY_HAS_SUPINE_REF] == true) {
            val rx = prefs[KEY_SUPINE_REF_X]
            val ry = prefs[KEY_SUPINE_REF_Y]
            val rz = prefs[KEY_SUPINE_REF_Z]
            if (rx != null && ry != null && rz != null) {
                Vec3(rx, ry, rz).normalized()
            } else {
                null
            }
        } else {
            null
        }

        val leftRollRefDeg = if (prefs[KEY_HAS_LEFT_REF] == true) prefs[KEY_LEFT_ROLL_REF_DEG] else null
        val rightRollRefDeg = if (prefs[KEY_HAS_RIGHT_REF] == true) prefs[KEY_RIGHT_ROLL_REF_DEG] else null

        val calibGravity = if (prefs[KEY_HAS_CALIB_GRAVITY] == true) {
            val gx = prefs[KEY_CALIB_GRAVITY_X]
            val gy = prefs[KEY_CALIB_GRAVITY_Y]
            val gz = prefs[KEY_CALIB_GRAVITY_Z]
            if (gx != null && gy != null && gz != null) Vec3(gx, gy, gz) else null
        } else {
            null
        }
        val calibTorsoCenter = if (prefs[KEY_HAS_CALIB_TORSO] == true) {
            val tx = prefs[KEY_CALIB_TORSO_X]
            val ty = prefs[KEY_CALIB_TORSO_Y]
            if (tx != null && ty != null) Point2D(tx, ty) else null
        } else {
            null
        }

        CameraConfig(
            bedQuad = bedQuad,
            extraRotationDeg = normalizeRotationDegrees(prefs[KEY_EXTRA_ROTATION_DEG] ?: 0),
            sideSign = if ((prefs[KEY_SIDE_SIGN] ?: 1) < 0) -1 else 1,
            reportLeftRight = prefs[KEY_REPORT_LEFT_RIGHT] ?: false,
            supineNormalRef = supineNormalRef,
            leftRollRefDeg = leftRollRefDeg,
            rightRollRefDeg = rightRollRefDeg,
            calibGravity = calibGravity,
            calibTorsoCenter = calibTorsoCenter
        )
    }

    /** Loads the current [CameraConfig] snapshot once. */
    suspend fun load(): CameraConfig = configFlow.first()

    /** Saves [config] atomically as schema v2 (8 floats for [BedQuad]) so calibration survives restarts. */
    suspend fun save(config: CameraConfig) {
        context.cameraConfigDataStore.edit { prefs ->
            prefs[KEY_SCHEMA_VERSION] = SCHEMA_VERSION_SIDE_REFS
            prefs[KEY_QUAD_TL_X] = config.bedQuad.topLeft.x
            prefs[KEY_QUAD_TL_Y] = config.bedQuad.topLeft.y
            prefs[KEY_QUAD_TR_X] = config.bedQuad.topRight.x
            prefs[KEY_QUAD_TR_Y] = config.bedQuad.topRight.y
            prefs[KEY_QUAD_BR_X] = config.bedQuad.bottomRight.x
            prefs[KEY_QUAD_BR_Y] = config.bedQuad.bottomRight.y
            prefs[KEY_QUAD_BL_X] = config.bedQuad.bottomLeft.x
            prefs[KEY_QUAD_BL_Y] = config.bedQuad.bottomLeft.y
            prefs[KEY_EXTRA_ROTATION_DEG] = normalizeRotationDegrees(config.extraRotationDeg)
            prefs[KEY_SIDE_SIGN] = if (config.sideSign < 0) -1 else 1
            prefs[KEY_REPORT_LEFT_RIGHT] = config.reportLeftRight
            val ref = config.supineNormalRef?.normalized()
            if (ref != null) {
                prefs[KEY_HAS_SUPINE_REF] = true
                prefs[KEY_SUPINE_REF_X] = ref.x
                prefs[KEY_SUPINE_REF_Y] = ref.y
                prefs[KEY_SUPINE_REF_Z] = ref.z
            } else {
                prefs[KEY_HAS_SUPINE_REF] = false
                prefs.remove(KEY_SUPINE_REF_X)
                prefs.remove(KEY_SUPINE_REF_Y)
                prefs.remove(KEY_SUPINE_REF_Z)
            }
            val leftRef = config.leftRollRefDeg
            if (leftRef != null) {
                prefs[KEY_HAS_LEFT_REF] = true
                prefs[KEY_LEFT_ROLL_REF_DEG] = leftRef
            } else {
                prefs[KEY_HAS_LEFT_REF] = false
                prefs.remove(KEY_LEFT_ROLL_REF_DEG)
            }
            val rightRef = config.rightRollRefDeg
            if (rightRef != null) {
                prefs[KEY_HAS_RIGHT_REF] = true
                prefs[KEY_RIGHT_ROLL_REF_DEG] = rightRef
            } else {
                prefs[KEY_HAS_RIGHT_REF] = false
                prefs.remove(KEY_RIGHT_ROLL_REF_DEG)
            }
            val gravity = config.calibGravity
            if (gravity != null) {
                prefs[KEY_HAS_CALIB_GRAVITY] = true
                prefs[KEY_CALIB_GRAVITY_X] = gravity.x
                prefs[KEY_CALIB_GRAVITY_Y] = gravity.y
                prefs[KEY_CALIB_GRAVITY_Z] = gravity.z
            } else {
                prefs[KEY_HAS_CALIB_GRAVITY] = false
                prefs.remove(KEY_CALIB_GRAVITY_X)
                prefs.remove(KEY_CALIB_GRAVITY_Y)
                prefs.remove(KEY_CALIB_GRAVITY_Z)
            }
            val torso = config.calibTorsoCenter
            if (torso != null) {
                prefs[KEY_HAS_CALIB_TORSO] = true
                prefs[KEY_CALIB_TORSO_X] = torso.x
                prefs[KEY_CALIB_TORSO_Y] = torso.y
            } else {
                prefs[KEY_HAS_CALIB_TORSO] = false
                prefs.remove(KEY_CALIB_TORSO_X)
                prefs.remove(KEY_CALIB_TORSO_Y)
            }
        }
    }

    companion object {
        const val SCHEMA_VERSION_LEGACY_RECT = 1
        const val SCHEMA_VERSION_QUAD = 2
        const val SCHEMA_VERSION_SIDE_REFS = 3

        private val KEY_SCHEMA_VERSION = intPreferencesKey("bed_quad_schema_version")
        private val KEY_QUAD_TL_X = floatPreferencesKey("bed_quad_tl_x")
        private val KEY_QUAD_TL_Y = floatPreferencesKey("bed_quad_tl_y")
        private val KEY_QUAD_TR_X = floatPreferencesKey("bed_quad_tr_x")
        private val KEY_QUAD_TR_Y = floatPreferencesKey("bed_quad_tr_y")
        private val KEY_QUAD_BR_X = floatPreferencesKey("bed_quad_br_x")
        private val KEY_QUAD_BR_Y = floatPreferencesKey("bed_quad_br_y")
        private val KEY_QUAD_BL_X = floatPreferencesKey("bed_quad_bl_x")
        private val KEY_QUAD_BL_Y = floatPreferencesKey("bed_quad_bl_y")

        // Legacy v1 rectangle keys kept read-only for seamless migration.
        private val KEY_ROI_LEFT = floatPreferencesKey("bed_roi_left")
        private val KEY_ROI_TOP = floatPreferencesKey("bed_roi_top")
        private val KEY_ROI_RIGHT = floatPreferencesKey("bed_roi_right")
        private val KEY_ROI_BOTTOM = floatPreferencesKey("bed_roi_bottom")

        private val KEY_EXTRA_ROTATION_DEG = intPreferencesKey("extra_rotation_deg")
        private val KEY_SIDE_SIGN = intPreferencesKey("side_sign")
        private val KEY_REPORT_LEFT_RIGHT = booleanPreferencesKey("report_left_right")
        private val KEY_HAS_SUPINE_REF = booleanPreferencesKey("has_supine_ref")
        private val KEY_SUPINE_REF_X = floatPreferencesKey("supine_ref_x")
        private val KEY_SUPINE_REF_Y = floatPreferencesKey("supine_ref_y")
        private val KEY_SUPINE_REF_Z = floatPreferencesKey("supine_ref_z")
        private val KEY_HAS_LEFT_REF = booleanPreferencesKey("has_left_roll_ref")
        private val KEY_LEFT_ROLL_REF_DEG = floatPreferencesKey("left_roll_ref_deg")
        private val KEY_HAS_RIGHT_REF = booleanPreferencesKey("has_right_roll_ref")
        private val KEY_RIGHT_ROLL_REF_DEG = floatPreferencesKey("right_roll_ref_deg")
        private val KEY_HAS_CALIB_GRAVITY = booleanPreferencesKey("has_calib_gravity")
        private val KEY_CALIB_GRAVITY_X = floatPreferencesKey("calib_gravity_x")
        private val KEY_CALIB_GRAVITY_Y = floatPreferencesKey("calib_gravity_y")
        private val KEY_CALIB_GRAVITY_Z = floatPreferencesKey("calib_gravity_z")
        private val KEY_HAS_CALIB_TORSO = booleanPreferencesKey("has_calib_torso")
        private val KEY_CALIB_TORSO_X = floatPreferencesKey("calib_torso_x")
        private val KEY_CALIB_TORSO_Y = floatPreferencesKey("calib_torso_y")

        /**
         * Resolves a saved [BedQuad] from DataStore fields.
         * Schema v2 loads the 8 corner floats (validated); older saves migrate from the legacy
         * 4-float [BedRoi] via [BedQuad.fromRect].
         */
        fun resolveBedQuad(
            schemaVersion: Int,
            tlX: Float?,
            tlY: Float?,
            trX: Float?,
            trY: Float?,
            brX: Float?,
            brY: Float?,
            blX: Float?,
            blY: Float?,
            legacyLeft: Float?,
            legacyTop: Float?,
            legacyRight: Float?,
            legacyBottom: Float?
        ): BedQuad {
            if (schemaVersion >= SCHEMA_VERSION_QUAD &&
                tlX != null && tlY != null &&
                trX != null && trY != null &&
                brX != null && brY != null &&
                blX != null && blY != null
            ) {
                val candidate = BedQuad(
                    topLeft = Point2D(tlX.coerceIn(0f, 1f), tlY.coerceIn(0f, 1f)),
                    topRight = Point2D(trX.coerceIn(0f, 1f), trY.coerceIn(0f, 1f)),
                    bottomRight = Point2D(brX.coerceIn(0f, 1f), brY.coerceIn(0f, 1f)),
                    bottomLeft = Point2D(blX.coerceIn(0f, 1f), blY.coerceIn(0f, 1f))
                )
                if (candidate.isValid()) return candidate
            }

            if (legacyLeft != null || legacyTop != null || legacyRight != null || legacyBottom != null) {
                val left = (legacyLeft ?: 0f).coerceIn(0f, 1f)
                val top = (legacyTop ?: 0f).coerceIn(0f, 1f)
                val right = (legacyRight ?: 1f).coerceIn(left, 1f)
                val bottom = (legacyBottom ?: 1f).coerceIn(top, 1f)
                return BedQuad.fromRect(BedRoi(left = left, top = top, right = right, bottom = bottom))
            }

            return BedQuad.FULL_FRAME
        }

        fun normalizeRotationDegrees(degrees: Int): Int =
            when (((degrees % 360) + 360) % 360) {
                90 -> 90
                180 -> 180
                270 -> 270
                else -> 0
            }
    }
}

package karvat.app.camera

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import karvat.core.posture.BedRoi
import karvat.core.posture.CameraConfig
import karvat.core.posture.Vec3
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.cameraConfigDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "camera_config"
)

/** Persists bedside [CameraConfig] locally using Jetpack DataStore Preferences. */
class CameraConfigStore(private val context: Context) {

    /** Stream of saved [CameraConfig] values, falling back to safe defaults on first launch. */
    val configFlow: Flow<CameraConfig> = context.cameraConfigDataStore.data.map { prefs ->
        val rawLeft = (prefs[KEY_ROI_LEFT] ?: 0f).coerceIn(0f, 1f)
        val rawTop = (prefs[KEY_ROI_TOP] ?: 0f).coerceIn(0f, 1f)
        val rawRight = (prefs[KEY_ROI_RIGHT] ?: 1f).coerceIn(rawLeft, 1f)
        val rawBottom = (prefs[KEY_ROI_BOTTOM] ?: 1f).coerceIn(rawTop, 1f)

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

        CameraConfig(
            bedRoi = BedRoi(
                left = rawLeft,
                top = rawTop,
                right = rawRight,
                bottom = rawBottom
            ),
            extraRotationDeg = normalizeRotationDegrees(prefs[KEY_EXTRA_ROTATION_DEG] ?: 0),
            sideSign = if ((prefs[KEY_SIDE_SIGN] ?: 1) < 0) -1 else 1,
            reportLeftRight = prefs[KEY_REPORT_LEFT_RIGHT] ?: false,
            supineNormalRef = supineNormalRef
        )
    }

    /** Loads the current [CameraConfig] snapshot once. */
    suspend fun load(): CameraConfig = configFlow.first()

    /** Saves [config] atomically so calibration survives app restarts. */
    suspend fun save(config: CameraConfig) {
        context.cameraConfigDataStore.edit { prefs ->
            prefs[KEY_ROI_LEFT] = config.bedRoi.left
            prefs[KEY_ROI_TOP] = config.bedRoi.top
            prefs[KEY_ROI_RIGHT] = config.bedRoi.right
            prefs[KEY_ROI_BOTTOM] = config.bedRoi.bottom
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
        }
    }

    companion object {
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

        fun normalizeRotationDegrees(degrees: Int): Int =
            when (((degrees % 360) + 360) % 360) {
                90 -> 90
                180 -> 180
                270 -> 270
                else -> 0
            }
    }
}

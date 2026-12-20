package karvat.core.care

import karvat.core.posture.Point2D
import karvat.core.posture.Vec3
import kotlin.math.acos
import kotlin.math.hypot

/** Severity levels for operational problem alerts. */
enum class ProblemSeverity {
    INFO,
    WARNING,
    URGENT
}

/** Single caregiver action displayed on a problem banner or notification. */
enum class ProblemAction(val label: String) {
    RECALIBRATE("Recalibrate"),
    CHECK_VIEW("Check view"),
    VIEW_FINE_CONTINUE("View is fine, continue"),
    PLUG_IN("Plug in charger"),
    COOL_DOWN("Cool down")
}

/** Distinct operational problems monitored while Karvat watches the bed. */
enum class ProblemType(val mandatoryVoice: Boolean) {
    PHONE_MOVED(mandatoryVoice = true),
    PHONE_TILTED(mandatoryVoice = false),
    CAMERA_BLOCKED_DARK(mandatoryVoice = true),
    CAMERA_BLOCKED_PERSON(mandatoryVoice = true),
    NOT_CHARGING(mandatoryVoice = false),
    BATTERY_LOW(mandatoryVoice = false),
    BATTERY_URGENT(mandatoryVoice = false),
    TOO_HOT(mandatoryVoice = false),
    THERMAL_CRITICAL(mandatoryVoice = false)
}

/** Currently active problem shown as a banner and notification. */
data class ActiveProblem(
    val type: ProblemType,
    val severity: ProblemSeverity,
    val title: String,
    val voiceLine: String,
    val action: ProblemAction,
    val startedAtMs: Long,
    val lastNotifiedAtMs: Long,
    val mandatoryVoice: Boolean = type.mandatoryVoice
) {
    val viewLostReason: String?
        get() = when (type) {
            ProblemType.PHONE_MOVED -> "Phone was moved — please recalibrate"
            ProblemType.CAMERA_BLOCKED_DARK -> "Camera is covered or too dark"
            ProblemType.CAMERA_BLOCKED_PERSON -> "Someone is blocking the view of the patient"
            else -> null
        }
}

/** Discrete event emitted by [ProblemMonitor] for voice, notifications, and history logging. */
sealed class ProblemEvent {
    data class Raised(val problem: ActiveProblem, val isRepeat: Boolean) : ProblemEvent()
    data class Cleared(val type: ProblemType, val atMs: Long, val message: String) : ProblemEvent()
    data class LoggedOnly(val message: String, val atMs: Long) : ProblemEvent()
}

/**
 * Pure deterministic monitor for physical & device problems during bedside monitoring.
 *
 * WHY: The turning clock keeps running during every problem and alerts are never suppressed;
 * this class decides when to warn the caregiver, when to mark posture observations UNCLEAR
 * (`PHONE_MOVED`), and when problems auto-clear.
 */
class ProblemMonitor(
    private val demoMode: Boolean = false,
    private var calibratedGravity: Vec3? = null,
    private var calibratedTorsoCenter: Point2D? = null
) {
    private val activeProblems = LinkedHashMap<ProblemType, ActiveProblem>()

    // Phone motion / carry state
    private var strongMotionSinceMs: Long? = null
    private var carriedFlag = false
    private var stillSinceMs: Long? = null
    private var pendingCarryVerification = false
    private var lastGravity: Vec3? = null
    private var lastTorsoCenter: Point2D? = null
    private var softTiltSinceMs: Long? = null
    private var outsideBedSinceMs: Long? = null

    // Camera blocked state
    private var darkSinceMs: Long? = null
    private var personBlockedSinceMs: Long? = null

    // Charger / battery state
    private var notChargingReminded = false

    val currentProblems: List<ActiveProblem>
        get() = activeProblems.values.toList()

    val isPhoneMovedActive: Boolean
        get() = activeProblems.containsKey(ProblemType.PHONE_MOVED)

    val activeCameraBlockedReason: String?
        get() = activeProblems[ProblemType.CAMERA_BLOCKED_DARK]?.viewLostReason
            ?: activeProblems[ProblemType.CAMERA_BLOCKED_PERSON]?.viewLostReason

    /** Updates saved calibration baseline and clears any PHONE_MOVED / PHONE_TILTED warnings. */
    fun onCalibrationSaved(gravity: Vec3?, torsoCenter: Point2D?, atMs: Long): List<ProblemEvent> {
        calibratedGravity = gravity?.normalizedOrNull()
        calibratedTorsoCenter = torsoCenter
        lastGravity = calibratedGravity
        lastTorsoCenter = torsoCenter
        resetMotionTrackers()
        val events = mutableListOf<ProblemEvent>()
        clearProblem(ProblemType.PHONE_MOVED, atMs, "Camera recalibrated", events)
        clearProblem(ProblemType.PHONE_TILTED, atMs, "Camera recalibrated", events)
        return events
    }

    /** Caregiver confirms the current camera view is fine despite a move alert. */
    fun acknowledgePhoneMoved(atMs: Long): List<ProblemEvent> {
        // Adopt current pose/gravity as the new baseline so it does not immediately re-fire.
        if (lastGravity != null) calibratedGravity = lastGravity
        if (lastTorsoCenter != null) calibratedTorsoCenter = lastTorsoCenter
        resetMotionTrackers()
        val events = mutableListOf<ProblemEvent>()
        clearProblem(ProblemType.PHONE_MOVED, atMs, "View confirmed by caregiver", events)
        clearProblem(ProblemType.PHONE_TILTED, atMs, "View confirmed by caregiver", events)
        return events
    }

    /** Feeds one batched accelerometer / linear-acceleration / significant-motion sample. */
    fun onMotionSample(
        significantMotion: Boolean,
        linearAccelVariance: Float,
        gravity: Vec3?,
        atMs: Long
    ): List<ProblemEvent> {
        val events = mutableListOf<ProblemEvent>()
        val normalizedGravity = gravity?.normalizedOrNull()
        if (normalizedGravity != null) {
            lastGravity = normalizedGravity
        }

        val strongMotion = linearAccelVariance >= ProblemConfig.CARRIED_ACCEL_VARIANCE_THRESHOLD
        if (significantMotion) {
            carriedFlag = true
            pendingCarryVerification = true
            stillSinceMs = null
        }

        if (strongMotion) {
            val started = strongMotionSinceMs ?: atMs.also { strongMotionSinceMs = it }
            stillSinceMs = null
            if (atMs - started >= ProblemConfig.CARRIED_HOLD_MS) {
                carriedFlag = true
                pendingCarryVerification = true
            }
        } else {
            val started = strongMotionSinceMs
            if (started != null && atMs - started < ProblemConfig.BUMP_IGNORE_MAX_MS && !significantMotion) {
                // Short bump (< 2 s) without significant-motion trigger is ignored.
                strongMotionSinceMs = null
            } else {
                strongMotionSinceMs = null
            }

            if (pendingCarryVerification) {
                val stillStart = stillSinceMs ?: atMs.also { stillSinceMs = it }
                if (atMs - stillStart >= ProblemConfig.STILL_AFTER_CARRY_MS) {
                    evaluatePostCarryMove(normalizedGravity ?: lastGravity, atMs, events)
                    pendingCarryVerification = false
                    carriedFlag = false
                    stillSinceMs = null
                }
            }
        }

        // Tilt without carrying (only when not currently mid-carry verification).
        if (!pendingCarryVerification && !carriedFlag && normalizedGravity != null) {
            val tiltDeg = calibratedGravity?.let { tiltAngleDeg(it, normalizedGravity) }
            if (tiltDeg != null) {
                when {
                    tiltDeg > ProblemConfig.TILT_RECALIBRATE_DEG -> {
                        softTiltSinceMs = null
                        raiseOrRepeat(
                            type = ProblemType.PHONE_MOVED,
                            severity = ProblemSeverity.URGENT,
                            title = "Phone was moved — please recalibrate",
                            voiceLine = "Phone was moved — please recalibrate",
                            action = ProblemAction.RECALIBRATE,
                            atMs = atMs,
                            repeatMs = ProblemConfig.PHONE_MOVED_REPEAT_MS,
                            events = events
                        )
                    }
                    tiltDeg >= ProblemConfig.TILT_IGNORE_DEG -> {
                        val tStart = softTiltSinceMs ?: atMs.also { softTiltSinceMs = it }
                        if (atMs - tStart >= ProblemConfig.TILT_SOFT_HOLD_MS && !isPhoneMovedActive) {
                            raiseOrRepeat(
                                type = ProblemType.PHONE_TILTED,
                                severity = ProblemSeverity.WARNING,
                                title = "Phone tilted — please check the view",
                                voiceLine = "Phone tilted — please check the view",
                                action = ProblemAction.CHECK_VIEW,
                                atMs = atMs,
                                repeatMs = ProblemConfig.PHONE_TILTED_REPEAT_MS,
                                events = events
                            )
                        }
                    }
                    else -> {
                        softTiltSinceMs = null
                        clearProblem(ProblemType.PHONE_TILTED, atMs, "Phone level restored", events)
                    }
                }
            }
        }

        return events
    }

    /** Feeds per-frame in-memory luminance stats and person presence checks. */
    fun onFrameStats(
        meanLuma: Float,
        stdLuma: Float,
        hasAnyPerson: Boolean,
        patientInBed: Boolean,
        torsoCenter: Point2D?,
        atMs: Long
    ): List<ProblemEvent> {
        val events = mutableListOf<ProblemEvent>()
        if (torsoCenter != null) {
            lastTorsoCenter = torsoCenter
        }

        // Patient outside bed area for 30 s while a person is visible -> PHONE_MOVED.
        if (hasAnyPerson && !patientInBed && !isDarkOrFlat(meanLuma, stdLuma)) {
            val outStart = outsideBedSinceMs ?: atMs.also { outsideBedSinceMs = it }
            if (atMs - outStart >= ProblemConfig.OUTSIDE_BED_PERSON_VISIBLE_MS) {
                raiseOrRepeat(
                    type = ProblemType.PHONE_MOVED,
                    severity = ProblemSeverity.URGENT,
                    title = "Phone was moved — please recalibrate",
                    voiceLine = "Phone was moved — please recalibrate",
                    action = ProblemAction.RECALIBRATE,
                    atMs = atMs,
                    repeatMs = ProblemConfig.PHONE_MOVED_REPEAT_MS,
                    events = events
                )
            }
        } else {
            outsideBedSinceMs = null
        }

        val darkOrFlat = isDarkOrFlat(meanLuma, stdLuma)
        if (darkOrFlat) {
            personBlockedSinceMs = null
            val dStart = darkSinceMs ?: atMs.also { darkSinceMs = it }
            if (atMs - dStart >= ProblemConfig.BLOCKED_DARK_HOLD_MS) {
                clearProblem(ProblemType.CAMERA_BLOCKED_PERSON, atMs, "Switched to covered/dark alert", events)
                raiseOrRepeat(
                    type = ProblemType.CAMERA_BLOCKED_DARK,
                    severity = ProblemSeverity.URGENT,
                    title = "Camera is covered or too dark",
                    voiceLine = "Camera is covered or too dark",
                    action = ProblemAction.CHECK_VIEW,
                    atMs = atMs,
                    repeatMs = ProblemConfig.BLOCKED_REPEAT_MS,
                    events = events
                )
            }
        } else {
            darkSinceMs = null
            if (activeProblems.containsKey(ProblemType.CAMERA_BLOCKED_DARK)) {
                clearProblem(ProblemType.CAMERA_BLOCKED_DARK, atMs, "View is clear again", events)
            }

            // Person or object blocking the bed (not dark, no patient inside bed area).
            val viewBlockedByObjectOrBystander = !patientInBed
            if (viewBlockedByObjectOrBystander) {
                val holdMs = if (demoMode) {
                    ProblemConfig.BLOCKED_PERSON_HOLD_DEMO_MS
                } else {
                    ProblemConfig.BLOCKED_PERSON_HOLD_CARE_MS
                }
                val pStart = personBlockedSinceMs ?: atMs.also { personBlockedSinceMs = it }
                if (atMs - pStart >= holdMs) {
                    raiseOrRepeat(
                        type = ProblemType.CAMERA_BLOCKED_PERSON,
                        severity = ProblemSeverity.WARNING,
                        title = "Someone is blocking the view of the patient",
                        voiceLine = "Someone is blocking the view of the patient",
                        action = ProblemAction.CHECK_VIEW,
                        atMs = atMs,
                        repeatMs = ProblemConfig.BLOCKED_REPEAT_MS,
                        events = events
                    )
                }
            } else {
                personBlockedSinceMs = null
                if (activeProblems.containsKey(ProblemType.CAMERA_BLOCKED_PERSON)) {
                    clearProblem(ProblemType.CAMERA_BLOCKED_PERSON, atMs, "View is clear again", events)
                }
            }
        }

        return events
    }

    /** Evaluates charger connection and battery percentage bands. */
    fun onBatterySample(batteryPct: Int, isCharging: Boolean, atMs: Long): List<ProblemEvent> {
        val events = mutableListOf<ProblemEvent>()
        if (isCharging) {
            notChargingReminded = false
            clearProblem(ProblemType.NOT_CHARGING, atMs, "Charger connected", events)
            clearProblem(ProblemType.BATTERY_LOW, atMs, "Charger connected", events)
            clearProblem(ProblemType.BATTERY_URGENT, atMs, "Charger connected", events)
            return events
        }

        when {
            batteryPct <= ProblemConfig.BATTERY_URGENT_PCT -> {
                clearProblem(ProblemType.BATTERY_LOW, atMs, "Escalated to urgent battery", events)
                raiseOrRepeat(
                    type = ProblemType.BATTERY_URGENT,
                    severity = ProblemSeverity.URGENT,
                    title = "Battery critical ($batteryPct%) — plug in charger",
                    voiceLine = "Battery very low, $batteryPct percent. Plug in the charger now.",
                    action = ProblemAction.PLUG_IN,
                    atMs = atMs,
                    repeatMs = ProblemConfig.BATTERY_URGENT_REPEAT_MS,
                    events = events
                )
            }
            batteryPct <= ProblemConfig.BATTERY_LOW_PCT -> {
                clearProblem(ProblemType.BATTERY_URGENT, atMs, "Battery above urgent level", events)
                if (!activeProblems.containsKey(ProblemType.BATTERY_LOW)) {
                    raiseOrRepeat(
                        type = ProblemType.BATTERY_LOW,
                        severity = ProblemSeverity.WARNING,
                        title = "Battery low ($batteryPct%) — plug in charger",
                        voiceLine = "Battery is low at $batteryPct percent. Please plug in the charger.",
                        action = ProblemAction.PLUG_IN,
                        atMs = atMs,
                        repeatMs = null,
                        events = events
                    )
                }
            }
            else -> {
                clearProblem(ProblemType.BATTERY_LOW, atMs, "Battery above low level", events)
                clearProblem(ProblemType.BATTERY_URGENT, atMs, "Battery above urgent level", events)
                if (!notChargingReminded) {
                    notChargingReminded = true
                    raiseOrRepeat(
                        type = ProblemType.NOT_CHARGING,
                        severity = ProblemSeverity.INFO,
                        title = "Phone is not charging",
                        voiceLine = "Reminder: Karvat is running on battery. Plug in the charger for long monitoring.",
                        action = ProblemAction.PLUG_IN,
                        atMs = atMs,
                        repeatMs = null,
                        events = events
                    )
                }
            }
        }
        return events
    }

    /** Evaluates device thermal status and battery temperature. */
    fun onThermalSample(
        thermalLevel: ThermalLevel,
        batteryTempC: Float,
        atMs: Long
    ): List<ProblemEvent> {
        val events = mutableListOf<ProblemEvent>()
        val isCritical = thermalLevel == ThermalLevel.CRITICAL ||
            thermalLevel == ThermalLevel.EMERGENCY ||
            thermalLevel == ThermalLevel.SHUTDOWN
        val isHot = isCritical ||
            thermalLevel == ThermalLevel.SEVERE ||
            batteryTempC >= ProblemConfig.HOT_BATTERY_TEMP_C

        if (isCritical) {
            clearProblem(ProblemType.TOO_HOT, atMs, "Escalated to critical heat", events)
            raiseOrRepeat(
                type = ProblemType.THERMAL_CRITICAL,
                severity = ProblemSeverity.URGENT,
                title = "Phone is critically hot — cool it down now",
                voiceLine = "Phone is critically hot. Move it out of the sun and remove the case.",
                action = ProblemAction.COOL_DOWN,
                atMs = atMs,
                repeatMs = ProblemConfig.HOT_REPEAT_MS,
                events = events
            )
        } else if (isHot) {
            clearProblem(ProblemType.THERMAL_CRITICAL, atMs, "Thermal below critical", events)
            raiseOrRepeat(
                type = ProblemType.TOO_HOT,
                severity = ProblemSeverity.WARNING,
                title = "Phone is getting hot — move out of sun / remove case",
                voiceLine = "Phone is getting hot. Move it out of the sun or remove the case.",
                action = ProblemAction.COOL_DOWN,
                atMs = atMs,
                repeatMs = ProblemConfig.HOT_REPEAT_MS,
                events = events
            )
        } else if (batteryTempC < ProblemConfig.HOT_BATTERY_TEMP_CLEAR_C) {
            clearProblem(ProblemType.THERMAL_CRITICAL, atMs, "Phone temperature normal", events)
            clearProblem(ProblemType.TOO_HOT, atMs, "Phone temperature normal", events)
        }
        return events
    }

    private fun evaluatePostCarryMove(
        currentGravity: Vec3?,
        atMs: Long,
        events: MutableList<ProblemEvent>
    ) {
        val tiltChanged = if (calibratedGravity != null && currentGravity != null) {
            tiltAngleDeg(calibratedGravity!!, currentGravity) >= ProblemConfig.TILT_IGNORE_DEG
        } else {
            false
        }
        val torsoMoved = if (calibratedTorsoCenter != null && lastTorsoCenter != null) {
            val dx = lastTorsoCenter!!.x - calibratedTorsoCenter!!.x
            val dy = lastTorsoCenter!!.y - calibratedTorsoCenter!!.y
            hypot(dx, dy) >= ProblemConfig.TORSO_SHIFT_FRACTION
        } else {
            false
        }

        if (tiltChanged || torsoMoved) {
            softTiltSinceMs = null
            raiseOrRepeat(
                type = ProblemType.PHONE_MOVED,
                severity = ProblemSeverity.URGENT,
                title = "Phone was moved — please recalibrate",
                voiceLine = "Phone was moved — please recalibrate",
                action = ProblemAction.RECALIBRATE,
                atMs = atMs,
                repeatMs = ProblemConfig.PHONE_MOVED_REPEAT_MS,
                events = events
            )
        } else {
            events.add(ProblemEvent.LoggedOnly("Phone moved and placed back in position", atMs))
        }
    }

    private fun isDarkOrFlat(meanLuma: Float, stdLuma: Float): Boolean =
        meanLuma < ProblemConfig.DARK_MEAN_THRESHOLD || stdLuma < ProblemConfig.FLAT_STD_THRESHOLD

    private fun raiseOrRepeat(
        type: ProblemType,
        severity: ProblemSeverity,
        title: String,
        voiceLine: String,
        action: ProblemAction,
        atMs: Long,
        repeatMs: Long?,
        events: MutableList<ProblemEvent>
    ) {
        val existing = activeProblems[type]
        if (existing == null) {
            val problem = ActiveProblem(
                type = type,
                severity = severity,
                title = title,
                voiceLine = voiceLine,
                action = action,
                startedAtMs = atMs,
                lastNotifiedAtMs = atMs
            )
            activeProblems[type] = problem
            events.add(ProblemEvent.Raised(problem, isRepeat = false))
        } else if (repeatMs != null && atMs - existing.lastNotifiedAtMs >= repeatMs) {
            val updated = existing.copy(
                severity = severity,
                title = title,
                voiceLine = voiceLine,
                lastNotifiedAtMs = atMs
            )
            activeProblems[type] = updated
            events.add(ProblemEvent.Raised(updated, isRepeat = true))
        }
    }

    private fun clearProblem(
        type: ProblemType,
        atMs: Long,
        message: String,
        events: MutableList<ProblemEvent>
    ) {
        if (activeProblems.remove(type) != null) {
            events.add(ProblemEvent.Cleared(type, atMs, message))
        }
    }

    private fun resetMotionTrackers() {
        strongMotionSinceMs = null
        carriedFlag = false
        stillSinceMs = null
        pendingCarryVerification = false
        softTiltSinceMs = null
        outsideBedSinceMs = null
    }

    companion object {
        /** Computes the angle in degrees between two gravity vectors. */
        fun tiltAngleDeg(a: Vec3, b: Vec3): Float {
            val na = a.normalizedOrNull() ?: return 0f
            val nb = b.normalizedOrNull() ?: return 0f
            val dot = (na.x * nb.x + na.y * nb.y + na.z * nb.z).coerceIn(-1f, 1f)
            return Math.toDegrees(acos(dot.toDouble())).toFloat()
        }

        private fun Vec3.normalizedOrNull(): Vec3? {
            val len = hypot(hypot(x.toDouble(), y.toDouble()), z.toDouble()).toFloat()
            if (len < 1e-4f) return null
            return Vec3(x / len, y / len, z / len)
        }
    }
}

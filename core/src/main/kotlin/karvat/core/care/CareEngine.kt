package karvat.core.care

import karvat.core.model.CarePlan
import karvat.core.model.Posture
import karvat.core.model.PostureObservation
import karvat.core.temporal.Debouncer
import karvat.core.temporal.SegmentTracker
import karvat.core.temporal.UnclearSignal
import karvat.core.temporal.UnclearTracker
import karvat.core.time.Clock
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Fail-safe deterministic state machine turning posture observations and clock ticks
 * into turning schedules, alerts, and auditable care events.
 */
class CareEngine(
    private val clock: Clock,
    private val plan: CarePlan,
    initialState: CareState? = null,
    private val turnConfirmationMode: TurnConfirmationMode = TurnConfirmationMode.ASK_CAREGIVER
) {
    constructor(
        clock: Clock,
        plan: CarePlan,
        savedLastConfirmedAt: Long,
        savedPosture: Posture = Posture.SUPINE,
        turnConfirmationMode: TurnConfirmationMode = TurnConfirmationMode.ASK_CAREGIVER
    ) : this(
        clock = clock,
        plan = plan,
        initialState = CareState(
            type = CareStateType.MONITORING,
            currentPosture = savedPosture,
            lastConfirmedAt = savedLastConfirmedAt,
            dueAt = savedLastConfirmedAt + intervalMsFor(plan),
            demoMode = plan.demoMode,
            activeSegmentPosture = savedPosture,
            activeSegmentStartedAt = savedLastConfirmedAt
        ),
        turnConfirmationMode = turnConfirmationMode
    )

    private val debouncer = Debouncer(
        n = CareConfig.DEBOUNCE_BURST_WINDOW,
        k = CareConfig.DEBOUNCE_BURST_QUORUM,
        holdMs = if (plan.demoMode) CareConfig.TURN_HOLD_MS_DEMO else CareConfig.TURN_HOLD_MS_CARE
    )

    private val unclearTracker = UnclearTracker(
        windowSize = CareConfig.UNCLEAR_WINDOW,
        ratio = CareConfig.UNCLEAR_RATIO,
        limitMs = if (plan.demoMode) CareConfig.UNCLEAR_LIMIT_DEMO else CareConfig.UNCLEAR_LIMIT_CARE
    )

    private val segmentTracker = SegmentTracker(
        initialPosture = initialState?.currentPosture ?: Posture.UNCLEAR,
        initialStartedAtMs = initialState?.lastConfirmedAt ?: 0L
    )

    private val _state = MutableStateFlow(restoreInitialState(initialState))
    val state: StateFlow<CareState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<CareEvent>(
        replay = 0,
        extraBufferCapacity = EVENT_BUFFER_CAPACITY,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val events: SharedFlow<CareEvent> = _events.asSharedFlow()

    private var preChangeStateType: CareStateType = CareStateType.MONITORING
    private var preViewLostStateType: CareStateType = CareStateType.MONITORING
    private var preChangeSegmentPosture: Posture = initialState?.currentPosture ?: Posture.UNCLEAR
    private var preChangeSegmentStartedAtMs: Long = initialState?.lastConfirmedAt ?: 0L
    private var preChangeDurationMs: Long = 0L
    private var preAutoResetSnapshot: PreAutoResetSnapshot? = null
    private var autoConfirmedForPendingChange = false
    private var changeDetectedAt: Long? = null
    private var lastAlertAt: Long? = null
    private var snoozeCount: Int = initialState?.snoozeCount ?: 0
    private var snoozeTotalMs: Long = initialState?.snoozeTotalMs ?: 0L
    private var snoozeTotalBeforeCurrentMs: Long = initialState?.snoozeTotalMs ?: 0L
    private var snoozeStartedAtMs: Long? = null
    private var snoozeEndedAtMs: Long? = null
    private var missedRecordedForInterval = false
    private var suppressedPosture: Posture? = null
    private var suppressedAtMs: Long = 0L
    private var invalidStreakStartMs: Long? = null

    private data class PreAutoResetSnapshot(
        val stateType: CareStateType,
        val currentPosture: Posture,
        val lastConfirmedAt: Long,
        val dueAt: Long,
        val alertLevel: Int,
        val snoozedUntil: Long?,
        val lastAlertAt: Long?,
        val missedRecordedForInterval: Boolean,
        val segmentPosture: Posture,
        val segmentStartedAtMs: Long
    )

    /** Starts bedside monitoring from [initialPosture] and sets the first turning deadline. */
    fun start(initialPosture: Posture) {
        require(initialPosture.isValid) { "Initial posture must be valid, got $initialPosture" }
        val now = clock.now()
        when (_state.value.type) {
            CareStateType.SETUP,
            CareStateType.CALIBRATING,
            CareStateType.MONITORING,
            CareStateType.DUE,
            CareStateType.CHANGE_DETECTED,
            CareStateType.VIEW_LOST,
            CareStateType.PAUSED -> {
                debouncer.reset()
                unclearTracker.reset()
                segmentTracker.update(initialPosture, now)
                changeDetectedAt = null
                lastAlertAt = null
                missedRecordedForInterval = false
                clearSuppression()
                preChangeStateType = CareStateType.MONITORING
                preViewLostStateType = CareStateType.MONITORING
                preAutoResetSnapshot = null
                autoConfirmedForPendingChange = false
                resetSnoozeTracking()
                preChangeSegmentPosture = initialPosture
                preChangeSegmentStartedAtMs = now
                preChangeDurationMs = 0L
                _state.value = CareState(
                    type = CareStateType.MONITORING,
                    currentPosture = initialPosture,
                    detectedPosture = null,
                    suggestedSide = null,
                    lastConfirmedAt = now,
                    dueAt = now + intervalMs(),
                    alertLevel = 0,
                    snoozedUntil = null,
                    timeInPositionMs = 0L,
                    demoMode = plan.demoMode,
                    activeSegmentPosture = initialPosture,
                    activeSegmentStartedAt = now,
                    isAutoTurnPendingConfirm = false
                )
            }
        }
    }

    /** Processes one classified posture frame without ever resetting the turning clock automatically. */
    fun onObservation(o: PostureObservation) {
        val current = _state.value
        updateInvalidStreakForSuppression(o)
        when (current.type) {
            CareStateType.SETUP,
            CareStateType.PAUSED -> Unit

            CareStateType.CHANGE_DETECTED -> {
                if (turnConfirmationMode == TurnConfirmationMode.AUTOMATIC && !autoConfirmedForPendingChange) {
                    val stablePosture = debouncer.offer(o)
                    val detected = current.detectedPosture
                    if (stablePosture != null &&
                        detected != null &&
                        stablePosture == detected &&
                        canAutoConfirm(o, detected, current.currentPosture)
                    ) {
                        applyAutoResetForPendingChange(detected, o.timeMs)
                    }
                }
            }

            CareStateType.CALIBRATING -> {
                val stablePosture = debouncer.offer(o)
                val signal = unclearTracker.offer(o, stablePosture)
                if (signal == UnclearSignal.VIEW_LOST) {
                    preViewLostStateType = CareStateType.MONITORING
                    _state.value = current.copy(
                        type = CareStateType.VIEW_LOST,
                        timeInPositionMs = segmentTracker.timeInPosition(o.timeMs),
                        viewLostReason = null
                    )
                    emitEvent(CareEvent.ViewLost(o.timeMs))
                    return
                }
                if (stablePosture != null) {
                    if (stablePosture == current.currentPosture) {
                        val targetType = if (isDue(o.timeMs)) CareStateType.DUE else CareStateType.MONITORING
                        _state.value = current.copy(
                            type = targetType,
                            timeInPositionMs = segmentTracker.timeInPosition(o.timeMs),
                            viewLostReason = null
                        )
                    } else if (!shouldSuppressChange(o.timeMs, stablePosture)) {
                        enterChangeDetected(
                            fromState = if (isDue(o.timeMs)) CareStateType.DUE else CareStateType.MONITORING,
                            detected = stablePosture,
                            suggestedSide = resolvedSuggestedSide(stablePosture, o.suggestedSide),
                            observation = o
                        )
                    }
                } else {
                    updateTurnSeenStage(o, current)
                }
            }

            CareStateType.MONITORING,
            CareStateType.DUE -> {
                val stablePosture = debouncer.offer(o)
                val signal = unclearTracker.offer(o, stablePosture)
                // Do not let a brief burst of UNCLEAR frames mid-turn trigger VIEW_LOST;
                // UnclearTracker enforces the full time limit separately.
                if (signal == UnclearSignal.VIEW_LOST && current.turnStage != TurnStage.TURN_SEEN) {
                    preViewLostStateType = current.type
                    _state.value = current.copy(
                        type = CareStateType.VIEW_LOST,
                        timeInPositionMs = segmentTracker.timeInPosition(o.timeMs),
                        viewLostReason = null,
                        turnStage = TurnStage.WATCHING,
                        seenPosture = null
                    )
                    emitEvent(CareEvent.ViewLost(o.timeMs))
                    return
                }
                if (stablePosture != null &&
                    stablePosture != current.currentPosture &&
                    !shouldSuppressChange(o.timeMs, stablePosture)
                ) {
                    enterChangeDetected(
                        fromState = current.type,
                        detected = stablePosture,
                        suggestedSide = resolvedSuggestedSide(stablePosture, o.suggestedSide),
                        observation = o
                    )
                } else {
                    updateTurnSeenStage(o, current)
                }
            }

            CareStateType.VIEW_LOST -> {
                val stablePosture = debouncer.offer(o)
                val signal = unclearTracker.offer(o, stablePosture)
                if (signal == UnclearSignal.VIEW_RESTORED && stablePosture != null) {
                    emitEvent(CareEvent.ViewRestored(o.timeMs))
                    if (stablePosture == current.currentPosture) {
                        val restoredType = if (isDue(o.timeMs)) CareStateType.DUE else preViewLostStateType
                        _state.value = current.copy(
                            type = restoredType,
                            timeInPositionMs = segmentTracker.timeInPosition(o.timeMs),
                            viewLostReason = null
                        )
                    } else if (!shouldSuppressChange(o.timeMs, stablePosture)) {
                        val baseline = if (isDue(o.timeMs)) CareStateType.DUE else preViewLostStateType
                        enterChangeDetected(
                            fromState = baseline,
                            detected = stablePosture,
                            suggestedSide = resolvedSuggestedSide(stablePosture, o.suggestedSide),
                            observation = o
                        )
                    } else {
                        val restoredType = if (isDue(o.timeMs)) CareStateType.DUE else preViewLostStateType
                        _state.value = current.copy(
                            type = restoredType,
                            timeInPositionMs = segmentTracker.timeInPosition(o.timeMs),
                            viewLostReason = null
                        )
                    }
                }
            }
        }
    }

    /** Advances timers, alert ladder, missed-turn logging, and confirmation timeouts using [clock]. */
    fun onTick() {
        val now = clock.now()
        val current = _state.value
        when (current.type) {
            CareStateType.SETUP,
            CareStateType.PAUSED -> Unit

            CareStateType.CALIBRATING,
            CareStateType.MONITORING,
            CareStateType.DUE,
            CareStateType.VIEW_LOST -> {
                evaluateAlertsAndMissed(now)
            }

            CareStateType.CHANGE_DETECTED -> {
                val detectedAt = changeDetectedAt
                if (detectedAt != null && now - detectedAt >= confirmTimeoutMs()) {
                    if (autoConfirmedForPendingChange) {
                        // Automatic turn stands when unanswered: keep reset clock and AUTO_DETECTED record.
                        changeDetectedAt = null
                        preAutoResetSnapshot = null
                        autoConfirmedForPendingChange = false
                        debouncer.reset()
                        _state.value = current.copy(
                            type = CareStateType.MONITORING,
                            detectedPosture = null,
                            suggestedSide = null,
                            timeInPositionMs = segmentTracker.timeInPosition(now),
                            activeSegmentPosture = segmentTracker.currentPosture,
                            activeSegmentStartedAt = segmentTracker.startedAtMs,
                            isAutoTurnPendingConfirm = false
                        )
                        evaluateAlertsAndMissed(now)
                    } else {
                        val detected = current.detectedPosture ?: current.currentPosture
                        emitEvent(
                            CareEvent.TurnRecorded(
                                evidence = Evidence.DETECTED_UNCONFIRMED,
                                from = current.currentPosture,
                                to = detected,
                                at = now,
                                dueAt = current.dueAt,
                                onTime = false,
                                previousDurationMs = preChangeDurationMs
                            )
                        )
                        restorePreChangeSegment()
                        changeDetectedAt = null
                        suppressRePrompt(detected, now)
                        debouncer.reset()
                        val returnedType = if (isDue(now)) CareStateType.DUE else preChangeStateType
                        _state.value = current.copy(
                            type = returnedType,
                            detectedPosture = null,
                            suggestedSide = null,
                            timeInPositionMs = segmentTracker.timeInPosition(now),
                            activeSegmentPosture = segmentTracker.currentPosture,
                            activeSegmentStartedAt = segmentTracker.startedAtMs,
                            isAutoTurnPendingConfirm = false
                        )
                        evaluateAlertsAndMissed(now)
                    }
                } else {
                    evaluateAlertsAndMissed(now)
                }
            }
        }
    }

    /** Caregiver confirms a detected posture change (optionally overriding [side]), resetting the clock. */
    fun confirm(side: Posture? = null) {
        val current = _state.value
        when (current.type) {
            CareStateType.CHANGE_DETECTED -> {
                val targetPosture = side ?: current.detectedPosture ?: return
                require(targetPosture.isValid) { "Confirmed posture must be valid, got $targetPosture" }
                val now = clock.now()
                val snapshot = preAutoResetSnapshot
                if (autoConfirmedForPendingChange && snapshot != null) {
                    // Upgrade AUTO_DETECTED to VERIFIED without resetting the clock a second time.
                    val onTime = current.lastConfirmedAt <= snapshot.dueAt + graceMs()
                    emitEvent(
                        CareEvent.TurnRecorded(
                            evidence = Evidence.VERIFIED,
                            from = snapshot.currentPosture,
                            to = targetPosture,
                            at = current.lastConfirmedAt,
                            dueAt = snapshot.dueAt,
                            onTime = onTime,
                            previousDurationMs = preChangeDurationMs
                        )
                    )
                    changeDetectedAt = null
                    preAutoResetSnapshot = null
                    autoConfirmedForPendingChange = false
                    debouncer.reset()
                    if (segmentTracker.currentPosture != targetPosture) {
                        segmentTracker.update(targetPosture, current.lastConfirmedAt)
                    }
                    _state.value = current.copy(
                        type = CareStateType.MONITORING,
                        currentPosture = targetPosture,
                        detectedPosture = null,
                        suggestedSide = null,
                        timeInPositionMs = segmentTracker.timeInPosition(now),
                        activeSegmentPosture = segmentTracker.currentPosture,
                        activeSegmentStartedAt = segmentTracker.startedAtMs,
                        isAutoTurnPendingConfirm = false
                    )
                } else {
                    val onTime = now <= current.dueAt + graceMs()
                    emitEvent(
                        CareEvent.TurnRecorded(
                            evidence = Evidence.VERIFIED,
                            from = current.currentPosture,
                            to = targetPosture,
                            at = now,
                            dueAt = current.dueAt,
                            onTime = onTime,
                            previousDurationMs = preChangeDurationMs
                        )
                    )
                    if (shouldResetClock(Evidence.VERIFIED)) {
                        applyClockReset(targetPosture, now)
                    }
                }
            }

            CareStateType.SETUP,
            CareStateType.CALIBRATING,
            CareStateType.MONITORING,
            CareStateType.DUE,
            CareStateType.VIEW_LOST,
            CareStateType.PAUSED -> Unit
        }
    }

    /** Caregiver rejects a detected posture change; the clock and current posture do not reset. */
    fun reject() {
        val current = _state.value
        when (current.type) {
            CareStateType.CHANGE_DETECTED -> {
                val now = clock.now()
                val snapshot = preAutoResetSnapshot
                if (autoConfirmedForPendingChange && snapshot != null) {
                    val rejectedPosture = current.detectedPosture ?: current.currentPosture
                    emitEvent(
                        CareEvent.TurnRecorded(
                            evidence = Evidence.REJECTED,
                            from = snapshot.currentPosture,
                            to = rejectedPosture,
                            at = now,
                            dueAt = snapshot.dueAt,
                            onTime = false,
                            previousDurationMs = preChangeDurationMs
                        )
                    )
                    // UNDO automatic reset exactly: restore previous dueAt, alert level, posture & segment.
                    segmentTracker.update(snapshot.segmentPosture, snapshot.segmentStartedAtMs)
                    lastAlertAt = snapshot.lastAlertAt
                    missedRecordedForInterval = snapshot.missedRecordedForInterval
                    preAutoResetSnapshot = null
                    autoConfirmedForPendingChange = false
                    changeDetectedAt = null
                    suppressRePrompt(rejectedPosture, now)
                    debouncer.reset()
                    val returnedType = if (now >= snapshot.dueAt) CareStateType.DUE else snapshot.stateType
                    _state.value = CareState(
                        type = returnedType,
                        currentPosture = snapshot.currentPosture,
                        detectedPosture = null,
                        suggestedSide = null,
                        lastConfirmedAt = snapshot.lastConfirmedAt,
                        dueAt = snapshot.dueAt,
                        alertLevel = snapshot.alertLevel,
                        snoozedUntil = snapshot.snoozedUntil,
                        timeInPositionMs = segmentTracker.timeInPosition(now),
                        demoMode = plan.demoMode,
                        activeSegmentPosture = segmentTracker.currentPosture,
                        activeSegmentStartedAt = segmentTracker.startedAtMs,
                        isAutoTurnPendingConfirm = false
                    )
                } else {
                    val rejectedPosture = current.detectedPosture ?: current.currentPosture
                    emitEvent(
                        CareEvent.TurnRecorded(
                            evidence = Evidence.REJECTED,
                            from = current.currentPosture,
                            to = rejectedPosture,
                            at = now,
                            dueAt = current.dueAt,
                            onTime = false,
                            previousDurationMs = preChangeDurationMs
                        )
                    )
                    restorePreChangeSegment()
                    changeDetectedAt = null
                    suppressRePrompt(rejectedPosture, now)
                    debouncer.reset()
                    val returnedType = if (isDue(now)) CareStateType.DUE else preChangeStateType
                    _state.value = current.copy(
                        type = returnedType,
                        detectedPosture = null,
                        suggestedSide = null,
                        timeInPositionMs = segmentTracker.timeInPosition(now),
                        activeSegmentPosture = segmentTracker.currentPosture,
                        activeSegmentStartedAt = segmentTracker.startedAtMs,
                        isAutoTurnPendingConfirm = false
                    )
                }
            }

            CareStateType.SETUP,
            CareStateType.CALIBRATING,
            CareStateType.MONITORING,
            CareStateType.DUE,
            CareStateType.VIEW_LOST,
            CareStateType.PAUSED -> Unit
        }
    }

    /** Caregiver logs a turn manually from any active monitoring state, resetting the clock. */
    fun manualTurn(side: Posture) {
        require(side.isValid) { "Manual turn posture must be valid, got $side" }
        val current = _state.value
        when (current.type) {
            CareStateType.MONITORING,
            CareStateType.DUE,
            CareStateType.CHANGE_DETECTED,
            CareStateType.VIEW_LOST,
            CareStateType.CALIBRATING -> {
                val now = clock.now()
                val onTime = now <= current.dueAt + graceMs()
                emitEvent(
                    CareEvent.TurnRecorded(
                        evidence = Evidence.CAREGIVER_ONLY,
                        from = current.currentPosture,
                        to = side,
                        at = now,
                        dueAt = current.dueAt,
                        onTime = onTime
                    )
                )
                if (shouldResetClock(Evidence.CAREGIVER_ONLY)) {
                    applyClockReset(side, now)
                }
            }

            CareStateType.SETUP,
            CareStateType.PAUSED -> Unit
        }
    }

    /**
     * Delays upcoming alerts by [minutes] only when a reminder is active (`DUE` with `alertLevel >= 1`).
     * Returns `false` and does nothing if not due or if the snooze cap has been reached.
     */
    fun snooze(minutes: Int): Boolean {
        require(minutes > 0) { "Snooze minutes must be positive, got $minutes" }
        return snoozeForMs(minutes * CareConfig.MS_PER_MINUTE)
    }

    /**
     * Delays upcoming alerts by [durationMs] only when `DUE` with `alertLevel >= 1`.
     * Enforces max 2 snoozes and max cumulative duration per overdue cycle; choosing again
     * replaces the active snooze from `now` (capped to the remaining total budget).
     */
    fun snoozeForMs(durationMs: Long): Boolean {
        require(durationMs > 0L) { "Snooze duration must be positive, got $durationMs" }
        val current = _state.value
        if (!current.canSnooze()) {
            return false
        }
        val now = clock.now()
        val maxTotal = snoozeMaxTotalMs()
        val isReplacingActive = current.snoozedUntil != null && now < current.snoozedUntil

        if (snoozeCount >= CareConfig.SNOOZE_MAX_COUNT) {
            _state.value = current.copy(isSnoozeLimitReached = true)
            return false
        }

        val usedBeforeThis = if (isReplacingActive) {
            val started = snoozeStartedAtMs ?: now
            val elapsedInCurrent = (now - started).coerceAtLeast(0L)
            (snoozeTotalBeforeCurrentMs + elapsedInCurrent).coerceAtMost(maxTotal)
        } else {
            snoozeTotalMs.coerceAtMost(maxTotal)
        }
        val remainingBudget = (maxTotal - usedBeforeThis).coerceAtLeast(0L)
        if (remainingBudget <= 0L) {
            _state.value = current.copy(isSnoozeLimitReached = true)
            return false
        }

        val effectiveMs = minOf(durationMs, remainingBudget)
        val until = now + effectiveMs
        snoozeCount++
        snoozeTotalBeforeCurrentMs = usedBeforeThis
        snoozeStartedAtMs = now
        snoozeTotalMs = usedBeforeThis + effectiveMs
        snoozeEndedAtMs = null

        val limitReached = snoozeCount >= CareConfig.SNOOZE_MAX_COUNT || snoozeTotalMs >= maxTotal
        _state.value = current.copy(
            snoozedUntil = until,
            snoozeCount = snoozeCount,
            snoozeTotalMs = snoozeTotalMs,
            isSnoozeLimitReached = limitReached
        )
        val approxMin = ((effectiveMs + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
        emitEvent(CareEvent.Snoozed(min = approxMin, at = now, durationMs = effectiveMs, untilMs = until))
        return true
    }

    /**
     * Cancels an active snooze and immediately re-alerts at the SAME alert level
     * without jumping levels or resetting the turning clock.
     */
    fun cancelSnooze(): Boolean {
        val current = _state.value
        val activeUntil = current.snoozedUntil ?: return false
        val now = clock.now()
        if (now >= activeUntil) return false

        val started = snoozeStartedAtMs
        if (started != null) {
            val elapsed = (now - started).coerceAtLeast(0L)
            snoozeTotalMs = (snoozeTotalBeforeCurrentMs + elapsed).coerceAtMost(snoozeMaxTotalMs())
        }
        snoozeStartedAtMs = null
        snoozeEndedAtMs = now
        lastAlertAt = now

        val levelToRealert = current.alertLevel.coerceAtLeast(1)
        val limitReached = snoozeCount >= CareConfig.SNOOZE_MAX_COUNT || snoozeTotalMs >= snoozeMaxTotalMs()
        _state.value = current.copy(
            snoozedUntil = null,
            alertLevel = levelToRealert,
            snoozeTotalMs = snoozeTotalMs,
            isSnoozeLimitReached = limitReached
        )
        emitEvent(CareEvent.AlertFired(level = levelToRealert, at = now))
        return true
    }

    /** Clears active snooze and per-cycle counters (used by recalibrate/switch/confirm/pause). */
    fun clearSnooze() {
        resetSnoozeTracking()
        _state.value = _state.value.copy(
            snoozedUntil = null,
            snoozeCount = 0,
            snoozeTotalMs = 0L,
            isSnoozeLimitReached = false
        )
    }

    /**
     * Marks the view lost due to an external hardware/thermal failure (e.g. "Camera busy",
     * "Camera unavailable", or "Paused: phone hot") without ever resetting the turning clock.
     */
    fun onSourceFailure(reason: String) {
        val current = _state.value
        when (current.type) {
            CareStateType.CALIBRATING,
            CareStateType.MONITORING,
            CareStateType.DUE -> {
                val now = clock.now()
                preViewLostStateType = if (current.type == CareStateType.CALIBRATING) {
                    CareStateType.MONITORING
                } else {
                    current.type
                }
                debouncer.reset()
                unclearTracker.markViewLost()
                _state.value = current.copy(
                    type = CareStateType.VIEW_LOST,
                    timeInPositionMs = segmentTracker.timeInPosition(now),
                    viewLostReason = reason
                )
                emitEvent(CareEvent.ViewLost(at = now, reason = reason))
            }

            CareStateType.VIEW_LOST -> {
                debouncer.reset()
                unclearTracker.markViewLost()
                if (current.viewLostReason != reason) {
                    val now = clock.now()
                    _state.value = current.copy(viewLostReason = reason)
                    emitEvent(CareEvent.ViewLost(at = now, reason = reason))
                }
            }

            CareStateType.SETUP,
            CareStateType.CHANGE_DETECTED,
            CareStateType.PAUSED -> Unit
        }
    }

    /** Pauses bedside monitoring while preserving the turning schedule. */
    @JvmOverloads
    fun pause(reason: String? = null) {
        val current = _state.value
        when (current.type) {
            CareStateType.CALIBRATING,
            CareStateType.MONITORING,
            CareStateType.DUE,
            CareStateType.CHANGE_DETECTED,
            CareStateType.VIEW_LOST -> {
                val now = clock.now()
                changeDetectedAt = null
                resetSnoozeTracking()
                _state.value = current.copy(
                    type = CareStateType.PAUSED,
                    detectedPosture = null,
                    suggestedSide = null,
                    snoozedUntil = null,
                    snoozeCount = 0,
                    snoozeTotalMs = 0L,
                    isSnoozeLimitReached = false,
                    timeInPositionMs = segmentTracker.timeInPosition(now),
                    viewLostReason = null
                )
                emitEvent(CareEvent.Paused(now, reason))
            }

            CareStateType.SETUP,
            CareStateType.PAUSED -> Unit
        }
    }

    /** Resumes from [CareStateType.PAUSED] into [CareStateType.CALIBRATING] without resetting the clock. */
    fun resume() {
        val current = _state.value
        when (current.type) {
            CareStateType.PAUSED -> {
                val now = clock.now()
                debouncer.reset()
                unclearTracker.reset()
                _state.value = current.copy(
                    type = CareStateType.CALIBRATING,
                    timeInPositionMs = segmentTracker.timeInPosition(now)
                )
                emitEvent(CareEvent.Resumed(now))
            }

            CareStateType.SETUP,
            CareStateType.CALIBRATING,
            CareStateType.MONITORING,
            CareStateType.DUE,
            CareStateType.CHANGE_DETECTED,
            CareStateType.VIEW_LOST -> Unit
        }
    }

    private fun enterChangeDetected(
        fromState: CareStateType,
        detected: Posture,
        suggestedSide: Posture?,
        observation: PostureObservation
    ) {
        val atMs = observation.timeMs
        val current = _state.value
        val previousPosture = current.currentPosture
        preChangeStateType = fromState
        preChangeSegmentPosture = segmentTracker.currentPosture
        preChangeSegmentStartedAtMs = segmentTracker.startedAtMs
        preChangeDurationMs = segmentTracker.timeInPosition(atMs)
        preAutoResetSnapshot = null
        autoConfirmedForPendingChange = false
        changeDetectedAt = atMs

        // Immediately start a new position segment for the detected posture in both modes.
        segmentTracker.update(detected, atMs)

        val autoConfirmed = canAutoConfirm(observation, detected, previousPosture)
        if (autoConfirmed) {
            preAutoResetSnapshot = PreAutoResetSnapshot(
                stateType = fromState,
                currentPosture = previousPosture,
                lastConfirmedAt = current.lastConfirmedAt,
                dueAt = current.dueAt,
                alertLevel = current.alertLevel,
                snoozedUntil = current.snoozedUntil,
                lastAlertAt = lastAlertAt,
                missedRecordedForInterval = missedRecordedForInterval,
                segmentPosture = preChangeSegmentPosture,
                segmentStartedAtMs = preChangeSegmentStartedAtMs
            )
            autoConfirmedForPendingChange = true
            val onTime = atMs <= current.dueAt + graceMs()
            lastAlertAt = null
            missedRecordedForInterval = false
            _state.value = CareState(
                type = CareStateType.CHANGE_DETECTED,
                currentPosture = detected,
                detectedPosture = detected,
                suggestedSide = suggestedSide,
                lastConfirmedAt = atMs,
                dueAt = atMs + intervalMs(),
                alertLevel = 0,
                snoozedUntil = null,
                timeInPositionMs = 0L,
                demoMode = plan.demoMode,
                viewLostReason = null,
                activeSegmentPosture = detected,
                activeSegmentStartedAt = atMs,
                isAutoTurnPendingConfirm = true,
                turnStage = TurnStage.TURN_COUNTED,
                seenPosture = null,
                turnCancelledPosture = null
            )
            emitEvent(
                CareEvent.ChangeDetected(
                    to = detected,
                    at = atMs,
                    suggestedSide = suggestedSide,
                    from = previousPosture,
                    previousDurationMs = preChangeDurationMs,
                    autoConfirmed = true,
                    dueAt = current.dueAt,
                    onTime = onTime
                )
            )
            emitEvent(
                CareEvent.TurnRecorded(
                    evidence = Evidence.AUTO_DETECTED,
                    from = previousPosture,
                    to = detected,
                    at = atMs,
                    dueAt = current.dueAt,
                    onTime = onTime,
                    previousDurationMs = preChangeDurationMs
                )
            )
        } else {
            _state.value = current.copy(
                type = CareStateType.CHANGE_DETECTED,
                detectedPosture = detected,
                suggestedSide = suggestedSide,
                timeInPositionMs = 0L,
                viewLostReason = null,
                activeSegmentPosture = detected,
                activeSegmentStartedAt = atMs,
                isAutoTurnPendingConfirm = false,
                turnStage = TurnStage.TURN_COUNTED,
                seenPosture = null,
                turnCancelledPosture = null
            )
            emitEvent(
                CareEvent.ChangeDetected(
                    to = detected,
                    at = atMs,
                    suggestedSide = suggestedSide,
                    from = previousPosture,
                    previousDurationMs = preChangeDurationMs,
                    autoConfirmed = false,
                    dueAt = current.dueAt,
                    onTime = false
                )
            )
        }
    }

    private fun updateTurnSeenStage(o: PostureObservation, current: CareState) {
        val candidate = debouncer.currentCandidate()
        if (candidate != null &&
            candidate.isValid &&
            candidate != current.currentPosture &&
            o.confidence >= CareConfig.TURN_SEEN_MIN_CONFIDENCE &&
            !shouldSuppressChange(o.timeMs, candidate)
        ) {
            if (current.turnStage != TurnStage.TURN_SEEN || current.seenPosture != candidate) {
                _state.value = current.copy(
                    turnStage = TurnStage.TURN_SEEN,
                    seenPosture = candidate,
                    turnCancelledPosture = null
                )
                emitEvent(CareEvent.TurnSeen(to = candidate, at = o.timeMs))
            }
        } else if (current.turnStage == TurnStage.TURN_SEEN && candidate == current.currentPosture) {
            _state.value = current.copy(
                turnStage = TurnStage.TURN_CANCELLED,
                seenPosture = null,
                turnCancelledPosture = current.currentPosture
            )
            emitEvent(CareEvent.TurnCancelled(backTo = current.currentPosture, at = o.timeMs))
        }
    }

    private fun canAutoConfirm(
        observation: PostureObservation,
        candidate: Posture,
        lastConfirmedPosture: Posture
    ): Boolean {
        if (turnConfirmationMode != TurnConfirmationMode.AUTOMATIC) return false
        if (!observation.posture.isValid || !candidate.isValid) return false
        if (candidate == lastConfirmedPosture) return false
        return observation.confidence >= CareConfig.AUTO_CONFIRM_CONFIDENCE
    }

    private fun applyAutoResetForPendingChange(detected: Posture, atMs: Long) {
        val current = _state.value
        val previousPosture = current.currentPosture
        preAutoResetSnapshot = PreAutoResetSnapshot(
            stateType = preChangeStateType,
            currentPosture = previousPosture,
            lastConfirmedAt = current.lastConfirmedAt,
            dueAt = current.dueAt,
            alertLevel = current.alertLevel,
            snoozedUntil = current.snoozedUntil,
            lastAlertAt = lastAlertAt,
            missedRecordedForInterval = missedRecordedForInterval,
            segmentPosture = preChangeSegmentPosture,
            segmentStartedAtMs = preChangeSegmentStartedAtMs
        )
        autoConfirmedForPendingChange = true
        val onTime = atMs <= current.dueAt + graceMs()
        lastAlertAt = null
        missedRecordedForInterval = false
        _state.value = CareState(
            type = CareStateType.CHANGE_DETECTED,
            currentPosture = detected,
            detectedPosture = detected,
            suggestedSide = current.suggestedSide,
            lastConfirmedAt = atMs,
            dueAt = atMs + intervalMs(),
            alertLevel = 0,
            snoozedUntil = null,
            timeInPositionMs = segmentTracker.timeInPosition(atMs),
            demoMode = plan.demoMode,
            viewLostReason = null,
            activeSegmentPosture = segmentTracker.currentPosture,
            activeSegmentStartedAt = segmentTracker.startedAtMs,
            isAutoTurnPendingConfirm = true
        )
        emitEvent(
            CareEvent.TurnRecorded(
                evidence = Evidence.AUTO_DETECTED,
                from = previousPosture,
                to = detected,
                at = atMs,
                dueAt = preAutoResetSnapshot!!.dueAt,
                onTime = onTime,
                previousDurationMs = preChangeDurationMs
            )
        )
    }

    private fun restorePreChangeSegment() {
        segmentTracker.update(preChangeSegmentPosture, preChangeSegmentStartedAtMs)
    }

    private fun resolvedSuggestedSide(detected: Posture, obsSuggested: Posture?): Posture? = when (detected) {
        Posture.LEFT_SIDE, Posture.RIGHT_SIDE -> detected
        Posture.SIDE -> obsSuggested?.takeIf { it == Posture.LEFT_SIDE || it == Posture.RIGHT_SIDE }
        else -> null
    }

    private fun suppressRePrompt(posture: Posture, atMs: Long) {
        suppressedPosture = posture
        suppressedAtMs = atMs
        invalidStreakStartMs = null
    }

    private fun clearSuppression() {
        suppressedPosture = null
        suppressedAtMs = 0L
        invalidStreakStartMs = null
    }

    private fun updateInvalidStreakForSuppression(o: PostureObservation) {
        if (suppressedPosture == null) return
        if (o.posture.isValid) {
            invalidStreakStartMs = null
            return
        }
        val started = invalidStreakStartMs ?: o.timeMs.also { invalidStreakStartMs = it }
        if (o.timeMs - started > holdMs()) {
            clearSuppression()
        }
    }

    private fun shouldSuppressChange(nowMs: Long, candidate: Posture): Boolean {
        val suppressed = suppressedPosture ?: return false
        if (nowMs - suppressedAtMs >= suppressDurationMs()) {
            clearSuppression()
            return false
        }
        if (candidate != suppressed) {
            clearSuppression()
            return false
        }
        return true
    }

    private fun evaluateAlertsAndMissed(now: Long) {
        val current = _state.value
        var updated = current.copy(
            timeInPositionMs = segmentTracker.timeInPosition(now),
            activeSegmentPosture = segmentTracker.currentPosture,
            activeSegmentStartedAt = segmentTracker.startedAtMs
        )

        if (!isDue(now)) {
            _state.value = updated
            return
        }

        if (now > current.dueAt + graceMs() && !missedRecordedForInterval) {
            missedRecordedForInterval = true
            emitEvent(
                CareEvent.TurnRecorded(
                    evidence = Evidence.MISSED,
                    from = current.currentPosture,
                    to = current.currentPosture,
                    at = now,
                    dueAt = current.dueAt,
                    onTime = false
                )
            )
        }

        if (updated.type == CareStateType.MONITORING || updated.type == CareStateType.CALIBRATING) {
            updated = updated.copy(type = CareStateType.DUE)
        }

        val snoozeUntil = updated.snoozedUntil
        if (snoozeUntil != null && now < snoozeUntil) {
            _state.value = updated
            return
        }
        if (snoozeUntil != null && now >= snoozeUntil) {
            // Snooze expired: re-alert at the SAME level (never jump) and restart escalation
            // gap from snooze end so L2 -> L3 never fires back-to-back.
            snoozeStartedAtMs = null
            snoozeEndedAtMs = now
            lastAlertAt = now
            val sameLevel = updated.alertLevel.coerceAtLeast(1)
            updated = updated.copy(
                snoozedUntil = null,
                alertLevel = sameLevel
            )
            _state.value = updated
            emitEvent(CareEvent.AlertFired(level = sameLevel, at = now))
            return
        }

        val nextLevel = nextAlertLevel(updated, now)
        if (nextLevel != null) {
            updated = updated.copy(alertLevel = nextLevel)
            lastAlertAt = now
            _state.value = updated
            emitEvent(CareEvent.AlertFired(level = nextLevel, at = now))
        } else {
            _state.value = updated
        }
    }

    private fun nextAlertLevel(current: CareState, now: Long): Int? {
        if (!isDue(now)) return null
        val snoozeEnd = snoozeEndedAtMs
        return when (current.alertLevel) {
            0 -> 1
            1 -> {
                val base = snoozeEnd ?: current.dueAt
                if (now >= base + alertL2AfterMs()) 2 else null
            }
            2 -> {
                val stepGap = if (snoozeEnd != null) {
                    (alertL3AfterMs() - alertL2AfterMs()).coerceAtLeast(0L)
                } else {
                    alertL3AfterMs()
                }
                val base = snoozeEnd ?: current.dueAt
                if (now >= base + stepGap) 3 else null
            }
            3 -> {
                val last = lastAlertAt
                if (last == null || now - last >= l3RepeatMs()) 3 else null
            }
            else -> null
        }
    }

    /*
     * WHY ONLY A HUMAN RESETS THE CLOCK:
     * Camera pose detection can be fooled by blankets, dim lighting, partial occlusion, or an
     * unusual angle. If an automatic or unclear detection ever reset `lastConfirmedAt`, a missed
     * turn would be silently hidden and a patient could stay in one position too long. Only an
     * explicit human action (VERIFIED confirmation or CAREGIVER_ONLY manual turn) may reset it.
     */
    private fun shouldResetClock(evidence: Evidence): Boolean =
        evidence == Evidence.VERIFIED ||
            evidence == Evidence.CAREGIVER_ONLY ||
            (evidence == Evidence.AUTO_DETECTED && turnConfirmationMode == TurnConfirmationMode.AUTOMATIC)

    private fun applyClockReset(newPosture: Posture, atMs: Long) {
        debouncer.reset()
        unclearTracker.reset()
        clearSuppression()
        segmentTracker.update(newPosture, atMs)
        preAutoResetSnapshot = null
        autoConfirmedForPendingChange = false
        resetSnoozeTracking()
        changeDetectedAt = null
        lastAlertAt = null
        missedRecordedForInterval = false
        preChangeStateType = CareStateType.MONITORING
        preViewLostStateType = CareStateType.MONITORING
        _state.value = CareState(
            type = CareStateType.MONITORING,
            currentPosture = newPosture,
            detectedPosture = null,
            suggestedSide = null,
            lastConfirmedAt = atMs,
            dueAt = atMs + intervalMs(),
            alertLevel = 0,
            snoozedUntil = null,
            timeInPositionMs = 0L,
            demoMode = plan.demoMode,
            activeSegmentPosture = newPosture,
            activeSegmentStartedAt = atMs,
            isAutoTurnPendingConfirm = false
        )
    }

    private fun restoreInitialState(initialState: CareState?): CareState {
        if (initialState == null) {
            return CareState(type = CareStateType.SETUP, demoMode = plan.demoMode)
        }
        val expectedDueAt = if (initialState.type == CareStateType.SETUP) {
            0L
        } else {
            initialState.lastConfirmedAt + intervalMs()
        }
        val now = clock.now()
        val restoredSnooze = initialState.snoozedUntil?.takeIf { now < it }
        return initialState.copy(
            dueAt = expectedDueAt,
            snoozedUntil = restoredSnooze,
            timeInPositionMs = segmentTracker.timeInPosition(now),
            demoMode = plan.demoMode
        )
    }

    private fun resetSnoozeTracking() {
        snoozeCount = 0
        snoozeTotalMs = 0L
        snoozeTotalBeforeCurrentMs = 0L
        snoozeStartedAtMs = null
        snoozeEndedAtMs = null
    }

    private fun snoozeMaxTotalMs(): Long = CareConfig.snoozeMaxTotalMs(plan.demoMode)

    private fun isDue(nowMs: Long): Boolean =
        _state.value.type != CareStateType.SETUP && nowMs >= _state.value.dueAt

    private fun emitEvent(event: CareEvent) {
        _events.tryEmit(event)
    }

    private fun intervalMs(): Long = intervalMsFor(plan)
    private fun graceMs(): Long =
        if (plan.demoMode) CareConfig.GRACE_DEMO_MS else plan.graceMin * CareConfig.MS_PER_MINUTE
    private fun holdMs(): Long =
        if (plan.demoMode) CareConfig.TURN_HOLD_MS_DEMO else CareConfig.TURN_HOLD_MS_CARE
    private fun suppressDurationMs(): Long =
        if (plan.demoMode) CareConfig.SUPPRESS_SAME_POSTURE_DEMO_MS else CareConfig.SUPPRESS_SAME_POSTURE_CARE_MS
    private fun confirmTimeoutMs(): Long =
        if (plan.demoMode) CareConfig.CONFIRM_TIMEOUT_DEMO else CareConfig.CONFIRM_TIMEOUT
    private fun alertL2AfterMs(): Long =
        if (plan.demoMode) CareConfig.ALERT_L2_AFTER_DEMO else CareConfig.ALERT_L2_AFTER
    private fun alertL3AfterMs(): Long =
        if (plan.demoMode) CareConfig.ALERT_L3_AFTER_DEMO else CareConfig.ALERT_L3_AFTER
    private fun l3RepeatMs(): Long =
        if (plan.demoMode) CareConfig.L3_REPEAT_DEMO else CareConfig.L3_REPEAT

    private companion object {
        const val EVENT_BUFFER_CAPACITY = 64

        fun intervalMsFor(plan: CarePlan): Long =
            if (plan.demoMode) CareConfig.DEMO_INTERVAL else plan.intervalMin * CareConfig.MS_PER_MINUTE
    }
}

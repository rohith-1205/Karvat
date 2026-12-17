package karvat.core.model

/** Clinician-prescribed turning schedule and session mode for one patient. */
data class CarePlan(
    val patientAlias: String,
    val intervalMin: Int,
    val graceMin: Int,
    val demoMode: Boolean
)

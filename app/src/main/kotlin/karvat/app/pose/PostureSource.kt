package karvat.app.pose

import karvat.core.model.PostureObservation
import kotlinx.coroutines.flow.Flow

/** Stream of posture observations feeding the care engine from camera or fake testing input. */
interface PostureSource {
    val observations: Flow<PostureObservation>
    fun start()
    fun stop()
}

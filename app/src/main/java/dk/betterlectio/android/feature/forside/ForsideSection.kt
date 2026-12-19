package dk.betterlectio.android.feature.forside

import dk.betterlectio.android.core.model.Student
import dk.betterlectio.android.core.remoteconfig.RemoteKillSwitch
import dk.betterlectio.android.core.remoteconfig.RemotePageDecision
import dk.betterlectio.android.core.remoteconfig.RemotePageGate
import dk.betterlectio.android.core.remoteconfig.RemotePageKeys

/**
 * Remote kill switch for the forside part of Skema's 'I dag' overview
 * ([RemotePageKeys.FORSIDE], a section key). Off means: no forside.aspx request, no
 * 'Aktuelt fra skolen', and 'Brug for dig' falls back to the Opgaver/Lektier caches.
 * Now/next and Skema itself are untouched. Demo never fetches and is never gated.
 */
object ForsideSection {
    fun enabled(killSwitch: RemoteKillSwitch, student: Student?): Boolean =
        RemotePageGate.decide(killSwitch, RemotePageKeys.FORSIDE, student) is RemotePageDecision.Content
}

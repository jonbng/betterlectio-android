package dk.betterlectio.android.feature.documents

/** Lectio URLs for Dokumenter. Read-only pages only. */
object DocumentsLinks {
    private const val ORIGIN = "https://www.lectio.dk"

    /**
     * "Åbn i Lectio": the school's document overview, opened in the system browser (which logs in
     * by itself; the app's cookies are never handed over). Null for the demo school.
     */
    fun lectioOverviewUrl(gymId: Int): String? =
        if (gymId > 0) "$ORIGIN/lectio/$gymId/DokumentOversigt.aspx" else null
}

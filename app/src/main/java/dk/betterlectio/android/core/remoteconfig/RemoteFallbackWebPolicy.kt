package dk.betterlectio.android.core.remoteconfig

import java.net.URI
import java.util.Locale

/**
 * Read-only rules for the "Åbn i Lectio" web view. Navigation (logout blocked, login = session
 * lost, other hosts open externally) reuses
 * [dk.betterlectio.android.feature.questionnaires.LectioFormWebPolicy.decide]; this adds the
 * read-only part: only GET/HEAD requests reach Lectio, so nothing in the fallback can write
 * (no form posts, no ASP.NET postbacks, no async UpdatePanel posts).
 */
object RemoteFallbackWebPolicy {
    const val ORIGIN = "https://www.lectio.dk"

    fun startUrl(gymId: Int, lectioPath: String): String? {
        if (gymId <= 0) return null
        val path = lectioPath.trim().removePrefix("/")
        if (path.isEmpty() || path.contains("..") || path.contains("://")) return null
        val url = "$ORIGIN/lectio/$gymId/$path"
        return url.takeIf { isAllowedStartUrl(it, gymId) }
    }

    /** https, a lectio.dk host and inside the student's own school. */
    fun isAllowedStartUrl(url: String, gymId: Int): Boolean {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        if (host != "lectio.dk" && !host.endsWith(".lectio.dk")) return false
        val path = uri.rawPath.orEmpty().lowercase(Locale.ROOT)
        return path.startsWith("/lectio/$gymId/")
    }

    /** Only safe methods leave the web view. A missing method (old WebView) is treated as GET. */
    fun allowsMethod(method: String?): Boolean {
        val m = method?.trim()?.uppercase(Locale.ROOT) ?: return true
        return m.isEmpty() || m == "GET" || m == "HEAD"
    }
}

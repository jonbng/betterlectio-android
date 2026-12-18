package dk.betterlectio.android.feature.auth

import dk.betterlectio.android.core.model.School
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import org.jsoup.Jsoup
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException

/** Outcome of fetching Lectio's public school list page. */
sealed interface SchoolPageFetch {
    data class Page(val html: String) : SchoolPageFetch
    data class HttpError(val code: Int) : SchoolPageFetch
    data class Error(val cause: Throwable) : SchoolPageFetch
}

/**
 * Decides what the login screen gets when the school list is loaded.
 *
 * Never invents schools: when the network fails and nothing is cached, the result is a
 * [AppResult.Failure] so the login screen can say so and offer retry and the demo.
 * (It used to fall back to a hardcoded list, which hid the error and could start MitID
 * for a school the user doesn't go to.)
 */
object SchoolListPolicy {

    /**
     * @param fetch result of fetching the Lectio school page
     * @param staleCachedHtml last cached page, any age (offline fallback)
     */
    fun resolve(fetch: SchoolPageFetch, staleCachedHtml: String?): AppResult<List<School>> {
        if (fetch is SchoolPageFetch.Page) {
            val parsed = parseSchools(fetch.html)
            if (parsed.isNotEmpty()) return AppResult.Success(parsed)
        }
        val stale = staleCachedHtml?.let(::parseSchools).orEmpty()
        if (stale.isNotEmpty()) return AppResult.Success(stale)
        return AppResult.Failure(errorFor(fetch))
    }

    fun errorFor(fetch: SchoolPageFetch): AppError = when (fetch) {
        is SchoolPageFetch.Page -> AppError.Parsing("No schools found on Lectio's school page")
        is SchoolPageFetch.HttpError -> AppError.Network("HTTP ${fetch.code}")
        is SchoolPageFetch.Error -> if (isOffline(fetch.cause)) {
            AppError.Offline
        } else {
            AppError.Network(fetch.cause.message, fetch.cause)
        }
    }

    /** No route to the internet at all (vs. a slow or failing server). */
    fun isOffline(t: Throwable): Boolean {
        var current: Throwable? = t
        while (current != null) {
            if (current is UnknownHostException ||
                current is ConnectException ||
                current is NoRouteToHostException
            ) {
                return true
            }
            current = current.cause
        }
        return false
    }

    /** Parses `#schoolsdiv` on lectio.dk into real, non-demo schools sorted by name. */
    fun parseSchools(html: String): List<School> {
        val doc = Jsoup.parse(html)
        val list = doc.getElementById("schoolsdiv") ?: return emptyList()
        return list.select("a[href*=lectio]").mapNotNull { a ->
            val href = a.attr("href")
            val id = Regex("""/lectio/(\d+)/""").find(href)?.groupValues?.get(1)?.toIntOrNull()
                ?: Regex("""\d+""").find(href)?.value?.toIntOrNull()
                ?: return@mapNotNull null
            if (id <= 0) return@mapNotNull null
            val name = a.text().trim()
            if (name.isBlank()) return@mapNotNull null
            School(id = id, name = name)
        }.distinctBy { it.id }.sortedBy { it.name.lowercase() }
    }
}

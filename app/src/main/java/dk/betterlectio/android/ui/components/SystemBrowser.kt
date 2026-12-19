package dk.betterlectio.android.ui.components

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Opens [url] in the user's own browser (plain ACTION_VIEW, BROWSABLE). Used for "Åbn i
 * Lectio": the browser logs in to Lectio by itself. The app's Lectio cookies are never handed
 * over, so the autologin key is only ever rotated by the app's own session code.
 *
 * @return false when no app can open the link.
 */
fun openInSystemBrowser(context: Context, url: String): Boolean {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        .addCategory(Intent.CATEGORY_BROWSABLE)
    if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

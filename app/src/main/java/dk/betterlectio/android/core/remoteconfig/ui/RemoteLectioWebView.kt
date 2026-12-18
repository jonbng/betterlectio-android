package dk.betterlectio.android.core.remoteconfig.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dk.betterlectio.android.R
import dk.betterlectio.android.core.remoteconfig.RemoteFallbackWebPolicy
import dk.betterlectio.android.feature.questionnaires.LectioFormWebPolicy
import dk.betterlectio.android.ui.components.LoadingBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.ByteArrayInputStream
import kotlin.coroutines.resume

/** A Lectio page to show read-only. [cookies] never include the autologin key. */
data class RemoteWebTarget(
    val url: String,
    val title: String,
    val gymId: Int,
    val cookies: List<Pair<String, String>>,
)

/**
 * Full-screen, read-only WebView of the same Lectio page a remote rule turned off.
 *
 * - Only GET/HEAD requests are let through ([RemoteFallbackWebPolicy.allowsMethod]); any POST
 *   (form submit, postback, UpdatePanel) gets a local "view only" page instead of reaching Lectio.
 * - Navigation follows [LectioFormWebPolicy.decide]: no logout, a login page means the session
 *   is gone (closes with sessionLost), other hosts open in the system browser.
 * - Cookie hygiene as in the questionnaire WebView: the jar is wiped before and after, and only
 *   the session id plus non-primary cookies are installed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteLectioWebViewDialog(
    target: RemoteWebTarget,
    onClose: (sessionLost: Boolean) -> Unit,
) {
    val currentOnClose by rememberUpdatedState(onClose)
    var cookiesReady by remember(target) { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    val context = LocalContext.current
    val blockedMessage = stringResource(R.string.remote_fallback_write_blocked)

    LaunchedEffect(target) {
        installSessionCookies(target.cookies)
        cookiesReady = true
    }

    DisposableEffect(Unit) {
        onDispose {
            webView?.let { view ->
                view.stopLoading()
                view.webViewClient = WebViewClient()
                (view.parent as? ViewGroup)?.removeView(view)
                view.destroy()
            }
            webView = null
            clearWebViewCookies()
        }
    }

    Dialog(
        onDismissRequest = { currentOnClose(false) },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        BackHandler {
            val view = webView
            if (view != null && view.canGoBack()) view.goBack() else currentOnClose(false)
        }
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = {
                Column {
                    TopAppBar(
                        title = {
                            Column {
                                Text(target.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    stringResource(R.string.remote_fallback_webview_subtitle),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        },
                        navigationIcon = {
                            IconButton(onClick = { currentOnClose(false) }) {
                                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_close))
                            }
                        },
                    )
                    if (progress in 1..99 || !cookiesReady) {
                        LinearProgressIndicator(
                            progress = { if (cookiesReady) progress / 100f else 0f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                if (!cookiesReady) {
                    LoadingBox()
                } else {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            createReadOnlyWebView(
                                context = ctx,
                                target = target,
                                blockedMessage = blockedMessage,
                                onProgress = { progress = it },
                                onDecision = { decision ->
                                    when (decision) {
                                        LectioFormWebPolicy.Decision.SessionLost -> currentOnClose(true)
                                        LectioFormWebPolicy.Decision.BlockLogout -> Toast.makeText(
                                            context,
                                            R.string.questionnaires_logout_blocked,
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                        is LectioFormWebPolicy.Decision.External -> openExternally(context, decision.url)
                                        LectioFormWebPolicy.Decision.Finished,
                                        LectioFormWebPolicy.Decision.Allow,
                                        -> Unit
                                    }
                                },
                            ).also { webView = it }
                        },
                    )
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun createReadOnlyWebView(
    context: android.content.Context,
    target: RemoteWebTarget,
    blockedMessage: String,
    onProgress: (Int) -> Unit,
    onDecision: (LectioFormWebPolicy.Decision) -> Unit,
): WebView = WebView(context).apply {
    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    settings.javaScriptEnabled = true // Lectio's menus and tabs need its own JS.
    settings.domStorageEnabled = true
    settings.setSupportMultipleWindows(false)
    settings.javaScriptCanOpenWindowsAutomatically = false
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    webChromeClient = object : android.webkit.WebChromeClient() {
        override fun onProgressChanged(view: WebView?, newProgress: Int) {
            onProgress(newProgress)
        }
    }
    webViewClient = object : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
            if (request == null || RemoteFallbackWebPolicy.allowsMethod(request.method)) return null
            // Read-only: no write ever leaves the WebView.
            return blockedResponse(blockedMessage)
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) return false
            val decision = LectioFormWebPolicy.decide(request.url.toString(), finishOnOverview = false)
            if (decision == LectioFormWebPolicy.Decision.Allow) return false
            onDecision(decision)
            return true
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            val decision = LectioFormWebPolicy.decide(url.orEmpty(), finishOnOverview = false)
            if (decision != LectioFormWebPolicy.Decision.Allow) {
                view.stopLoading()
                onDecision(decision)
            }
        }
    }
    if (RemoteFallbackWebPolicy.isAllowedStartUrl(target.url, target.gymId)) loadUrl(target.url)
}

private fun blockedResponse(message: String): WebResourceResponse {
    val escaped = message.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    val html = "<!doctype html><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width\">" +
        "<body style=\"font-family:sans-serif;padding:24px\"><p>$escaped</p></body>"
    return WebResourceResponse(
        "text/html",
        "utf-8",
        403,
        "Forbidden",
        mapOf("Cache-Control" to "no-store"),
        ByteArrayInputStream(html.toByteArray(Charsets.UTF_8)),
    )
}

private fun openExternally(context: android.content.Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        Timber.w(e, "No app for external link from the Lectio fallback WebView")
    }
}

private suspend fun installSessionCookies(cookies: List<Pair<String, String>>) = withContext(Dispatchers.Main) {
    val cm = CookieManager.getInstance()
    cm.setAcceptCookie(true)
    suspendCancellableCoroutine { cont ->
        cm.removeAllCookies { if (cont.isActive) cont.resume(Unit) }
    }
    for ((_, value) in cookies) {
        suspendCancellableCoroutine { cont ->
            cm.setCookie(LectioFormWebPolicy.ORIGIN, value) { if (cont.isActive) cont.resume(Unit) }
        }
    }
    cm.flush()
}

private fun clearWebViewCookies() {
    runCatching {
        val cm = CookieManager.getInstance()
        cm.removeAllCookies(null)
        cm.flush()
    }.onFailure { Timber.w(it, "Clearing WebView cookies after the Lectio fallback failed") }
}

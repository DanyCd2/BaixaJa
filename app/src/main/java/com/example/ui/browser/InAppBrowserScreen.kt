package com.example.ui.browser

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.outlined.Cookie
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.data.util.CookieStoreHelper
import kotlinx.coroutines.launch
import java.net.URLEncoder

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InAppBrowserScreen(
    cookieStoreHelper: CookieStoreHelper,
    onAnalyzeUrl: (String) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    // Começa em uma página leve e universalmente acessível (evita tela branca do Meta em WebView)
    val startUrl = "https://www.google.com"
    var currentUrl by remember { mutableStateOf(startUrl) }
    var addressInput by remember { mutableStateOf(startUrl) }
    var pageProgress by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(true) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var savedCookiesCount by remember { mutableIntStateOf(cookieStoreHelper.getStoredCookiesCount()) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var webViewInstanceKey by remember { mutableIntStateOf(0) }
    var forceSoftwareLayer by remember { mutableStateOf(isEmulatorEnvironment()) }
    var autoRetriedAfterCrash by remember { mutableStateOf(false) }

    val quickSites = remember {
        listOf(
            "Google" to "https://www.google.com",
            "YouTube" to "https://m.youtube.com",
            "Facebook" to "https://m.facebook.com",
            "Instagram" to "https://www.instagram.com",
            "TikTok" to "https://www.tiktok.com",
            "X" to "https://x.com",
            "Reddit" to "https://www.reddit.com",
        )
    }

    fun normalizeTargetUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return startUrl
        return when {
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.contains('.') && !trimmed.contains(' ') -> "https://$trimmed"
            else -> "https://www.google.com/search?q=${URLEncoder.encode(trimmed, "UTF-8")}"
        }
    }

    fun recreateWebView(targetUrl: String = currentUrl, useSoftware: Boolean = forceSoftwareLayer) {
        currentUrl = targetUrl
        addressInput = targetUrl
        errorMessage = null
        isLoading = true
        pageProgress = 0
        forceSoftwareLayer = useSoftware
        webViewInstanceKey++
    }

    fun navigateToInput(raw: String) {
        val target = normalizeTargetUrl(raw)
        currentUrl = target
        addressInput = target
        errorMessage = null
        isLoading = true
        val wv = webViewRef
        if (wv == null) {
            recreateWebView(target)
        } else {
            wv.loadUrl(target)
        }
    }

    fun openInExternalBrowser(url: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onFailure {
            scope.launch {
                snackbarHostState.showSnackbar("Nenhum navegador externo encontrado.")
            }
        }
    }

    BackHandler(enabled = true) {
        val wv = webViewRef
        if (errorMessage == null && wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            onBack()
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> runCatching { webViewRef?.onPause() }
                Lifecycle.Event.ON_RESUME -> runCatching { webViewRef?.onResume() }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.browser_title),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                        )
                        if (savedCookiesCount > 0) {
                            Text(
                                text = "$savedCookiesCount cookies salvos",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.btn_back),
                        )
                    }
                },
                actions = {
                    if (savedCookiesCount > 0) {
                        var showClearCookiesConfirm by remember { mutableStateOf(false) }
                        IconButton(
                            onClick = { showClearCookiesConfirm = true },
                            modifier = Modifier.testTag("browser_clear_cookies_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = "Limpar cookies",
                            )
                        }
                        if (showClearCookiesConfirm) {
                            AlertDialog(
                                onDismissRequest = { showClearCookiesConfirm = false },
                                title = { Text("Apagar cookies e logins?") },
                                text = {
                                    Text("Isto vai encerrar a sessão das contas guardadas no navegador interno.")
                                },
                                confirmButton = {
                                    TextButton(
                                        onClick = {
                                            showClearCookiesConfirm = false
                                            scope.launch {
                                                cookieStoreHelper.clearCookies()
                                                savedCookiesCount = 0
                                                snackbarHostState.showSnackbar("Cookies removidos.")
                                            }
                                        },
                                        modifier = Modifier.testTag("browser_confirm_clear_cookies_button"),
                                    ) {
                                        Text("Apagar", color = MaterialTheme.colorScheme.error)
                                    }
                                },
                                dismissButton = {
                                    TextButton(onClick = { showClearCookiesConfirm = false }) {
                                        Text(stringResource(R.string.btn_cancel))
                                    }
                                },
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            scope.launch {
                                val urls = quickSites.map { it.second } + currentUrl
                                val result = cookieStoreHelper.exportCookiesForUrl(urls)
                                val msg = result.fold(
                                    onSuccess = { count ->
                                        savedCookiesCount = count
                                        if (count > 0) {
                                            "$count cookies salvos para o yt-dlp!"
                                        } else {
                                            "Nenhum cookie encontrado ainda. Faça login primeiro."
                                        }
                                    },
                                    onFailure = { "Erro ao salvar cookies" },
                                )
                                snackbarHostState.showSnackbar(msg)
                            }
                        },
                        modifier = Modifier.testTag("browser_save_cookies_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Cookie,
                            contentDescription = stringResource(R.string.browser_save_cookies),
                        )
                    }
                    IconButton(
                        onClick = { onAnalyzeUrl(currentUrl) },
                        modifier = Modifier.testTag("browser_capture_url_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Download,
                            contentDescription = stringResource(R.string.browser_capture_url),
                        )
                    }
                    IconButton(
                        onClick = { openInExternalBrowser(currentUrl) },
                        modifier = Modifier.testTag("browser_open_external_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = "Abrir fora",
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                IconButton(
                    onClick = { webViewRef?.goBack() },
                    enabled = canGoBack && errorMessage == null,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Voltar página",
                    )
                }
                IconButton(
                    onClick = { webViewRef?.goForward() },
                    enabled = canGoForward && errorMessage == null,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = "Avançar página",
                    )
                }
                OutlinedTextField(
                    value = addressInput,
                    onValueChange = { addressInput = it },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("browser_url_input"),
                    singleLine = true,
                    placeholder = { Text("Site ou pesquisa…") },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Go,
                    ),
                    keyboardActions = KeyboardActions(
                        onGo = { navigateToInput(addressInput) },
                    ),
                    trailingIcon = {
                        IconButton(
                            onClick = { navigateToInput(addressInput) },
                            modifier = Modifier.testTag("browser_go_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                contentDescription = "Ir",
                            )
                        }
                    },
                )
                IconButton(
                    onClick = {
                        if (errorMessage != null || webViewRef == null) {
                            recreateWebView(currentUrl)
                        } else if (isLoading) {
                            webViewRef?.stopLoading()
                            isLoading = false
                        } else {
                            webViewRef?.reload()
                        }
                    },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = if (isLoading) Icons.Rounded.Close else Icons.Rounded.Refresh,
                        contentDescription = if (isLoading) "Parar" else "Recarregar",
                    )
                }
            }

            if (isLoading) {
                if (pageProgress in 1..99) {
                    LinearProgressIndicator(
                        progress = { pageProgress / 100f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                quickSites.forEach { (label, siteUrl) ->
                    AssistChip(
                        onClick = { navigateToInput(siteUrl) },
                        label = { Text(label) },
                    )
                }
            }

            if (errorMessage != null) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WifiOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(44.dp),
                        )
                        Text(
                            text = "Não foi possível abrir esta página",
                            style = MaterialTheme.typography.titleMedium,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = errorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Button(
                            onClick = {
                                autoRetriedAfterCrash = false
                                recreateWebView(currentUrl, useSoftware = true)
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("browser_reload_after_crash_button"),
                        ) {
                            Text("Recarregar (modo compatível)")
                        }
                        OutlinedButton(
                            onClick = { openInExternalBrowser(currentUrl) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text("Abrir no navegador externo")
                        }
                    }
                }
            } else {
                key(webViewInstanceKey) {
                    AndroidView(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                )
                                isFocusable = true
                                isFocusableInTouchMode = true
                                setBackgroundColor(Color.WHITE)

                                // Evita tela branca e crash do renderer GPU em emuladores
                                setLayerType(
                                    if (forceSoftwareLayer) View.LAYER_TYPE_SOFTWARE else View.LAYER_TYPE_HARDWARE,
                                    null,
                                )
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                    setRendererPriorityPolicy(
                                        WebView.RENDERER_PRIORITY_IMPORTANT,
                                        /* waivedWhenNotVisible = */ true,
                                    )
                                }

                                val cookieManager = CookieManager.getInstance()
                                cookieManager.setAcceptCookie(true)
                                cookieManager.setAcceptThirdPartyCookies(this, true)

                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.loadsImagesAutomatically = true
                                settings.useWideViewPort = true
                                settings.loadWithOverviewMode = true
                                settings.cacheMode = WebSettings.LOAD_DEFAULT
                                settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                settings.builtInZoomControls = true
                                settings.displayZoomControls = false
                                settings.setSupportMultipleWindows(false)
                                settings.javaScriptCanOpenWindowsAutomatically = false
                                settings.mediaPlaybackRequiresUserGesture = true
                                settings.userAgentString = settings.userAgentString
                                    .replace("; wv", "")
                                    .replace("Version/4.0 ", "")

                                webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                        pageProgress = newProgress
                                        isLoading = newProgress in 1..99
                                    }
                                }

                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                    ): Boolean {
                                        val uri = request?.url ?: return false
                                        val scheme = uri.scheme?.lowercase().orEmpty()
                                        if (scheme == "http" || scheme == "https") {
                                            return false
                                        }
                                        // Redirecionamento intent:// (ex.: Facebook/YouTube): abre a URL HTTPS de fallback
                                        if (scheme == "intent") {
                                            val fallbackUrl = runCatching {
                                                Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME)
                                                    .getStringExtra("browser_fallback_url")
                                            }.getOrNull()
                                            if (!fallbackUrl.isNullOrBlank() &&
                                                (fallbackUrl.startsWith("http://") || fallbackUrl.startsWith("https://"))
                                            ) {
                                                view?.loadUrl(fallbackUrl)
                                            }
                                        }
                                        return true
                                    }

                                    override fun onPageStarted(
                                        view: WebView?,
                                        url: String?,
                                        favicon: Bitmap?,
                                    ) {
                                        isLoading = true
                                        errorMessage = null
                                        if (!url.isNullOrBlank() && url != "about:blank") {
                                            currentUrl = url
                                            addressInput = url
                                        }
                                    }

                                    override fun onPageCommitVisible(view: WebView?, url: String?) {
                                        errorMessage = null
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        isLoading = false
                                        pageProgress = 100
                                        canGoBack = view?.canGoBack() == true
                                        canGoForward = view?.canGoForward() == true
                                        if (!url.isNullOrBlank() && url != "about:blank") {
                                            currentUrl = url
                                            addressInput = url
                                            val lower = url.lowercase()
                                            if (lower.contains("youtube.com") ||
                                                lower.contains("google.com") ||
                                                lower.contains("instagram.com") ||
                                                lower.contains("facebook.com") ||
                                                lower.contains("tiktok.com") ||
                                                lower.contains("x.com") ||
                                                lower.contains("twitter.com") ||
                                                lower.contains("reddit.com")
                                            ) {
                                                scope.launch {
                                                    val urls = quickSites.map { it.second } + url
                                                    cookieStoreHelper.exportCookiesForUrl(urls).onSuccess { count ->
                                                        if (count > 0) savedCookiesCount = count
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    override fun onReceivedError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        error: WebResourceError?,
                                    ) {
                                        if (request?.isForMainFrame == true) {
                                            isLoading = false
                                            val desc = error?.description?.toString().orEmpty()
                                            errorMessage = if (desc.isNotBlank()) {
                                                "Verifique a conexão e tente de novo ($desc)."
                                            } else {
                                                "Sem resposta do site. Verifique sua internet."
                                            }
                                        }
                                    }

                                    override fun onReceivedSslError(
                                        view: WebView?,
                                        handler: SslErrorHandler?,
                                        error: SslError?,
                                    ) {
                                        handler?.cancel()
                                        isLoading = false
                                        errorMessage = "Certificado SSL inválido ou data/hora incorreta no aparelho."
                                    }

                                    override fun onRenderProcessGone(
                                        view: WebView?,
                                        detail: RenderProcessGoneDetail?,
                                    ): Boolean {
                                        safeDestroyWebView(view, alreadyCrashed = true)
                                        if (webViewRef === view) {
                                            webViewRef = null
                                        }
                                        isLoading = false
                                        pageProgress = 0
                                        // Tenta recuperar uma vez automaticamente em modo software
                                        if (!autoRetriedAfterCrash) {
                                            autoRetriedAfterCrash = true
                                            recreateWebView(currentUrl, useSoftware = true)
                                        } else {
                                            errorMessage = "O motor do navegador fechou por falta de memória neste dispositivo."
                                        }
                                        return true
                                    }
                                }

                                onResume()
                                resumeTimers()
                                loadUrl(currentUrl)
                                webViewRef = this
                            }
                        },
                        onRelease = { view ->
                            safeDestroyWebView(view, alreadyCrashed = errorMessage != null)
                            if (webViewRef === view) {
                                webViewRef = null
                            }
                        },
                    )
                }
            }
        }
    }
}

private fun isEmulatorEnvironment(): Boolean {
    val fingerprint = Build.FINGERPRINT.lowercase()
    val model = Build.MODEL.lowercase()
    val product = Build.PRODUCT.lowercase()
    val hardware = Build.HARDWARE.lowercase()
    return fingerprint.contains("generic") ||
        fingerprint.contains("unknown") ||
        model.contains("google_sdk") ||
        model.contains("emulator") ||
        model.contains("android sdk built for") ||
        product.contains("sdk") ||
        hardware.contains("goldfish") ||
        hardware.contains("ranchu")
}

private fun safeDestroyWebView(view: WebView?, alreadyCrashed: Boolean) {
    if (view == null) return
    runCatching {
        view.stopLoading()
        view.onPause()
        if (!alreadyCrashed) {
            view.loadUrl("about:blank")
        }
        view.webChromeClient = null
        view.webViewClient = WebViewClient()
        (view.parent as? ViewGroup)?.removeView(view)
        view.removeAllViews()
        view.destroy()
    }
}

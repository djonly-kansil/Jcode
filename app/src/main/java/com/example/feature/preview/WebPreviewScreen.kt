package com.example.feature.preview

import android.annotation.SuppressLint
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.TabletAndroid
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader
import com.example.core.model.IdeSettings
import com.example.core.model.PreviewConsoleEntry
import com.example.core.model.ProjectWorkspace
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.LocalJCodeColors
import java.io.File

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebPreviewScreen(
    activeProject: ProjectWorkspace?,
    activeTabRelativePath: String?,
    settings: IdeSettings,
    consoleEntries: List<PreviewConsoleEntry>,
    onToggleJavaScript: (Boolean) -> Unit,
    onConsoleLog: (String, String, String) -> Unit,
    onClearConsole: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var showConsole by remember { mutableStateOf(false) }
    var simulatePhoneViewport by remember { mutableStateOf(false) }
    var reloadTrigger by remember { mutableStateOf(0) }

    val htmlEntries = remember(activeProject?.rootPathOrUri, reloadTrigger) {
        if (activeProject == null || activeProject.isExternalSaf) {
            listOf("index.html")
        } else {
            val root = File(activeProject.rootPathOrUri)
            root.walkTopDown()
                .maxDepth(3)
                .filter { it.isFile && (it.extension.equals("html", true) || it.extension.equals("htm", true)) }
                .map { it.relativeTo(root).invariantSeparatorsPath }
                .sorted()
                .toList()
                .ifEmpty { listOf("index.html") }
        }
    }

    var selectedEntry by remember(activeProject?.id, activeTabRelativePath) {
        val preferred = activeTabRelativePath?.takeIf { it.endsWith(".html", true) || it.endsWith(".htm", true) }
        mutableStateOf(preferred ?: htmlEntries.firstOrNull() ?: "index.html")
    }

    val previewWebView = remember(context) {
        WebView(context).apply {
            this.settings.apply {
                allowFileAccess = false
                allowContentAccess = false
                domStorageEnabled = false
                databaseEnabled = false
                builtInZoomControls = true
                displayZoomControls = false
            }
        }
    }

    DisposableEffect(previewWebView) {
        onDispose {
            previewWebView.stopLoading()
            previewWebView.destroy()
        }
    }

    val assetLoader = remember(activeProject?.rootPathOrUri) {
        if (activeProject != null && !activeProject.isExternalSaf) {
            val projectRoot = File(activeProject.rootPathOrUri).canonicalFile
            WebViewAssetLoader.Builder()
                .addPathHandler("/project/", WebViewAssetLoader.InternalStoragePathHandler(context, projectRoot))
                .build()
        } else {
            null
        }
    }

    LaunchedEffect(
        activeProject?.rootPathOrUri,
        selectedEntry,
        settings.previewJavaScriptEnabled,
        reloadTrigger
    ) {
        previewWebView.settings.javaScriptEnabled = settings.previewJavaScriptEnabled
        previewWebView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                consoleMessage?.let {
                    onConsoleLog(
                        it.messageLevel().name,
                        it.message().orEmpty(),
                        "${it.sourceId()}:${it.lineNumber()}"
                    )
                }
                return true
            }
        }
        previewWebView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? {
                val loader = assetLoader ?: return null
                return if (request.url.host == "appassets.androidplatform.net") {
                    loader.shouldInterceptRequest(request.url)
                } else {
                    null
                }
            }
        }

        if (activeProject == null || activeProject.isExternalSaf) {
            previewWebView.loadDataWithBaseURL(
                "https://appassets.androidplatform.net/",
                "<html><body style='font-family:sans-serif;padding:24px'><h3>Import SAF folder to preview local assets safely.</h3></body></html>",
                "text/html",
                "UTF-8",
                null
            )
        } else {
            val cleanEntry = selectedEntry.trimStart('/')
            previewWebView.loadUrl("https://appassets.androidplatform.net/project/$cleanEntry")
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = {
                    Column {
                        Text("Web Preview", style = MaterialTheme.typography.titleMedium)
                        Text(selectedEntry, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                actions = {
                    IconButton(onClick = { simulatePhoneViewport = !simulatePhoneViewport }) {
                        Icon(
                            imageVector = if (simulatePhoneViewport) Icons.Default.PhoneAndroid else Icons.Default.TabletAndroid,
                            contentDescription = "Toggle viewport width"
                        )
                    }
                    IconButton(onClick = { showConsole = !showConsole }) {
                        Icon(
                            Icons.Default.BugReport,
                            contentDescription = "Toggle preview console",
                            tint = if (consoleEntries.any { it.level == "ERROR" }) LocalJCodeColors.current.deleted else MaterialTheme.colorScheme.onSurface
                        )
                    }
                    IconButton(onClick = { reloadTrigger++ }, modifier = Modifier.testTag("preview_reload_btn")) {
                        Icon(Icons.Default.Refresh, contentDescription = "Reload preview")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            // Entry file selector & JS toggle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                htmlEntries.forEach { entry ->
                    FilterChip(
                        selected = selectedEntry == entry,
                        onClick = { selectedEntry = entry },
                        label = { Text(entry) }
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("JS", style = MaterialTheme.typography.labelMedium)
                    Spacer(modifier = Modifier.width(4.dp))
                    Switch(
                        checked = settings.previewJavaScriptEnabled,
                        onCheckedChange = onToggleJavaScript
                    )
                }
            }

            HorizontalDivider()

            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                val webModifier = if (simulatePhoneViewport) {
                    Modifier.width(375.dp).fillMaxHeight()
                } else {
                    Modifier.fillMaxSize()
                }
                Surface(
                    shape = if (simulatePhoneViewport) RoundedCornerShape(16.dp) else RoundedCornerShape(0.dp),
                    tonalElevation = if (simulatePhoneViewport) 4.dp else 0.dp,
                    modifier = webModifier
                ) {
                    AndroidView(
                        factory = { previewWebView },
                        modifier = Modifier.fillMaxSize().testTag("web_preview_webview")
                    )
                }
            }

            if (showConsole) {
                HorizontalDivider()
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth().height(180.dp)
                ) {
                    Column(modifier = Modifier.fillMaxSize().padding(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Console (${consoleEntries.size})", style = MaterialTheme.typography.labelLarge)
                            Row {
                                TextButton(onClick = onClearConsole) { Text("Clear") }
                                IconButton(onClick = { showConsole = false }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Default.Close, contentDescription = "Close console", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                        LazyColumn(modifier = Modifier.weight(1f)) {
                            items(consoleEntries, key = { it.id }) { entry ->
                                Text(
                                    text = "[${entry.level}] ${entry.message}",
                                    fontFamily = JetBrainsMono,
                                    fontSize = 11.sp,
                                    color = if (entry.level == "ERROR") LocalJCodeColors.current.deleted else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

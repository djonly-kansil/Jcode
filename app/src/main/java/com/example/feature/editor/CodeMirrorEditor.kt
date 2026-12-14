package com.example.feature.editor

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FindReplace
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader
import com.example.core.common.CodeLanguage
import com.example.core.model.EditorTab
import com.example.core.model.IdeSettings
import com.example.ui.theme.LocalJCodeColors
import org.json.JSONObject

class CodeMirrorBridge(
    private val onReadyCallback: () -> Unit,
    private val onContentChangedCallback: (String, String, Int, Int) -> Unit,
    private val onCursorChangedCallback: (String, Int, Int, Int) -> Unit,
    private val onSaveShortcutCallback: () -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun onReady() {
        mainHandler.post { onReadyCallback() }
    }

    @JavascriptInterface
    fun onContentChanged(tabId: String, content: String, line: Int, col: Int) {
        mainHandler.post { onContentChangedCallback(tabId, content, line, col) }
    }

    @JavascriptInterface
    fun onCursorChanged(tabId: String, line: Int, col: Int, selLen: Int) {
        mainHandler.post { onCursorChangedCallback(tabId, line, col, selLen) }
    }

    @JavascriptInterface
    fun onSaveShortcut() {
        mainHandler.post { onSaveShortcutCallback() }
    }
}

class CodeMirrorController {
    internal var webView: WebView? = null
    internal var isReady: Boolean = false
    internal var lastLoadedTabId: String? = null
    internal var lastReloadRevision: Int = -1

    fun resetSession() {
        isReady = false
        lastLoadedTabId = null
        lastReloadRevision = -1
    }

    fun undo() {
        webView?.evaluateJavascript("window.JCodeEditor && window.JCodeEditor.undo();", null)
    }

    fun redo() {
        webView?.evaluateJavascript("window.JCodeEditor && window.JCodeEditor.redo();", null)
    }

    fun insertSymbol(symbol: String) {
        val quoted = JSONObject.quote(symbol)
        webView?.evaluateJavascript("window.JCodeEditor && window.JCodeEditor.insertText($quoted);", null)
    }

    fun find(query: String, caseSensitive: Boolean) {
        val q = JSONObject.quote(query)
        webView?.evaluateJavascript("window.JCodeEditor && window.JCodeEditor.find($q, $caseSensitive);", null)
    }

    fun findNext() {
        webView?.evaluateJavascript("window.JCodeEditor && window.JCodeEditor.findNext();", null)
    }

    fun findPrev() {
        webView?.evaluateJavascript("window.JCodeEditor && window.JCodeEditor.findPrev();", null)
    }

    fun replaceCurrent(query: String, replacement: String, caseSensitive: Boolean) {
        val q = JSONObject.quote(query)
        val r = JSONObject.quote(replacement)
        webView?.evaluateJavascript(
            "window.JCodeEditor && window.JCodeEditor.replaceCurrent($q, $r, $caseSensitive);",
            null
        )
    }

    fun replaceAll(query: String, replacement: String, caseSensitive: Boolean) {
        val q = JSONObject.quote(query)
        val r = JSONObject.quote(replacement)
        webView?.evaluateJavascript(
            "window.JCodeEditor && window.JCodeEditor.replaceAll($q, $r, $caseSensitive);",
            null
        )
    }

    fun closeTab(tabId: String) {
        val q = JSONObject.quote(tabId)
        webView?.evaluateJavascript("window.JCodeEditor && window.JCodeEditor.closeTab($q);", null)
        if (lastLoadedTabId == tabId) {
            lastLoadedTabId = null
            lastReloadRevision = -1
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun CodeMirrorEditorView(
    activeTab: EditorTab?,
    settings: IdeSettings,
    isDarkTheme: Boolean,
    controller: CodeMirrorController,
    onContentChanged: (String, String, Int, Int) -> Unit,
    onCursorChanged: (String, Int, Int, Int) -> Unit,
    onSaveShortcut: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var editorReady by remember { mutableStateOf(false) }
    var editorError by remember { mutableStateOf<String?>(null) }
    val bgColor = LocalJCodeColors.current.editorBackground.toArgb()

    val bridge = remember {
        CodeMirrorBridge(
            onReadyCallback = {
                editorReady = true
                editorError = null
                controller.isReady = true
            },
            onContentChangedCallback = onContentChanged,
            onCursorChangedCallback = onCursorChanged,
            onSaveShortcutCallback = onSaveShortcut
        )
    }

    val assetLoader = remember(context) {
        WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
            .build()
    }

    val webView = remember(context) {
        WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            isFocusable = true
            isFocusableInTouchMode = true
            setBackgroundColor(bgColor)
            this.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                builtInZoomControls = false
                displayZoomControls = false
                useWideViewPort = false
                loadWithOverviewMode = false
                cacheMode = WebSettings.LOAD_NO_CACHE
            }
            addJavascriptInterface(bridge, "JCodeBridge")
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                    if (consoleMessage?.messageLevel() == ConsoleMessage.MessageLevel.ERROR && !editorReady) {
                        editorError = consoleMessage.message() ?: "Editor script error"
                    }
                    return super.onConsoleMessage(consoleMessage)
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest
                ): WebResourceResponse? {
                    val response = assetLoader.shouldInterceptRequest(request.url) ?: return null
                    val path = request.url.path.orEmpty().lowercase()
                    when {
                        path.endsWith(".js") -> {
                            response.mimeType = "application/javascript"
                            response.encoding = "UTF-8"
                        }
                        path.endsWith(".html") -> {
                            response.mimeType = "text/html"
                            response.encoding = "UTF-8"
                        }
                        path.endsWith(".css") -> {
                            response.mimeType = "text/css"
                            response.encoding = "UTF-8"
                        }
                    }
                    return response
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    super.onPageFinished(view, url)
                    view.evaluateJavascript("Boolean(window.JCodeEditor)") { raw ->
                        if (raw == "true") {
                            editorReady = true
                            editorError = null
                            controller.isReady = true
                            view.evaluateJavascript(
                                "window.JCodeEditor && window.JCodeEditor.requestMeasure && window.JCodeEditor.requestMeasure();",
                                null
                            )
                        } else if (editorError == null) {
                            editorError = "CodeMirror engine did not initialize."
                        }
                    }
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: WebResourceError
                ) {
                    if (request.isForMainFrame) {
                        editorError = error.description?.toString() ?: "Failed to load editor view."
                    }
                }

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    return true
                }
            }
            loadUrl("https://appassets.androidplatform.net/assets/editor/index.html")
        }
    }

    DisposableEffect(webView) {
        controller.webView = webView
        onDispose {
            controller.webView = null
            controller.resetSession()
            webView.stopLoading()
            webView.removeJavascriptInterface("JCodeBridge")
            webView.destroy()
        }
    }

    LaunchedEffect(bgColor) {
        webView.setBackgroundColor(bgColor)
    }

    LaunchedEffect(
        editorReady,
        isDarkTheme,
        settings.fontSizeSp,
        settings.fontFamily,
        settings.tabSize,
        settings.wordWrap,
        settings.lineNumbers,
        settings.autoCloseBrackets,
        settings.autocompleteEnabled,
        settings.minimapEnabled
    ) {
        if (!editorReady) return@LaunchedEffect
        val cfg = JSONObject().apply {
            put("theme", if (isDarkTheme) "dark" else "light")
            put("fontSize", settings.fontSizeSp)
            put("fontFamily", "'${settings.fontFamily}', monospace")
            put("tabSize", settings.tabSize)
            put("wordWrap", settings.wordWrap)
            put("lineNumbers", settings.lineNumbers)
            put("autoCloseBrackets", settings.autoCloseBrackets)
            put("autocomplete", settings.autocompleteEnabled)
            put("minimap", settings.minimapEnabled)
        }
        webView.evaluateJavascript("window.JCodeEditor && window.JCodeEditor.applyConfig($cfg);", null)
    }

    LaunchedEffect(editorReady, activeTab?.tabId, activeTab?.reloadRevision) {
        if (!editorReady || activeTab == null) return@LaunchedEffect
        val needsLoad = controller.lastLoadedTabId != activeTab.tabId ||
            controller.lastReloadRevision != activeTab.reloadRevision
        if (needsLoad) {
            controller.lastLoadedTabId = activeTab.tabId
            controller.lastReloadRevision = activeTab.reloadRevision
            val idQ = JSONObject.quote(activeTab.tabId)
            val docQ = JSONObject.quote(activeTab.content)
            val langQ = JSONObject.quote(activeTab.languageId)
            webView.evaluateJavascript(
                "window.JCodeEditor && window.JCodeEditor.setDocument($idQ, $docQ, $langQ, ${activeTab.isReadOnly});",
                null
            )
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        AndroidView(
            factory = { webView },
            update = { view ->
                if (view.layoutParams == null ||
                    view.layoutParams.width != ViewGroup.LayoutParams.MATCH_PARENT ||
                    view.layoutParams.height != ViewGroup.LayoutParams.MATCH_PARENT
                ) {
                    view.layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
                if (editorReady) {
                    view.evaluateJavascript(
                        "window.JCodeEditor && window.JCodeEditor.requestMeasure && window.JCodeEditor.requestMeasure();",
                        null
                    )
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .testTag("codemirror_webview")
        )

        if (editorError != null) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(20.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Editor Error", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
                    Text(editorError.orEmpty(), style = MaterialTheme.typography.bodySmall)
                    Button(onClick = {
                        editorError = null
                        editorReady = false
                        controller.resetSession()
                        webView.loadUrl("https://appassets.androidplatform.net/assets/editor/index.html")
                    }) {
                        Text("Reload Editor")
                    }
                }
            }
        } else if (!editorReady) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(modifier = Modifier.size(28.dp))
            }
        }
    }
}

@Composable
fun EditorTabStrip(
    tabs: List<EditorTab>,
    activeTabId: String?,
    onSelectTab: (String) -> Unit,
    onCloseTab: (EditorTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val scrollState = rememberScrollState()
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(scrollState)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                tabs.forEach { tab ->
                    val selected = tab.tabId == activeTabId
                    val lang = CodeLanguage.fromFileName(tab.fileName)
                    Surface(
                        color = if (selected) {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                        },
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .height(40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onSelectTab(tab.tabId) }
                            .testTag("editor_tab_${tab.fileName}")
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 10.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = lang.shortBadge,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = tab.fileName,
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (tab.isDirty) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(LocalJCodeColors.current.modified)
                                )
                            }
                            IconButton(
                                onClick = { onCloseTab(tab) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Close ${tab.fileName}",
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
fun QuickSymbolBar(
    onInsertSymbol: (String) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onToggleFind: () -> Unit,
    modifier: Modifier = Modifier
) {
    val symbols = listOf(
        "Tab" to "  ",
        "{}" to "{}",
        "()" to "()",
        "[]" to "[]",
        "<>" to "<>",
        ";" to ";",
        "=" to "=",
        "/" to "/",
        "\"\"" to "\"\"",
        "''" to "''",
        ":" to ":",
        "=>" to " => "
    )
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                IconButton(
                    onClick = onUndo,
                    modifier = Modifier.minimumInteractiveComponentSize().testTag("editor_undo_btn")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo", modifier = Modifier.size(18.dp))
                }
                IconButton(
                    onClick = onRedo,
                    modifier = Modifier.minimumInteractiveComponentSize().testTag("editor_redo_btn")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Redo", modifier = Modifier.size(18.dp))
                }
                IconButton(
                    onClick = onToggleFind,
                    modifier = Modifier.minimumInteractiveComponentSize().testTag("editor_find_btn")
                ) {
                    Icon(Icons.Default.Search, contentDescription = "Find and Replace", modifier = Modifier.size(18.dp))
                }
                symbols.forEach { (label, insert) ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onInsertSymbol(insert) }
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FindReplaceBar(
    visible: Boolean,
    query: String,
    replace: String,
    caseSensitive: Boolean,
    onParamsChanged: (String, String, Boolean) -> Unit,
    onFindNext: () -> Unit,
    onFindPrev: () -> Unit,
    onReplaceOne: () -> Unit,
    onReplaceAll: () -> Unit,
    onClose: () -> Unit
) {
    AnimatedVisibility(visible = visible) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 3.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { onParamsChanged(it, replace, caseSensitive) },
                        placeholder = { Text("Find...") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("find_query_input")
                    )
                    IconButton(onClick = onFindPrev) {
                        Icon(Icons.Default.ArrowUpward, contentDescription = "Previous match")
                    }
                    IconButton(onClick = onFindNext) {
                        Icon(Icons.Default.ArrowDownward, contentDescription = "Next match")
                    }
                    TextButton(onClick = { onParamsChanged(query, replace, !caseSensitive) }) {
                        Text(if (caseSensitive) "Aa*" else "Aa")
                    }
                    IconButton(onClick = onClose) {
                        Icon(Icons.Default.Close, contentDescription = "Close find bar")
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = replace,
                        onValueChange = { onParamsChanged(query, it, caseSensitive) },
                        placeholder = { Text("Replace with...") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("replace_query_input")
                    )
                    TextButton(onClick = onReplaceOne) {
                        Text("Replace")
                    }
                    TextButton(onClick = onReplaceAll) {
                        Icon(Icons.Default.FindReplace, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("All")
                    }
                }
            }
        }
    }
}

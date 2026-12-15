package com.example.feature.workspace

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.common.LocalAppStrings
import com.example.core.model.SystemTerminalWindowMode
import com.example.core.model.TerminalEntry
import com.example.core.model.TerminalLineKind
import com.example.terminal.TabCompletionResult
import com.example.ui.theme.JetBrainsMono
import java.io.File

private object TermuxPalette {
    val Background = Color(0xFF0B0D0F)
    val HeaderSurface = Color(0xFF161B22)
    val DockSurface = Color(0xFF131820)
    val ExtraKeyBg = Color(0xFF1E2530)
    val ExtraKeyActiveBg = Color(0xFF1F4B36)
    val PromptAccent = Color(0xFF4ADE80)
    val StdoutText = Color(0xFFD7F9E9)
    val StderrText = Color(0xFFFF6B6B)
    val InfoText = Color(0xFF8B949E)
    val SelectedLineBg = Color(0xFF193C2C)
    val Border = Color(0xFF283240)
    val Scrim = Color(0x99000000)
}

@Composable
fun SystemTermuxTerminalOverlay(
    visible: Boolean,
    windowMode: SystemTerminalWindowMode,
    lines: List<TerminalEntry>,
    cwdPath: String,
    homeDirPath: String,
    prefixDirPath: String,
    activeLevel: Int,
    isRunning: Boolean,
    selectedLineIds: Set<String>,
    commandHistory: List<String>,
    terminalFontSizeSp: Int,
    onToggleWindowMode: () -> Unit,
    onMinimize: () -> Unit,
    onClose: () -> Unit,
    onRunCommand: (String) -> Unit,
    onInterrupt: () -> Unit,
    onSendEof: () -> Unit = {},
    onTabComplete: (String) -> TabCompletionResult,
    onShowTabSuggestions: (List<String>) -> Unit,
    onRequestSharedStorageSaf: () -> Unit,
    onToggleLineSelection: (String) -> Unit,
    onSelectAllLines: () -> Unit,
    onClearLineSelection: () -> Unit,
    onCopyAll: () -> Unit,
    onCopySelected: () -> Unit,
    onOpenTerminalLevels: () -> Unit
) {
    val strings = LocalAppStrings.current
    var inputField by remember { mutableStateOf(TextFieldValue("")) }
    var historyIndex by remember { mutableIntStateOf(-1) }
    var ctrlArmed by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    BackHandler(enabled = visible) {
        onMinimize()
    }

    LaunchedEffect(lines.size, visible) {
        if (visible) {
            listState.animateScrollToItem(lines.size)
        }
    }

    LaunchedEffect(visible) {
        if (visible) {
            runCatching {
                focusRequester.requestFocus()
                keyboardController?.show()
            }
        }
    }

    val heightFraction by animateFloatAsState(
        targetValue = if (windowMode == SystemTerminalWindowMode.FULLSCREEN) 1f else 0.58f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "termux_height_fraction"
    )

    val shortPrompt = remember(cwdPath, homeDirPath, prefixDirPath) {
        when {
            cwdPath.isBlank() || cwdPath == homeDirPath -> "~"
            homeDirPath.isNotBlank() && cwdPath.startsWith("$homeDirPath/") -> "~" + cwdPath.removePrefix(homeDirPath)
            cwdPath == prefixDirPath -> "\$PREFIX"
            prefixDirPath.isNotBlank() && cwdPath.startsWith("$prefixDirPath/") -> "\$PREFIX" + cwdPath.removePrefix(prefixDirPath)
            cwdPath == "/storage/emulated/0" || cwdPath == "/sdcard" -> "/sdcard"
            cwdPath.startsWith("/storage/emulated/0/") -> "/sdcard/" + cwdPath.removePrefix("/storage/emulated/0/")
            else -> File(cwdPath).name.ifBlank { "/" }
        }
    }

    val submitInlineCommand: (String) -> Unit = { rawText ->
        val cmd = rawText.replace("\r\n", "\n").trimStart('\n').trimEnd('\n')
        if (cmd.isNotEmpty()) {
            if (ctrlArmed && cmd.equals("l", ignoreCase = true)) {
                onRunCommand("clear")
            } else {
                onRunCommand(cmd)
            }
        } else {
            onRunCommand("")
        }
        inputField = TextFieldValue("")
        historyIndex = -1
        ctrlArmed = false
    }

    val focusTerminalInput: () -> Unit = {
        runCatching {
            focusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(initialOffsetY = { -it }) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { -it }) + fadeOut()
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .testTag("system_termux_overlay")
        ) {
            val overlayHeight = maxHeight * heightFraction
            if (windowMode == SystemTerminalWindowMode.HALF_SCREEN) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(TermuxPalette.Scrim)
                        .clickable(onClick = onMinimize)
                )
            }

            Surface(
                color = TermuxPalette.Background,
                shape = if (windowMode == SystemTerminalWindowMode.HALF_SCREEN) {
                    RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp)
                } else {
                    RoundedCornerShape(0.dp)
                },
                border = if (windowMode == SystemTerminalWindowMode.HALF_SCREEN) {
                    BorderStroke(1.dp, TermuxPalette.PromptAccent.copy(alpha = 0.35f))
                } else null,
                tonalElevation = 8.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(overlayHeight)
                    .align(Alignment.TopCenter)
                    .clickable(enabled = false) {}
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .then(if (windowMode == SystemTerminalWindowMode.FULLSCREEN) Modifier.navigationBarsPadding() else Modifier)
                        .imePadding()
                ) {
                    // Header Bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(TermuxPalette.HeaderSurface)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Terminal,
                            contentDescription = null,
                            tint = TermuxPalette.PromptAccent,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = strings.termuxTitle,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = TermuxPalette.StdoutText,
                                    maxLines = 1
                                )
                                Surface(
                                    color = TermuxPalette.ExtraKeyActiveBg,
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable(onClick = onOpenTerminalLevels)
                                ) {
                                    Text(
                                        text = "L$activeLevel · bash",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TermuxPalette.PromptAccent,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(
                                text = "$shortPrompt · HOME & \$PREFIX",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = JetBrainsMono,
                                color = TermuxPalette.InfoText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        IconButton(
                            onClick = onRequestSharedStorageSaf,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("termux_setup_storage_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.FolderOpen,
                                contentDescription = strings.setupSharedStorageCd,
                                tint = TermuxPalette.PromptAccent
                            )
                        }

                        IconButton(
                            onClick = onCopyAll,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("termux_copy_all_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = strings.copyAllBtn,
                                tint = TermuxPalette.StdoutText
                            )
                        }

                        IconButton(
                            onClick = onToggleWindowMode,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("termux_toggle_mode_btn")
                        ) {
                            Icon(
                                imageVector = if (windowMode == SystemTerminalWindowMode.FULLSCREEN) {
                                    Icons.Default.FullscreenExit
                                } else {
                                    Icons.Default.Fullscreen
                                },
                                contentDescription = if (windowMode == SystemTerminalWindowMode.FULLSCREEN) {
                                    strings.halfScreenMode
                                } else {
                                    strings.fullscreenMode
                                },
                                tint = TermuxPalette.StdoutText
                            )
                        }

                        IconButton(
                            onClick = onMinimize,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("termux_minimize_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Remove,
                                contentDescription = strings.minimizePanel,
                                tint = TermuxPalette.StdoutText
                            )
                        }

                        IconButton(
                            onClick = onClose,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("termux_close_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = strings.close,
                                tint = TermuxPalette.StdoutText
                            )
                        }
                    }

                    if (isRunning) {
                        LinearProgressIndicator(
                            color = TermuxPalette.PromptAccent,
                            trackColor = TermuxPalette.HeaderSurface,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    // Contextual Selection Bar when transcript lines are tapped
                    AnimatedVisibility(visible = selectedLineIds.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(TermuxPalette.ExtraKeyActiveBg)
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = String.format(strings.selectedCountFormat, selectedLineIds.size),
                                style = MaterialTheme.typography.labelMedium,
                                color = TermuxPalette.PromptAccent,
                                fontWeight = FontWeight.SemiBold
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(
                                    onClick = onCopySelected,
                                    modifier = Modifier.testTag("termux_copy_selected_btn")
                                ) {
                                    Icon(
                                        Icons.Default.ContentCopy,
                                        contentDescription = null,
                                        tint = TermuxPalette.StdoutText,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(strings.copySelectedBtn, color = TermuxPalette.StdoutText, maxLines = 1)
                                }
                                TextButton(
                                    onClick = onSelectAllLines,
                                    modifier = Modifier.testTag("termux_select_all_btn")
                                ) {
                                    Icon(
                                        Icons.Default.SelectAll,
                                        contentDescription = null,
                                        tint = TermuxPalette.StdoutText,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(strings.selectAllBtn, color = TermuxPalette.StdoutText, maxLines = 1)
                                }
                                TextButton(
                                    onClick = onClearLineSelection,
                                    modifier = Modifier.testTag("termux_clear_selection_btn")
                                ) {
                                    Text(strings.clearSelectionBtn, color = TermuxPalette.InfoText, maxLines = 1)
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = TermuxPalette.Border)

                    // Direct Terminal Buffer Canvas (Inline prompt & cursor directly inside terminal — no bottom input box)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .background(TermuxPalette.Background)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                focusTerminalInput()
                            }
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            items(lines, key = { it.id }) { line ->
                                val isSelected = line.id in selectedLineIds
                                val textColor = when (line.kind) {
                                    TerminalLineKind.COMMAND -> TermuxPalette.PromptAccent
                                    TerminalLineKind.STDERR -> TermuxPalette.StderrText
                                    TerminalLineKind.INFO -> TermuxPalette.InfoText
                                    TerminalLineKind.STDOUT -> TermuxPalette.StdoutText
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(if (isSelected) TermuxPalette.SelectedLineBg else Color.Transparent)
                                        .clickable {
                                            if (selectedLineIds.isNotEmpty() || line.text.isNotBlank()) {
                                                onToggleLineSelection(line.id)
                                            }
                                            focusTerminalInput()
                                        }
                                        .padding(horizontal = 4.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = line.text,
                                        fontFamily = JetBrainsMono,
                                        fontSize = terminalFontSizeSp.sp,
                                        lineHeight = (terminalFontSizeSp + 5).sp,
                                        color = textColor
                                    )
                                }
                            }

                            // Active Interactive Terminal Prompt Inline inside Buffer
                            item(key = "active_inline_prompt") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null
                                        ) {
                                            focusTerminalInput()
                                        }
                                        .padding(horizontal = 4.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Text(
                                        text = "$shortPrompt $ ",
                                        fontFamily = JetBrainsMono,
                                        fontSize = terminalFontSizeSp.sp,
                                        lineHeight = (terminalFontSizeSp + 5).sp,
                                        fontWeight = FontWeight.Bold,
                                        color = TermuxPalette.PromptAccent
                                    )
                                    BasicTextField(
                                        value = inputField,
                                        onValueChange = { next ->
                                            if (ctrlArmed && next.text.length > inputField.text.length) {
                                                val addedChar = next.text.lastOrNull()?.lowercaseChar()
                                                ctrlArmed = false
                                                when (addedChar) {
                                                    'c' -> {
                                                        inputField = TextFieldValue("")
                                                        onInterrupt()
                                                    }
                                                    'd' -> {
                                                        inputField = TextFieldValue("")
                                                        onSendEof()
                                                    }
                                                    'l' -> {
                                                        inputField = TextFieldValue("")
                                                        onRunCommand("clear")
                                                    }
                                                    else -> inputField = next
                                                }
                                            } else {
                                                val isSingleEnter = next.text.length - inputField.text.length == 1 &&
                                                    next.text.endsWith('\n') &&
                                                    next.selection.start == next.text.length
                                                if (isSingleEnter) {
                                                    submitInlineCommand(next.text.dropLast(1))
                                                } else {
                                                    inputField = next
                                                }
                                            }
                                        },
                                        textStyle = TextStyle(
                                            fontFamily = JetBrainsMono,
                                            fontSize = terminalFontSizeSp.sp,
                                            lineHeight = (terminalFontSizeSp + 5).sp,
                                            color = TermuxPalette.StdoutText
                                        ),
                                        cursorBrush = SolidColor(TermuxPalette.PromptAccent),
                                        keyboardOptions = KeyboardOptions(
                                            capitalization = KeyboardCapitalization.None,
                                            autoCorrectEnabled = false,
                                            keyboardType = KeyboardType.Ascii,
                                            imeAction = ImeAction.Done
                                        ),
                                        keyboardActions = KeyboardActions(
                                            onDone = { submitInlineCommand(inputField.text) },
                                            onSend = { submitInlineCommand(inputField.text) },
                                            onGo = { submitInlineCommand(inputField.text) }
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 28.dp)
                                            .focusRequester(focusRequester)
                                            .onPreviewKeyEvent { keyEvent ->
                                                if (keyEvent.type == KeyEventType.KeyDown) {
                                                    when {
                                                        keyEvent.key == Key.Enter -> {
                                                            submitInlineCommand(inputField.text)
                                                            true
                                                        }
                                                        keyEvent.key == Key.Tab -> {
                                                            val res = onTabComplete(inputField.text)
                                                            val changed = res.updatedText != inputField.text
                                                            inputField = TextFieldValue(res.updatedText, TextRange(res.updatedText.length))
                                                            if (!changed && res.matches.size > 1) {
                                                                onShowTabSuggestions(res.matches)
                                                            }
                                                            true
                                                        }
                                                        keyEvent.isCtrlPressed && keyEvent.key == Key.C -> {
                                                            inputField = TextFieldValue("")
                                                            ctrlArmed = false
                                                            onInterrupt()
                                                            true
                                                        }
                                                        keyEvent.isCtrlPressed && keyEvent.key == Key.D -> {
                                                            inputField = TextFieldValue("")
                                                            ctrlArmed = false
                                                            onSendEof()
                                                            true
                                                        }
                                                        keyEvent.isCtrlPressed && keyEvent.key == Key.L -> {
                                                            inputField = TextFieldValue("")
                                                            ctrlArmed = false
                                                            onRunCommand("clear")
                                                            true
                                                        }
                                                        else -> false
                                                    }
                                                } else false
                                            }
                                            .testTag("termux_inline_input")
                                    )
                                }
                            }
                        }
                    }

                    // Termux Extra-Keys Dock
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(TermuxPalette.DockSurface)
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val insertToken: (String) -> Unit = { token ->
                            val cur = inputField.text
                            val selStart = inputField.selection.start.coerceIn(0, cur.length)
                            val selEnd = inputField.selection.end.coerceIn(0, cur.length)
                            val updated = buildString {
                                append(cur.substring(0, selStart))
                                append(token)
                                append(cur.substring(selEnd))
                            }
                            val newCursor = selStart + token.length
                            inputField = TextFieldValue(updated, TextRange(newCursor))
                            focusTerminalInput()
                        }

                        TermuxExtraKeyChip(label = "ESC", active = false) {
                            ctrlArmed = false
                            if (inputField.text.isEmpty()) onMinimize() else inputField = TextFieldValue("")
                        }
                        TermuxExtraKeyChip(label = "TAB", active = false) {
                            val res = onTabComplete(inputField.text)
                            val changed = res.updatedText != inputField.text
                            inputField = TextFieldValue(res.updatedText, TextRange(res.updatedText.length))
                            if (!changed && res.matches.size > 1) {
                                onShowTabSuggestions(res.matches)
                            }
                            focusTerminalInput()
                        }
                        TermuxExtraKeyChip(label = "CTRL", active = ctrlArmed) {
                            ctrlArmed = !ctrlArmed
                            focusTerminalInput()
                        }
                        TermuxExtraKeyChip(label = "/", active = false) { insertToken("/") }
                        TermuxExtraKeyChip(label = "-", active = false) { insertToken("-") }
                        TermuxExtraKeyChip(label = "~", active = false) { insertToken("~") }
                        TermuxExtraKeyChip(label = "|", active = false) { insertToken("|") }
                        TermuxExtraKeyChip(label = "&", active = false) { insertToken("&& ") }
                        TermuxExtraKeyChip(label = "\$HOME", active = false) { insertToken("\$HOME") }
                        TermuxExtraKeyChip(label = "\$PREFIX", active = false) { insertToken("\$PREFIX") }
                        TermuxExtraKeyChip(label = "↑", active = false) {
                            if (commandHistory.isNotEmpty()) {
                                val nextIdx = if (historyIndex == -1) commandHistory.lastIndex else (historyIndex - 1).coerceAtLeast(0)
                                historyIndex = nextIdx
                                val cmd = commandHistory[nextIdx]
                                inputField = TextFieldValue(cmd, TextRange(cmd.length))
                            }
                            focusTerminalInput()
                        }
                        TermuxExtraKeyChip(label = "↓", active = false) {
                            if (commandHistory.isNotEmpty() && historyIndex != -1) {
                                if (historyIndex < commandHistory.lastIndex) {
                                    historyIndex += 1
                                    val cmd = commandHistory[historyIndex]
                                    inputField = TextFieldValue(cmd, TextRange(cmd.length))
                                } else {
                                    historyIndex = -1
                                    inputField = TextFieldValue("")
                                }
                            }
                            focusTerminalInput()
                        }
                        TermuxExtraKeyChip(label = "CTRL+C", active = false) {
                            ctrlArmed = false
                            inputField = TextFieldValue("")
                            onInterrupt()
                            focusTerminalInput()
                        }
                        TermuxExtraKeyChip(
                            label = "CTRL+D",
                            active = false,
                            modifier = Modifier.testTag("termux_ctrl_d_btn")
                        ) {
                            ctrlArmed = false
                            inputField = TextFieldValue("")
                            onSendEof()
                            focusTerminalInput()
                        }
                        TermuxExtraKeyChip(label = "CTRL+L", active = false) {
                            ctrlArmed = false
                            onRunCommand("clear")
                            focusTerminalInput()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TermuxExtraKeyChip(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        color = if (active) TermuxPalette.ExtraKeyActiveBg else TermuxPalette.ExtraKeyBg,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (active) TermuxPalette.PromptAccent else TermuxPalette.Border
        ),
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 40.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Text(
                text = label,
                fontFamily = JetBrainsMono,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (active) TermuxPalette.PromptAccent else TermuxPalette.StdoutText
            )
        }
    }
}

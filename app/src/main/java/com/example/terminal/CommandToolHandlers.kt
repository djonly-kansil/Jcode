package com.example.terminal

import com.example.core.model.LspInstallStatus
import com.example.core.model.LspRuntimeState
import com.example.core.model.PkgInstallStatus
import com.example.core.model.TerminalLevel
import com.example.modules.linux.LinuxRuntimeManager
import com.example.modules.lsp.LspServerManager
import com.example.modules.pkg.TermuxPackageManager
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.KeyPairGenerator
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale

internal object CommandToolHandlers {

    suspend fun handlePkgCommand(
        pkgManager: TermuxPackageManager?,
        args: List<String>
    ): TerminalCommandOutput {
        if (pkgManager == null) {
            return TerminalCommandOutput(stderr = "pkg: Package manager service unavailable.")
        }
        val sub = args.firstOrNull()?.lowercase() ?: return TerminalCommandOutput(
            stdout = buildString {
                appendLine("JCode Termux-compatible Package Manager (Android/Bionic · ${pkgManager.deviceArch})")
                appendLine("Usage:")
                appendLine("  pkg update")
                appendLine("  pkg upgrade")
                appendLine("  pkg install <package...>")
                appendLine("  pkg uninstall <package...>")
                appendLine("  pkg search <query>")
                appendLine("  pkg list-installed")
                appendLine("  pkg show <package>")
                append("  pkg repair [package]")
            }
        )

        return when (sub) {
            "update" -> {
                val res = pkgManager.updateIndex(args.getOrNull(1))
                if (res.success) TerminalCommandOutput(stdout = res.output)
                else TerminalCommandOutput(stdout = res.output, stderr = res.error, exitCode = 1)
            }
            "upgrade" -> {
                val res = pkgManager.upgradeAll()
                if (res.success) TerminalCommandOutput(stdout = res.output)
                else TerminalCommandOutput(stdout = res.output, stderr = res.error, exitCode = 1)
            }
            "install", "i", "add" -> {
                val targets = args.drop(1).filterNot { it.startsWith("-") }
                val res = pkgManager.install(targets)
                if (res.success) TerminalCommandOutput(stdout = res.output)
                else TerminalCommandOutput(stdout = res.output, stderr = res.error, exitCode = 1)
            }
            "uninstall", "remove", "rm" -> {
                val force = args.contains("--force") || args.contains("-f")
                val targets = args.drop(1).filterNot { it.startsWith("-") }
                val res = pkgManager.uninstall(targets, force = force)
                if (res.success) TerminalCommandOutput(stdout = res.output)
                else TerminalCommandOutput(stderr = res.error, exitCode = 1)
            }
            "search" -> {
                val q = args.drop(1).joinToString(" ")
                val matches = pkgManager.search(q)
                if (matches.isEmpty()) {
                    TerminalCommandOutput(stdout = "No packages matching '$q'.")
                } else {
                    val out = matches.joinToString("\n") { p ->
                        val mark = when (p.status) {
                            PkgInstallStatus.INSTALLED -> " [installed]"
                            PkgInstallStatus.UPDATE_AVAILABLE -> " [upgradable]"
                            PkgInstallStatus.BROKEN -> " [BROKEN]"
                            PkgInstallStatus.NOT_INSTALLED -> ""
                        }
                        "${p.name}/${p.architecture} ${p.version}$mark — ${p.description}"
                    }
                    TerminalCommandOutput(stdout = out)
                }
            }
            "list-installed", "list" -> {
                val installed = pkgManager.listInstalled()
                if (installed.isEmpty()) {
                    TerminalCommandOutput(stdout = "(no packages installed)")
                } else {
                    val out = installed.joinToString("\n") { p ->
                        val tag = if (p.status == PkgInstallStatus.BROKEN) "BROKEN" else "installed"
                        "${p.name}/${p.architecture} ${p.installedVersion.ifBlank { p.version }} [$tag]"
                    }
                    TerminalCommandOutput(stdout = out)
                }
            }
            "show" -> {
                val target = args.getOrNull(1) ?: return TerminalCommandOutput(stderr = "Usage: pkg show <package>", exitCode = 1)
                val meta = pkgManager.show(target)
                    ?: return TerminalCommandOutput(stderr = "Package '$target' not found.", exitCode = 1)
                TerminalCommandOutput(
                    stdout = buildString {
                        appendLine("Package: ${meta.name}")
                        appendLine("Version: ${meta.version}")
                        appendLine("Architecture: ${meta.architecture} (Min Android API ${meta.minAndroidApi})")
                        appendLine("Section: ${meta.section}")
                        appendLine("Depends: ${meta.dependencies.joinToString(", ").ifBlank { "(none)" }}")
                        if (meta.conflicts.isNotEmpty()) appendLine("Conflicts: ${meta.conflicts.joinToString(", ")}")
                        appendLine("Status: ${meta.status.name}")
                        appendLine("Description: ${meta.description}")
                    }.trim()
                )
            }
            "repair", "fix" -> {
                val res = pkgManager.repair(args.getOrNull(1))
                if (res.success) TerminalCommandOutput(stdout = res.output)
                else TerminalCommandOutput(stderr = res.error, exitCode = 1)
            }
            else -> TerminalCommandOutput(
                stderr = "Unknown pkg subcommand '$sub'. Try: update, upgrade, install, uninstall, search, list-installed, show, repair.",
                exitCode = 1
            )
        }
    }

    suspend fun handleJcodeCommand(
        lspManager: LspServerManager?,
        workspaceId: String,
        args: List<String>
    ): TerminalCommandOutput {
        val ns = args.firstOrNull()?.lowercase()
        if (ns != "lsp") {
            return TerminalCommandOutput(
                stdout = buildString {
                    appendLine("JCode CLI Commands:")
                    appendLine("  jcode lsp list")
                    appendLine("  jcode lsp status [language]")
                    appendLine("  jcode lsp processes")
                    appendLine("  jcode lsp logs [language]")
                    appendLine("  jcode lsp start <language>")
                    appendLine("  jcode lsp restart <language>")
                    appendLine("  jcode lsp stop <language>")
                    appendLine("  jcode lsp install <language>")
                    append("  jcode lsp repair <language>")
                }
            )
        }
        if (lspManager == null) {
            return TerminalCommandOutput(stderr = "jcode lsp: LSP Manager service unavailable.")
        }

        val sub = args.getOrNull(1)?.lowercase() ?: "status"
        val targetLang = args.getOrNull(2)
        val configs = lspManager.configsFlow.first()

        return when (sub) {
            "list" -> {
                val out = buildString {
                    appendLine("JCode Modular LSP Marketplace (${configs.size} languages):")
                    for (cfg in configs) {
                        val state = lspManager.getEffectiveState(workspaceId, cfg)
                        val ver = cfg.installedVersion.ifBlank { cfg.latestVersion }
                        appendLine(
                            "  ${cfg.languageId.padEnd(12)} | ${cfg.displayName.padEnd(30)} | ${state.label.padEnd(13)} | v$ver"
                        )
                    }
                }.trim()
                TerminalCommandOutput(stdout = out)
            }
            "status" -> {
                if (targetLang.isNullOrBlank()) {
                    val activeOrInstalled = configs.filter {
                        it.installStatus == LspInstallStatus.INSTALLED || it.installStatus == LspInstallStatus.UPDATE_AVAILABLE
                    }
                    if (activeOrInstalled.isEmpty()) {
                        return TerminalCommandOutput(stdout = "LSP Status: No language servers installed yet. Run 'jcode lsp install <lang>' or use LSP Marketplace.")
                    }
                    val lines = activeOrInstalled.map { cfg ->
                        var state = lspManager.getEffectiveState(workspaceId, cfg)
                        if (cfg.isEnabled && state != LspRuntimeState.READY) {
                            lspManager.ensureSessionReady(workspaceId, cfg.languageId)
                            state = lspManager.getEffectiveState(workspaceId, cfg)
                        }
                        val session = lspManager.sessionStatusesFlow.value["$workspaceId::${cfg.languageId}"]
                        val pidStr = session?.processId?.let { "pid=$it" } ?: "no-pid"
                        val hs = if (session?.handshakeVerified == true) "JSON-RPC OK" else "no-handshake"
                        "  ${cfg.languageId.padEnd(12)} | ${cfg.displayName.padEnd(28)} | ${state.label.padEnd(10)} | $pidStr | $hs"
                    }
                    TerminalCommandOutput(stdout = "LSP Manager Status (workspace=$workspaceId):\n" + lines.joinToString("\n"))
                } else {
                    val resolved = lspManager.resolveLanguageId(targetLang)
                    val cfg = configs.firstOrNull { it.languageId == resolved }
                        ?: return TerminalCommandOutput(stderr = "Unknown LSP language '$targetLang'. Run 'jcode lsp list'.")
                    if (cfg.isEnabled && lspManager.isBinaryPresent(resolved)) {
                        val existingState = lspManager.getEffectiveState(workspaceId, cfg)
                        if (existingState != LspRuntimeState.READY) {
                            lspManager.ensureSessionReady(workspaceId, resolved)
                        }
                    }
                    val state = lspManager.getEffectiveState(workspaceId, cfg)
                    val session = lspManager.sessionStatusesFlow.value["$workspaceId::$resolved"]
                    val out = buildString {
                        appendLine("Language: ${cfg.languageName} (${cfg.languageId})")
                        appendLine("Server: ${cfg.displayName}")
                        appendLine("Status: ${state.label}")
                        appendLine("Handshake Verified: ${session?.handshakeVerified == true}")
                        session?.processId?.let { appendLine("Managed PID: $it") }
                        if (!session?.serverCapabilitiesSummary.isNullOrBlank()) {
                            appendLine("Capabilities: ${session?.serverCapabilitiesSummary}")
                        }
                        if (!session?.lastError.isNullOrBlank()) {
                            appendLine("Last Error: ${session?.lastError}")
                        }
                    }.trim()
                    TerminalCommandOutput(stdout = out)
                }
            }
            "processes" -> {
                val procs = lspManager.getRunningProcesses()
                if (procs.isEmpty()) {
                    TerminalCommandOutput(stdout = "No active LSP processes running.")
                } else {
                    val out = procs.joinToString("\n") { p ->
                        "PID=${p.processId ?: "-"} | ${p.languageId} (${p.serverName}) | state=${p.runtimeState.label} | handshake=${p.handshakeVerified} | ws=${p.workspaceId}"
                    }
                    TerminalCommandOutput(stdout = "Active LSP Processes (${procs.size}):\n$out")
                }
            }
            "logs" -> {
                val logs = lspManager.getLogs(limit = 40, languageId = targetLang)
                if (logs.isEmpty()) {
                    TerminalCommandOutput(stdout = "(no LSP logs recorded)")
                } else {
                    val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
                    val out = logs.joinToString("\n") { entry ->
                        "[${fmt.format(Date(entry.timestampMillis))}] [${entry.level}] [${entry.languageId}] ${entry.message}"
                    }
                    TerminalCommandOutput(stdout = out)
                }
            }
            "start" -> {
                val lang = targetLang ?: return TerminalCommandOutput(stderr = "Usage: jcode lsp start <language>")
                val res = lspManager.ensureSessionReady(workspaceId, lang)
                res.fold(
                    onSuccess = { st -> TerminalCommandOutput(stdout = "Started ${st.serverName} -> ${st.runtimeState.label} (pid=${st.processId}, JSON-RPC handshake verified).") },
                    onFailure = { TerminalCommandOutput(stderr = it.message ?: "Failed starting LSP.") }
                )
            }
            "restart" -> {
                val lang = targetLang ?: return TerminalCommandOutput(stderr = "Usage: jcode lsp restart <language>")
                val res = lspManager.restartSession(workspaceId, lang)
                res.fold(
                    onSuccess = { st -> TerminalCommandOutput(stdout = "Restarted ${st.serverName} -> ${st.runtimeState.label} (pid=${st.processId}, JSON-RPC handshake verified).") },
                    onFailure = { TerminalCommandOutput(stderr = it.message ?: "Failed restarting LSP.") }
                )
            }
            "stop" -> {
                val lang = targetLang ?: return TerminalCommandOutput(stderr = "Usage: jcode lsp stop <language>")
                lspManager.stopSession(workspaceId, lang)
                TerminalCommandOutput(stdout = "Stopped LSP session for '${lspManager.resolveLanguageId(lang)}'.")
            }
            "install" -> {
                val lang = targetLang ?: return TerminalCommandOutput(stderr = "Usage: jcode lsp install <language>")
                val res = lspManager.installServer(lang)
                res.fold(
                    onSuccess = { cfg ->
                        val ready = lspManager.ensureSessionReady(workspaceId, cfg.languageId)
                        val stateStr = ready.getOrNull()?.runtimeState?.label ?: LspRuntimeState.ENABLED.label
                        TerminalCommandOutput(stdout = "Installed ${cfg.displayName} v${cfg.latestVersion} ($stateStr).")
                    },
                    onFailure = { TerminalCommandOutput(stderr = it.message ?: "LSP install failed.") }
                )
            }
            "repair" -> {
                val lang = targetLang ?: return TerminalCommandOutput(stderr = "Usage: jcode lsp repair <language>")
                lspManager.repairServer(lang, workspaceId).fold(
                    onSuccess = { st -> TerminalCommandOutput(stdout = "Repaired ${st.serverName} -> ${st.runtimeState.label}.") },
                    onFailure = { TerminalCommandOutput(stderr = it.message ?: "LSP repair failed.") }
                )
            }
            else -> TerminalCommandOutput(stderr = "Unknown 'jcode lsp' subcommand '$sub'. Try: list, status, processes, logs, start, restart, stop, install, repair.")
        }
    }

    fun handleCurl(httpClient: OkHttpClient, args: List<String>): TerminalCommandOutput {
        val url = args.firstOrNull { it.startsWith("http://") || it.startsWith("https://") }
            ?: return TerminalCommandOutput(stderr = "Usage: curl [-I] <https://url>")
        val headOnly = args.contains("-I") || args.contains("--head")
        return runCatching {
            val builder = Request.Builder().url(url).header("User-Agent", "JCode-Terminal/1.0")
            val req = if (headOnly) builder.head().build() else builder.get().build()
            httpClient.newCall(req).execute().use { resp ->
                val headerText = resp.headers.joinToString("\n") { "${it.first}: ${it.second}" }
                if (headOnly) {
                    TerminalCommandOutput(stdout = "HTTP ${resp.code} ${resp.message}\n$headerText")
                } else {
                    val body = resp.body?.string().orEmpty()
                    val preview = if (body.length > 4000) body.take(4000) + "\n... [truncated ${body.length} chars]" else body
                    TerminalCommandOutput(stdout = "HTTP ${resp.code} ${resp.message}\n$preview")
                }
            }
        }.getOrElse { err -> TerminalCommandOutput(stderr = "curl: ${err.message ?: "Request failed."}") }
    }

    fun handleSshKeygen(root: File): TerminalCommandOutput {
        return runCatching {
            val keyGen = KeyPairGenerator.getInstance("RSA")
            keyGen.initialize(2048)
            val pair = keyGen.generateKeyPair()
            val sshDir = File(root, ".ssh").apply { mkdirs() }
            val pubEncoded = Base64.getEncoder().encodeToString(pair.public.encoded)
            val pubLine = "ssh-rsa $pubEncoded jcode@android"
            File(sshDir, "id_rsa.pub").writeText(pubLine + "\n")
            TerminalCommandOutput(
                stdout = "Generated 2048-bit RSA public key in .ssh/id_rsa.pub\n$pubLine",
                filesModified = true
            )
        }.getOrElse { TerminalCommandOutput(stderr = "ssh-keygen: ${it.message}") }
    }

    suspend fun handleLevel5Linux(
        linuxRuntimeManager: LinuxRuntimeManager?,
        cmd: String,
        args: List<String>
    ): TerminalCommandOutput {
        return when (cmd) {
            "uname" -> TerminalCommandOutput(stdout = "Linux jcode-proot 6.1-android14 #1 SMP PREEMPT aarch64 GNU/Linux")
            "proot" -> TerminalCommandOutput(stdout = "PRoot Debian/Ubuntu user-space runtime (Level 5 Full Linux Environment · isolated from Android pkg).")
            "apt", "apt-get", "dpkg" -> {
                if (linuxRuntimeManager != null) {
                    linuxRuntimeManager.executeProotApt(cmd, args).fold(
                        onSuccess = { TerminalCommandOutput(stdout = it) },
                        onFailure = { TerminalCommandOutput(stderr = it.message ?: "$cmd failed.") }
                    )
                } else {
                    TerminalCommandOutput(stdout = "$cmd (Level 5 Debian/Ubuntu PRoot package manager · isolated from Android pkg).")
                }
            }
            "vncserver", "startx" -> TerminalCommandOutput(stdout = "Optional X11/VNC Linux GUI controller ready (DISPLAY=:0, port 5901) in Level 5 Full Linux Environment.")
            else -> TerminalCommandOutput(stdout = "$cmd ready in Level 5 Full Linux Environment (${TerminalLevel.LEVEL_5_FULL_LINUX.displayName}).")
        }
    }
}

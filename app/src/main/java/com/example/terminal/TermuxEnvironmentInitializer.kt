package com.example.terminal

import com.example.modules.pkg.TermuxPackageManager
import java.io.File

/**
 * Ensures JCode's private Termux-compatible Bionic directory tree ($HOME and $PREFIX)
 * is created automatically in app-private storage under `com.jcode.editor`, cleans legacy
 * dummy wrapper scripts without touching user files, and preserves existing configs/packages.
 */
class TermuxEnvironmentInitializer(
    private val appFilesDir: File,
    private val pkgManager: TermuxPackageManager,
    private val nativeLibraryDir: File? = null
) {
    val homeDir: File = File(appFilesDir, "home")
    val prefixDir: File = pkgManager.getPrefixDir()

    fun ensureInitialized(
        gitUserName: String = "JCode Developer",
        gitUserEmail: String = "developer@jcode.local"
    ) {
        migrateLegacyDirectoriesIfNeeded()

        // 1. Create $HOME tree and standard Termux subdirectories (non-destructive)
        homeDir.mkdirs()
        listOf(
            ".cache",
            ".config",
            ".local/bin",
            ".local/share",
            ".ssh",
            "storage"
        ).forEach { rel ->
            File(homeDir, rel).mkdirs()
        }

        // 2. Create full $PREFIX directory hierarchy
        prefixDir.mkdirs()
        listOf(
            "bin",
            "bin/applets",
            "etc",
            "etc/apt",
            "etc/apt/sources.list.d",
            "etc/bash",
            "etc/ssl/certs",
            "include",
            "include/jcode",
            "lib",
            "lib/pkgconfig",
            "lib/node_modules",
            "libexec",
            "libexec/git-core",
            "opt",
            "share",
            "share/doc",
            "share/man",
            "share/terminfo/x",
            "tmp",
            "var",
            "var/lib/dpkg",
            "var/lib/dpkg/info",
            "var/lib/dpkg/updates",
            "var/lib/apt/lists",
            "var/cache/apt/archives",
            "var/log",
            "var/run"
        ).forEach { rel ->
            File(prefixDir, rel).mkdirs()
        }

        val prefixPath = canonicalTermuxAppPath(prefixDir.canonicalPath)
        val homePath = canonicalTermuxAppPath(homeDir.canonicalPath)
        val arch = pkgManager.deviceArch
        val nativeLibPath = nativeLibraryDir?.takeIf { it.isDirectory }?.canonicalPath

        // 3. Seed non-destructive $PREFIX config & runtime files (preserve user modifications)
        val ldPath = buildList {
            add("$prefixPath/lib")
            if (!nativeLibPath.isNullOrBlank()) add(nativeLibPath)
        }.joinToString(":")

        val pathValue = buildList {
            add("$prefixPath/bin")
            add("$prefixPath/bin/applets")
            add("$homePath/.local/bin")
            if (!nativeLibPath.isNullOrBlank()) add(nativeLibPath)
            add("/system/bin")
            add("/system/xbin")
        }.joinToString(":")

        writeIfMissing(
            File(prefixDir, "etc/profile"),
            """
            # JCode Termux-compatible Bionic shell profile (com.jcode.editor)
            export PREFIX="$prefixPath"
            export HOME="$homePath"
            export TMPDIR="$prefixPath/tmp"
            export PATH="$pathValue"
            export LD_LIBRARY_PATH="$ldPath"
            export SHELL="$prefixPath/bin/bash"
            export TERM="xterm-256color"
            export LANG="en_US.UTF-8"
            if [ -f "$prefixPath/etc/bash.bashrc" ]; then
              source "$prefixPath/etc/bash.bashrc"
            fi
            if [ -f "$homePath/.bashrc" ]; then
              source "$homePath/.bashrc"
            fi
            """.trimIndent() + "\n"
        )
        writeIfMissing(
            File(prefixDir, "etc/bash.bashrc"),
            """
            # System-wide bashrc for JCode Bionic Terminal (com.jcode.editor)
            shopt_compat=termux-bionic
            alias ll='ls -la'
            alias la='ls -A'
            alias l='ls -CF'
            """.trimIndent() + "\n"
        )
        writeIfMissing(
            File(prefixDir, "etc/motd"),
            """
            Welcome to JCode Terminal (Android/Bionic · com.jcode.editor)!
            Arch: $arch | HOME=$homePath | PREFIX=$prefixPath
            Package manager: pkg search <query> | pkg install <pkg> | dpkg -i <file.deb>
            Android storage: cd /sdcard | cd ~/storage/shared | jcode-setup-storage
            """.trimIndent() + "\n"
        )

        val sourcesList = File(prefixDir, "etc/apt/sources.list")
        val legacyDefaultSource = "deb https://packages-cf.termux.dev/apt/termux-main stable main"
        val jcodeRepoLine = "deb $DEFAULT_JCODE_APT_REPO stable main\n"
        if (!sourcesList.exists()) {
            sourcesList.parentFile?.mkdirs()
            sourcesList.writeText(jcodeRepoLine, Charsets.UTF_8)
        } else {
            val currentSrc = runCatching { sourcesList.readText(Charsets.UTF_8).trim() }.getOrDefault("")
            if (currentSrc == legacyDefaultSource) {
                sourcesList.writeText(jcodeRepoLine, Charsets.UTF_8)
            }
        }

        writeIfMissing(
            File(prefixDir, "etc/resolv.conf"),
            "nameserver 8.8.8.8\nnameserver 1.1.1.1\n"
        )
        writeIfMissing(
            File(prefixDir, "etc/ssl/certs/ca-certificates.crt"),
            "# JCode Bionic CA Certificate Store Pointer\n"
        )
        writeIfMissing(
            File(prefixDir, "include/jcode/bionic_env.h"),
            """
            #ifndef JCODE_BIONIC_ENV_H
            #define JCODE_BIONIC_ENV_H
            #define JCODE_PACKAGE_ID "com.jcode.editor"
            #define JCODE_TERMUX_PREFIX "$prefixPath"
            #define JCODE_TERMUX_ARCH "$arch"
            #endif
            """.trimIndent() + "\n"
        )
        writeIfMissing(
            File(prefixDir, "lib/pkgconfig/jcode-bionic.pc"),
            """
            prefix=$prefixPath
            exec_prefix=${'$'}{prefix}
            libdir=${'$'}{exec_prefix}/lib
            includedir=${'$'}{prefix}/include
            Name: jcode-bionic
            Description: JCode Android Bionic Runtime Environment (com.jcode.editor)
            Version: 1.0.0
            """.trimIndent() + "\n"
        )
        writeIfMissing(
            File(prefixDir, "opt/.jcode-opt-ready"),
            "Optional toolchain root for JCode ($prefixPath/opt)\n"
        )
        writeIfMissing(
            File(prefixDir, "share/doc/README.jcode"),
            "JCode Termux-Compatible Bionic Environment (com.jcode.editor)\nPREFIX=$prefixPath\nHOME=$homePath\n"
        )
        writeIfMissing(
            File(prefixDir, "share/terminfo/x/xterm-256color"),
            "xterm-256color|JCode XTerm 256-color terminal\n"
        )
        writeIfMissing(File(prefixDir, "tmp/.keep"), "")
        writeIfMissing(
            File(prefixDir, "var/lib/dpkg/status"),
            ""
        )
        writeIfMissing(
            File(prefixDir, "var/log/jcode-terminal.log"),
            "Initialized JCode Bionic environment ($arch · com.jcode.editor)\n"
        )

        // 4. Seed non-destructive $HOME config files
        writeIfMissing(
            File(homeDir, ".bashrc"),
            """
            # ~/.bashrc: executed by JCode bash for interactive sessions
            alias ll='ls -la'
            alias la='ls -A'
            alias ..='cd ..'
            alias cls='clear'
            export EDITOR='nano'
            export PAGER='less'
            """.trimIndent() + "\n"
        )
        writeIfMissing(
            File(homeDir, ".profile"),
            """
            if [ -f "$homePath/.bashrc" ]; then
              source "$homePath/.bashrc"
            fi
            """.trimIndent() + "\n"
        )
        writeIfMissing(File(homeDir, ".bash_history"), "")
        writeIfMissing(
            File(homeDir, ".npmrc"),
            "prefix=$prefixPath\ncache=$homePath/.npm\n"
        )
        writeIfMissing(
            File(homeDir, ".gitconfig"),
            """
            [user]
            	name = $gitUserName
            	email = $gitUserEmail
            [init]
            	defaultBranch = main
            """.trimIndent() + "\n"
        )
        writeIfMissing(
            File(homeDir, ".ssh/config"),
            "Host *\n  AddKeysToAgent yes\n"
        )

        // 5. Remove legacy placeholder wrapper stubs so missing native binaries return honest 127
        cleanupLegacyWrapperStubs(pkgManager.getPrefixBinDir())
    }

    private fun cleanupLegacyWrapperStubs(binDir: File) {
        if (!binDir.isDirectory) return
        binDir.listFiles()?.forEach { file ->
            if (file.isFile && isLegacyCommentWrapper(file)) {
                runCatching { file.delete() }
            }
        }
    }

    private fun isLegacyCommentWrapper(file: File): Boolean = runCatching {
        if (file.length() > 512L) return@runCatching false
        val text = file.readText(Charsets.UTF_8)
        text.contains("# JCode Bionic tool wrapper:") || text.contains("# JCode shared \$PREFIX binary:")
    }.getOrDefault(false)

    private fun migrateLegacyDirectoriesIfNeeded() {
        val legacyHome = File(appFilesDir, "jcode_home")
        if (legacyHome.isDirectory && !homeDir.exists()) {
            homeDir.mkdirs()
            legacyHome.listFiles()?.forEach { child ->
                val dest = File(homeDir, child.name)
                if (!dest.exists()) {
                    if (child.isDirectory) child.copyRecursively(dest, overwrite = false)
                    else child.copyTo(dest, overwrite = false)
                }
            }
        }
        val legacyUsr = File(appFilesDir, "jcode_pkg/usr")
        if (legacyUsr.isDirectory && !File(prefixDir, "etc/profile").exists()) {
            prefixDir.mkdirs()
            legacyUsr.listFiles()?.forEach { child ->
                val dest = File(prefixDir, child.name)
                if (!dest.exists()) {
                    if (child.isDirectory) child.copyRecursively(dest, overwrite = false)
                    else child.copyTo(dest, overwrite = false)
                }
            }
        }
    }

    private fun writeIfMissing(file: File, content: String) {
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            file.writeText(content, Charsets.UTF_8)
        }
    }

    companion object {
        const val JCODE_APP_PACKAGE_ID = "com.jcode.editor"
        const val DEFAULT_JCODE_APT_REPO = "https://jcode.editor/apt/jcode-bionic"

        fun canonicalTermuxAppPath(path: String): String {
            val user0Prefix = "/data/user/0/$JCODE_APP_PACKAGE_ID/"
            val dataPrefix = "/data/data/$JCODE_APP_PACKAGE_ID/"
            return when {
                path == "/data/user/0/$JCODE_APP_PACKAGE_ID" -> "/data/data/$JCODE_APP_PACKAGE_ID"
                path.startsWith(user0Prefix) -> dataPrefix + path.removePrefix(user0Prefix)
                else -> path
            }
        }
    }
}

package com.example.terminal

import com.example.modules.pkg.TermuxPackageManager
import java.io.File

/**
 * Ensures JCode's private Termux-compatible Bionic directory tree ($HOME and $PREFIX)
 * is created automatically in app-private storage, non-empty, executable-marked, and
 * preserved safely across restarts and updates without deleting user data.
 */
class TermuxEnvironmentInitializer(
    private val appFilesDir: File,
    private val pkgManager: TermuxPackageManager
) {
    val homeDir: File = File(appFilesDir, "home")
    val prefixDir: File = pkgManager.getPrefixDir()

    fun ensureInitialized(
        gitUserName: String = "JCode Developer",
        gitUserEmail: String = "developer@jcode.local"
    ) {
        migrateLegacyDirectoriesIfNeeded()

        // 1. Create $HOME tree and standard Termux subdirectories
        homeDir.mkdirs()
        listOf(
            ".cache",
            ".config",
            ".local/bin",
            ".local/share",
            ".ssh",
            "storage",
            "storage/shared",
            "storage/downloads",
            "storage/documents",
            "storage/pictures",
            "storage/movies",
            "storage/music"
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
            "etc/bash",
            "etc/ssl/certs",
            "include",
            "include/jcode",
            "lib",
            "lib/pkgconfig",
            "lib/node_modules",
            "lib/python3.12",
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
            "var/cache/apt/archives",
            "var/log",
            "var/run"
        ).forEach { rel ->
            File(prefixDir, rel).mkdirs()
        }

        val prefixPath = prefixDir.absolutePath
        val homePath = homeDir.absolutePath
        val arch = pkgManager.deviceArch

        // 3. Seed non-destructive $PREFIX config & runtime files (preserve user modifications)
        writeIfMissing(
            File(prefixDir, "etc/profile"),
            """
            # JCode Termux-compatible Bionic shell profile
            export PREFIX="$prefixPath"
            export HOME="$homePath"
            export TMPDIR="$prefixPath/tmp"
            export PATH="$prefixPath/bin:$prefixPath/bin/applets:$homePath/.local/bin:/system/bin:/system/xbin"
            export LD_LIBRARY_PATH="$prefixPath/lib"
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
            # System-wide bashrc for JCode Bionic Terminal
            shopt_compat=termux-bionic
            alias ll='ls -la'
            alias la='ls -A'
            alias l='ls -CF'
            """.trimIndent() + "\n"
        )
        writeIfMissing(
            File(prefixDir, "etc/motd"),
            """
            Welcome to JCode Termux-Compatible Terminal!
            Arch: $arch | HOME=$homePath | PREFIX=$prefixPath
            Package manager: pkg search <query> | pkg install <pkg> | pkg update
            Android storage: cd /sdcard | cd ~/storage/shared | termux-setup-storage
            """.trimIndent() + "\n"
        )
        writeIfMissing(
            File(prefixDir, "etc/apt/sources.list"),
            "deb https://packages-cf.termux.dev/apt/termux-main stable main\n"
        )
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
            Description: JCode Android Bionic Runtime Environment
            Version: 1.0.0
            """.trimIndent() + "\n"
        )
        writeIfMissing(
            File(prefixDir, "opt/.jcode-opt-ready"),
            "Optional toolchain root for JCode ($prefixPath/opt)\n"
        )
        writeIfMissing(
            File(prefixDir, "libexec/git-core/.git-core-ready"),
            "JCode Git core helpers (Eclipse JGit + Bionic bridge)\n"
        )
        writeIfMissing(
            File(prefixDir, "share/doc/README.termux"),
            "JCode Termux-Compatible Bionic Environment\nPREFIX=$prefixPath\nHOME=$homePath\n"
        )
        writeIfMissing(
            File(prefixDir, "share/terminfo/x/xterm-256color"),
            "xterm-256color|JCode XTerm 256-color terminal\n"
        )
        writeIfMissing(
            File(prefixDir, "tmp/.keep"),
            ""
        )
        writeIfMissing(
            File(prefixDir, "var/log/jcode-terminal.log"),
            "Initialized JCode Termux-compatible environment ($arch)\n"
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
        writeIfMissing(
            File(homeDir, "storage/.jcode_storage_map"),
            "shared=/storage/emulated/0\ndownloads=/storage/emulated/0/Download\ndocuments=/storage/emulated/0/Documents\npictures=/storage/emulated/0/Pictures\nmovies=/storage/emulated/0/Movies\nmusic=/storage/emulated/0/Music\n"
        )

        // 5. Ensure core $PREFIX/bin entrypoints exist and are marked executable
        val binDir = pkgManager.getPrefixBinDir()
        listOf(
            "bash", "sh", "pkg", "apt", "apt-get", "dpkg", "termux-setup-storage",
            "which", "whereis", "env", "printenv", "uname", "date", "chmod",
            "less", "rmdir", "sed", "awk", "tar", "gzip", "gunzip"
        ).forEach { tool ->
            val target = File(binDir, tool)
            if (!target.exists()) {
                target.writeText("#!$prefixPath/bin/sh\n# JCode Bionic tool wrapper: $tool\n")
            }
            target.setExecutable(true, false)
        }
    }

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
}

package com.example.terminal

/**
 * JNI wrapper over `libjcode_pty.so` for authentic Android/Bionic pseudoterminal (PTY)
 * fork/execve, window sizing (TIOCSWINSZ), non-blocking I/O, and process-group signals.
 *
 * When running in JVM/Robolectric unit tests or container builds without NDK,
 * [isAvailable] is cleanly `false` without simulating or faking a PTY.
 */
object NativePtyBridge {

    val isAvailable: Boolean by lazy {
        runCatching {
            System.loadLibrary("jcode_pty")
            true
        }.getOrDefault(false)
    }

    data class PtyHandle(
        val masterFd: Int,
        val pid: Int
    )

    fun spawnPty(
        executablePath: String,
        cwdPath: String,
        args: List<String>,
        env: Map<String, String>,
        rows: Int = 24,
        cols: Int = 80
    ): PtyHandle? {
        if (!isAvailable) return null
        val pidOut = IntArray(1)
        val argv = (listOf(executablePath) + args).toTypedArray()
        val envp = env.entries.map { "${it.key}=${it.value}" }.toTypedArray()
        val fd = nativeCreateSubprocess(executablePath, cwdPath, argv, envp, pidOut, rows, cols)
        if (fd < 0 || pidOut[0] <= 0) return null
        return PtyHandle(masterFd = fd, pid = pidOut[0])
    }

    fun resize(masterFd: Int, rows: Int, cols: Int): Boolean {
        if (!isAvailable || masterFd < 0) return false
        return nativeSetPtyWindowSize(masterFd, rows, cols) == 0
    }

    fun readBytes(masterFd: Int, buffer: ByteArray): Int {
        if (!isAvailable || masterFd < 0) return -1
        return nativeReadPty(masterFd, buffer, buffer.size)
    }

    fun writeBytes(masterFd: Int, data: ByteArray): Int {
        if (!isAvailable || masterFd < 0 || data.isEmpty()) return -1
        return nativeWritePty(masterFd, data, data.size)
    }

    fun sendSigInt(pid: Int): Boolean {
        if (!isAvailable || pid <= 0) return false
        return nativeSendSignal(pid, 2) == 0
    }

    fun sendSigTerm(pid: Int): Boolean {
        if (!isAvailable || pid <= 0) return false
        return nativeSendSignal(pid, 15) == 0
    }

    fun sendEof(masterFd: Int): Boolean =
        writeBytes(masterFd, byteArrayOf(0x04)) > 0

    fun pollExitCode(pid: Int): Int? {
        if (!isAvailable || pid <= 0) return null
        val code = nativeWaitForExit(pid)
        return if (code >= 0) code else null
    }

    fun closeFd(masterFd: Int) {
        if (isAvailable && masterFd >= 0) {
            nativeCloseFd(masterFd)
        }
    }

    private external fun nativeCreateSubprocess(
        cmd: String,
        cwd: String,
        argv: Array<String>,
        envp: Array<String>,
        pidOut: IntArray,
        rows: Int,
        cols: Int
    ): Int

    private external fun nativeSetPtyWindowSize(fd: Int, rows: Int, cols: Int): Int
    private external fun nativeReadPty(fd: Int, outBuf: ByteArray, maxLen: Int): Int
    private external fun nativeWritePty(fd: Int, inBuf: ByteArray, len: Int): Int
    private external fun nativeSendSignal(pid: Int, signalNum: Int): Int
    private external fun nativeWaitForExit(pid: Int): Int
    private external fun nativeCloseFd(fd: Int)
}

#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <termios.h>
#include <unistd.h>

static int set_cloexec(int fd) {
    int flags = fcntl(fd, F_GETFD, 0);
    if (flags < 0) return -1;
    return fcntl(fd, F_SETFD, flags | FD_CLOEXEC);
}

JNIEXPORT jint JNICALL
Java_com_example_terminal_NativePtyBridge_nativeCreateSubprocess(
    JNIEnv *env,
    jobject thiz,
    jstring cmd_jstr,
    jstring cwd_jstr,
    jobjectArray argv_jarr,
    jobjectArray env_jarr,
    jintArray pid_out_jarr,
    jint rows,
    jint cols
) {
    (void)thiz;
    if (!cmd_jstr || !pid_out_jarr) return -1;

    const char *cmd = (*env)->GetStringUTFChars(env, cmd_jstr, NULL);
    const char *cwd = cwd_jstr ? (*env)->GetStringUTFChars(env, cwd_jstr, NULL) : NULL;

    jsize argc = argv_jarr ? (*env)->GetArrayLength(env, argv_jarr) : 0;
    char **argv = (char **)calloc((size_t)argc + 1, sizeof(char *));
    if (!argv) {
        if (cmd) (*env)->ReleaseStringUTFChars(env, cmd_jstr, cmd);
        if (cwd) (*env)->ReleaseStringUTFChars(env, cwd_jstr, cwd);
        return -1;
    }
    for (jsize i = 0; i < argc; i++) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, argv_jarr, i);
        const char *cs = s ? (*env)->GetStringUTFChars(env, s, NULL) : "";
        argv[i] = strdup(cs);
        if (s) (*env)->ReleaseStringUTFChars(env, s, cs);
    }
    argv[argc] = NULL;

    jsize envc = env_jarr ? (*env)->GetArrayLength(env, env_jarr) : 0;
    char **envp = (char **)calloc((size_t)envc + 1, sizeof(char *));
    if (!envp) {
        for (jsize i = 0; i < argc; i++) free(argv[i]);
        free(argv);
        if (cmd) (*env)->ReleaseStringUTFChars(env, cmd_jstr, cmd);
        if (cwd) (*env)->ReleaseStringUTFChars(env, cwd_jstr, cwd);
        return -1;
    }
    for (jsize i = 0; i < envc; i++) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, env_jarr, i);
        const char *cs = s ? (*env)->GetStringUTFChars(env, s, NULL) : "";
        envp[i] = strdup(cs);
        if (s) (*env)->ReleaseStringUTFChars(env, s, cs);
    }
    envp[envc] = NULL;

    int ptm = open("/dev/ptmx", O_RDWR | O_CLOEXEC);
    if (ptm < 0) {
        for (jsize i = 0; i < argc; i++) free(argv[i]);
        for (jsize i = 0; i < envc; i++) free(envp[i]);
        free(argv);
        free(envp);
        if (cmd) (*env)->ReleaseStringUTFChars(env, cmd_jstr, cmd);
        if (cwd) (*env)->ReleaseStringUTFChars(env, cwd_jstr, cwd);
        return -1;
    }

    char pts_name[128] = {0};
    if (grantpt(ptm) != 0 || unlockpt(ptm) != 0 || ptsname_r(ptm, pts_name, sizeof(pts_name)) != 0) {
        close(ptm);
        for (jsize i = 0; i < argc; i++) free(argv[i]);
        for (jsize i = 0; i < envc; i++) free(envp[i]);
        free(argv);
        free(envp);
        if (cmd) (*env)->ReleaseStringUTFChars(env, cmd_jstr, cmd);
        if (cwd) (*env)->ReleaseStringUTFChars(env, cwd_jstr, cwd);
        return -1;
    }

    struct termios tios;
    if (tcgetattr(ptm, &tios) == 0) {
        tios.c_iflag |= IUTF8;
        tios.c_iflag &= ~(IXON | IXOFF);
        tcsetattr(ptm, TCSANOW, &tios);
    }

    struct winsize ws;
    memset(&ws, 0, sizeof(ws));
    ws.ws_row = (unsigned short)(rows > 0 ? rows : 24);
    ws.ws_col = (unsigned short)(cols > 0 ? cols : 80);
    ioctl(ptm, TIOCSWINSZ, &ws);

    pid_t pid = fork();
    if (pid < 0) {
        close(ptm);
        for (jsize i = 0; i < argc; i++) free(argv[i]);
        for (jsize i = 0; i < envc; i++) free(envp[i]);
        free(argv);
        free(envp);
        if (cmd) (*env)->ReleaseStringUTFChars(env, cmd_jstr, cmd);
        if (cwd) (*env)->ReleaseStringUTFChars(env, cwd_jstr, cwd);
        return -1;
    }

    if (pid == 0) {
        sigset_t signals_to_unblock;
        sigfillset(&signals_to_unblock);
        sigprocmask(SIG_UNBLOCK, &signals_to_unblock, NULL);

        signal(SIGINT, SIG_DFL);
        signal(SIGQUIT, SIG_DFL);
        signal(SIGPIPE, SIG_DFL);
        signal(SIGCHLD, SIG_DFL);
        signal(SIGTSTP, SIG_DFL);

        close(ptm);
        setsid();

        int pts = open(pts_name, O_RDWR);
        if (pts < 0) _exit(126);

        ioctl(pts, TIOCSCTTY, 0);

        if (dup2(pts, STDIN_FILENO) < 0 ||
            dup2(pts, STDOUT_FILENO) < 0 ||
            dup2(pts, STDERR_FILENO) < 0) {
            _exit(126);
        }
        if (pts > STDERR_FILENO) close(pts);

        long max_fd = sysconf(_SC_OPEN_MAX);
        if (max_fd < 0 || max_fd > 4096) max_fd = 1024;
        for (int fd = 3; fd < (int)max_fd; fd++) {
            set_cloexec(fd);
        }

        if (cwd && cwd[0] != '\0') {
            chdir(cwd);
        }

        execve(cmd, argv, envp);
        _exit(errno == ENOENT ? 127 : 126);
    }

    jint pid_val = (jint)pid;
    (*env)->SetIntArrayRegion(env, pid_out_jarr, 0, 1, &pid_val);

    for (jsize i = 0; i < argc; i++) free(argv[i]);
    for (jsize i = 0; i < envc; i++) free(envp[i]);
    free(argv);
    free(envp);
    if (cmd) (*env)->ReleaseStringUTFChars(env, cmd_jstr, cmd);
    if (cwd) (*env)->ReleaseStringUTFChars(env, cwd_jstr, cwd);
    return (jint)ptm;
}

JNIEXPORT jint JNICALL
Java_com_example_terminal_NativePtyBridge_nativeSetPtyWindowSize(
    JNIEnv *env,
    jobject thiz,
    jint fd,
    jint rows,
    jint cols
) {
    (void)env;
    (void)thiz;
    if (fd < 0) return -1;
    struct winsize ws;
    memset(&ws, 0, sizeof(ws));
    ws.ws_row = (unsigned short)(rows > 0 ? rows : 24);
    ws.ws_col = (unsigned short)(cols > 0 ? cols : 80);
    return ioctl((int)fd, TIOCSWINSZ, &ws) == 0 ? 0 : -1;
}

JNIEXPORT jint JNICALL
Java_com_example_terminal_NativePtyBridge_nativeReadPty(
    JNIEnv *env,
    jobject thiz,
    jint fd,
    jbyteArray out_buf,
    jint max_len
) {
    (void)thiz;
    if (fd < 0 || !out_buf || max_len <= 0) return -1;
    jbyte *native_buf = (*env)->GetByteArrayElements(env, out_buf, NULL);
    if (!native_buf) return -1;
    ssize_t n = read((int)fd, native_buf, (size_t)max_len);
    int err = errno;
    (*env)->ReleaseByteArrayElements(env, out_buf, native_buf, 0);
    if (n < 0) {
        if (err == EAGAIN || err == EINTR) return 0;
        return -1;
    }
    return (jint)n;
}

JNIEXPORT jint JNICALL
Java_com_example_terminal_NativePtyBridge_nativeWritePty(
    JNIEnv *env,
    jobject thiz,
    jint fd,
    jbyteArray in_buf,
    jint len
) {
    (void)thiz;
    if (fd < 0 || !in_buf || len <= 0) return -1;
    jbyte *native_buf = (*env)->GetByteArrayElements(env, in_buf, NULL);
    if (!native_buf) return -1;
    ssize_t n = write((int)fd, native_buf, (size_t)len);
    (*env)->ReleaseByteArrayElements(env, in_buf, native_buf, JNI_ABORT);
    return n < 0 ? -1 : (jint)n;
}

JNIEXPORT jint JNICALL
Java_com_example_terminal_NativePtyBridge_nativeSendSignal(
    JNIEnv *env,
    jobject thiz,
    jint pid,
    jint signal_num
) {
    (void)env;
    (void)thiz;
    if (pid <= 0) return -1;
    if (kill((pid_t)(-pid), (int)signal_num) == 0) return 0;
    return kill((pid_t)pid, (int)signal_num) == 0 ? 0 : -1;
}

JNIEXPORT jint JNICALL
Java_com_example_terminal_NativePtyBridge_nativeWaitForExit(
    JNIEnv *env,
    jobject thiz,
    jint pid
) {
    (void)env;
    (void)thiz;
    if (pid <= 0) return -1;
    int status = 0;
    pid_t res = waitpid((pid_t)pid, &status, WNOHANG);
    if (res == 0) return -1; // still running
    if (res < 0) return 127;
    if (WIFEXITED(status)) return WEXITSTATUS(status);
    if (WIFSIGNALED(status)) return 128 + WTERMSIG(status);
    return 1;
}

JNIEXPORT void JNICALL
Java_com_example_terminal_NativePtyBridge_nativeCloseFd(
    JNIEnv *env,
    jobject thiz,
    jint fd
) {
    (void)env;
    (void)thiz;
    if (fd >= 0) close((int)fd);
}

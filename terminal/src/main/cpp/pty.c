#ifndef _GNU_SOURCE
#define _GNU_SOURCE
#endif
#include <errno.h>
#include <dirent.h>
#include <fcntl.h>
#include <jni.h>
#include <poll.h>
#include <pty.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/eventfd.h>
#include <sys/prctl.h>
#include <sys/wait.h>
#include <unistd.h>

static char **strings(JNIEnv *env, jobjectArray array) {
    const jsize length = (*env)->GetArrayLength(env, array);
    char **result = calloc((size_t)length + 1, sizeof(*result));
    if (!result) return NULL;
    for (jsize i = 0; i < length; ++i) {
        jstring string = (*env)->GetObjectArrayElement(env, array, i);
        const char *value = (*env)->GetStringUTFChars(env, string, NULL);
        if (value) {
            result[i] = strdup(value);
            (*env)->ReleaseStringUTFChars(env, string, value);
        }
        (*env)->DeleteLocalRef(env, string);
        if (!result[i]) {
            while (i > 0) free(result[--i]);
            free(result);
            return NULL;
        }
    }
    return result;
}

static void release(char **array) {
    if (!array) return;
    for (char **value = array; *value; ++value) free(*value);
    free(array);
}

// A translated fork can stall in a runtime lock before the child even reaches setsid.
// Wait for CLOEXEC on a private descriptor. Never replay a command after an uncertain launch.
static pid_t spawn_command(int *fd, const char *path, char **argv, char **envp, pid_t owner) {
    int output[2], startup[2];
    if (pipe2(output, O_CLOEXEC) < 0) return -1;
    if (pipe2(startup, O_CLOEXEC) < 0) {
        const int error = errno;
        close(output[0]);
        close(output[1]);
        errno = error;
        return -1;
    }
    const pid_t child = fork();
    if (child == 0) {
        close(startup[0]);
        close(output[0]);
        const int input = open("/dev/null", O_RDONLY | O_CLOEXEC);
        if (setsid() < 0 || input < 0 || dup2(input, STDIN_FILENO) < 0 ||
            dup2(output[1], STDOUT_FILENO) < 0 || dup2(output[1], STDERR_FILENO) < 0) _exit(125);
        close(input);
        close(output[1]);
        if (prctl(PR_SET_PDEATHSIG, SIGKILL, 0L, 0L, 0L) < 0 || getppid() != owner) _exit(125);
        if (chdir(path) == 0) execve(argv[0], argv, envp);
        _exit(126);
    }
    int error = errno;
    close(output[1]);
    close(startup[1]);
    if (child > 0) {
        struct pollfd ready = {.fd = startup[0], .events = POLLIN};
        int status;
        do { status = poll(&ready, 1, 3500); } while (status < 0 && errno == EINTR);
        if (status > 0 && (ready.revents & POLLHUP)) {
            close(startup[0]);
            *fd = output[0];
            return child;
        }
        error = status == 0 ? ETIMEDOUT : EIO;
        kill(child, SIGKILL);
        while (waitpid(child, NULL, 0) < 0 && errno == EINTR) {}
    }
    close(startup[0]);
    close(output[0]);
    errno = error;
    return -1;
}

JNIEXPORT jlong JNICALL Java_com_legion_orion_terminal_PtyNative_spawn(
    JNIEnv *env, jobject self, jobjectArray args, jobjectArray variables, jstring directory, jboolean command) {
    (void)self;
    char **argv = strings(env, args);
    char **envp = strings(env, variables);
    const char *path = (*env)->GetStringUTFChars(env, directory, NULL);
    int fd = -1;
    pid_t pid = -1;
    int saved_errno = ENOMEM;
    if (argv && argv[0] && envp && path) {
        struct winsize size = {.ws_row = 24, .ws_col = 80};
        const pid_t owner = getpid();
        pid = command ? spawn_command(&fd, path, argv, envp, owner) : forkpty(&fd, NULL, NULL, &size);
        if (pid == 0) {
            if (prctl(PR_SET_PDEATHSIG, SIGKILL, 0L, 0L, 0L) < 0 || getppid() != owner) _exit(125);
            if (chdir(path) == 0) execve(argv[0], argv, envp);
            const char message[] = "Orion: could not start process\r\n";
            (void)write(STDERR_FILENO, message, sizeof(message) - 1);
            _exit(126);
        }
        if (pid > 0) {
            fcntl(fd, F_SETFD, FD_CLOEXEC);
            fcntl(fd, F_SETFL, O_NONBLOCK);
        } else {
            saved_errno = errno;
        }
    }
    if (path) (*env)->ReleaseStringUTFChars(env, directory, path);
    release(argv);
    release(envp);
    if (pid < 0) {
        jclass error = (*env)->FindClass(env, "java/io/IOException");
        char diagnostic[96];
        snprintf(diagnostic, sizeof(diagnostic), "%s: %s", command ? "command" : "forkpty", strerror(saved_errno));
        (*env)->ThrowNew(env, error, diagnostic);
        return -1;
    }
    return ((jlong)pid << 32) | (unsigned int)fd;
}

JNIEXPORT jint JNICALL Java_com_legion_orion_terminal_PtyNative_read(
    JNIEnv *env, jobject self, jint fd, jint wake, jboolean want_write, jbyteArray output) {
    (void)self;
    struct pollfd descriptors[] = {
        {.fd = fd, .events = POLLIN | (want_write ? POLLOUT : 0)},
        {.fd = wake, .events = POLLIN},
    };
    const int state = poll(descriptors, 2, wake >= 0 ? -1 : 35);
    if (state == 0 || (state < 0 && errno == EINTR)) return 0;
    if (state < 0) return -1;
    if (descriptors[1].revents & POLLIN) {
        uint64_t count;
        (void)read(wake, &count, sizeof(count));
    }
    if (!(descriptors[0].revents & (POLLIN | POLLHUP | POLLERR | POLLNVAL))) return 0;
    jbyte buffer[16384];
    const jsize capacity = (*env)->GetArrayLength(env, output);
    const ssize_t bytes = read(fd, buffer, (size_t)(capacity < 16384 ? capacity : 16384));
    if (bytes < 0 && (errno == EINTR || errno == EAGAIN)) return 0;
    if (bytes <= 0) return -1;
    (*env)->SetByteArrayRegion(env, output, 0, (jsize)bytes, buffer);
    return (jint)bytes;
}

JNIEXPORT jint JNICALL Java_com_legion_orion_terminal_PtyNative_createWake(
    JNIEnv *env, jobject self) {
    (void)env;
    (void)self;
    return eventfd(0, EFD_CLOEXEC | EFD_NONBLOCK);
}

JNIEXPORT void JNICALL Java_com_legion_orion_terminal_PtyNative_wake(
    JNIEnv *env, jobject self, jint fd) {
    (void)env;
    (void)self;
    if (fd >= 0) {
        const uint64_t event = 1;
        (void)write(fd, &event, sizeof(event));
    }
}

JNIEXPORT jint JNICALL Java_com_legion_orion_terminal_PtyNative_write(
    JNIEnv *env, jobject self, jint fd, jbyteArray input, jint offset) {
    (void)self;
    jbyte *buffer = (*env)->GetByteArrayElements(env, input, NULL);
    if (!buffer) return -1;
    const ssize_t bytes = write(fd, buffer + offset, (size_t)((*env)->GetArrayLength(env, input) - offset));
    const int saved_errno = errno;
    (*env)->ReleaseByteArrayElements(env, input, buffer, JNI_ABORT);
    if (bytes < 0 && (saved_errno == EINTR || saved_errno == EAGAIN)) return 0;
    return (jint)bytes;
}

JNIEXPORT void JNICALL Java_com_legion_orion_terminal_PtyNative_resize(
    JNIEnv *env, jobject self, jint fd, jint rows, jint columns) {
    (void)env;
    (void)self;
    struct winsize size = {.ws_row = (unsigned short)rows, .ws_col = (unsigned short)columns};
    ioctl(fd, TIOCSWINSZ, &size);
}

JNIEXPORT void JNICALL Java_com_legion_orion_terminal_PtyNative_closeDescriptors(
    JNIEnv *env, jobject self, jint fd, jint wake) {
    (void)env;
    (void)self;
    close(fd);
    if (wake >= 0) close(wake);
}

JNIEXPORT jint JNICALL Java_com_legion_orion_terminal_PtyNative_reap(
    JNIEnv *env, jobject self, jint pid, jboolean terminate) {
    (void)env;
    (void)self;
    if (terminate) {
        // forkpty or setsid made this child a session leader. Interactive shells put each
        // pipeline into a different process group (including background jobs).
        kill(-pid, SIGKILL);
        kill(pid, SIGKILL);
        DIR *tasks = opendir("/proc");
        if (tasks) {
            struct dirent *entry;
            while ((entry = readdir(tasks)) != NULL) {
                char *end = NULL;
                long candidate = strtol(entry->d_name, &end, 10);
                if (candidate > 0 && *end == '\0' && getsid((pid_t)candidate) == pid) {
                    kill((pid_t)candidate, SIGKILL);
                }
            }
            closedir(tasks);
        }
    }
    int status;
    pid_t result;
    while ((result = waitpid(pid, &status, terminate ? 0 : WNOHANG)) < 0) {
        if (errno != EINTR) return -1;
    }
    if (result == 0) return -2;
    return WIFEXITED(status) ? WEXITSTATUS(status) : 128 + WTERMSIG(status);
}

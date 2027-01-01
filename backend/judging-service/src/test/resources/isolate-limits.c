#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <sys/resource.h>
#include <sys/wait.h>
#include <unistd.h>

static int processes(void) {
    int barrier[2], count = 0, failure = 0;
    pid_t children[70];
    if (pipe(barrier) != 0) return 1;
    while (count < 70) {
        pid_t child = fork();
        if (child < 0) {
            failure = errno;
            break;
        }
        if (child == 0) {
            char byte;
            close(barrier[1]);
            _exit(read(barrier[0], &byte, 1) < 0);
        }
        children[count++] = child;
    }
    close(barrier[0]);
    close(barrier[1]);
    for (int i = 0; i < count; i++) {
        if (waitpid(children[i], NULL, 0) != children[i]) return 2;
    }
    struct rlimit limit;
    if (getrlimit(RLIMIT_NPROC, &limit) != 0) return 3;
    fprintf(stderr, "nproc limit=%lu children=%d errno=%d\n", (unsigned long)limit.rlim_cur, count, failure);
    if (limit.rlim_cur != 64 || count < 1 || count >= 64 || failure != EAGAIN) return 4;
    puts("PROCESS_LIMIT_OK");
    return 0;
}

static int files(void) {
    int descriptors[140], count = 0, failure = 0;
    while (count < 140) {
        int fd = open("/dev/null", O_RDONLY);
        if (fd < 0) {
            failure = errno;
            break;
        }
        descriptors[count++] = fd;
    }
    int highest = count ? descriptors[count - 1] : -1;
    for (int i = 0; i < count; i++) close(descriptors[i]);
    struct rlimit limit;
    if (getrlimit(RLIMIT_NOFILE, &limit) != 0) return 5;
    fprintf(stderr, "nofile limit=%lu opened=%d maxfd=%d errno=%d\n",
            (unsigned long)limit.rlim_cur, count, highest, failure);
    if (limit.rlim_cur != 128 || highest != 127 || failure != EMFILE) return 6;
    puts("OPEN_FILE_LIMIT_OK");
    return 0;
}

int main(void) {
    int mode = getchar();
    if (mode == 'P') return processes();
    if (mode == 'F') return files();
    if (mode == 'B') {
        int result = processes();
        return result ? result : files();
    }
    return 7;
}

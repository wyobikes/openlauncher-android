/*
 * A path redirector for the game runtime, loaded into every runtime program with LD_PRELOAD.
 *
 * The runtime's root filesystem (libraries, fonts, keyboard and locale tables) was built for the
 * Winlator app, so many of its files look for their data under
 *   /data/data/com.winlator/files/imagefs   or   /data/data/com.winlator.cmod/files/imagefs
 * which no other app can use. This library steps in front of the C library's file functions and,
 * when a path starts with one of those, swaps in the folder named by the OL_IMAGEFS environment
 * variable: where Open Launcher really unpacked the root filesystem. Every other path is passed
 * through untouched.
 *
 * GameNative does the same with a prebuilt library that has its own package name compiled in and
 * no published source, which is why this one exists. It covers the same file functions.
 */
#define _GNU_SOURCE
#include <dirent.h>
#include <dlfcn.h>
#include <fcntl.h>
#include <limits.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <unistd.h>

#define EXPORT __attribute__((visibility("default")))

static const char BASE[] = "/data/data/com.winlator";
static const char CMOD[] = ".cmod";
static const char TAIL[] = "/files/imagefs";

/* Where the root filesystem really is; read once. Without it nothing is redirected. */
static const char *target(void) {
  static const char *dir;
  static int looked;
  if (!looked) {
    const char *value = getenv("OL_IMAGEFS");
    dir = (value != NULL && value[0] == '/') ? strdup(value) : NULL;
    looked = 1;
  }
  return dir;
}

/*
 * Returns the path to really use: `path` itself, or the redirected one written into `buffer`.
 * A path too long to rewrite is passed through, and then simply fails as it would have anyway.
 */
static const char *redirect(const char *path, char *buffer) {
  if (path == NULL || strncmp(path, BASE, sizeof BASE - 1) != 0) return path;
  const char *rest = path + sizeof BASE - 1;
  if (strncmp(rest, CMOD, sizeof CMOD - 1) == 0) rest += sizeof CMOD - 1;
  if (strncmp(rest, TAIL, sizeof TAIL - 1) != 0) return path;
  rest += sizeof TAIL - 1;
  /* "…/imagefs" or "…/imagefs/more", but not "…/imagefsomething". */
  if (rest[0] != '\0' && rest[0] != '/') return path;
  const char *dir = target();
  if (dir == NULL) return path;
  if (snprintf(buffer, PATH_MAX, "%s%s", dir, rest) >= PATH_MAX) return path;
  return buffer;
}

/* The C library's own version of a function, found the first time it is needed. */
#define REAL(name) \
  static __typeof__(name) *real; \
  if (real == NULL) real = (__typeof__(name) *)dlsym(RTLD_NEXT, #name)

EXPORT int access(const char *path, int mode) {
  REAL(access);
  char buffer[PATH_MAX];
  return real(redirect(path, buffer), mode);
}

EXPORT int stat(const char *path, struct stat *out) {
  REAL(stat);
  char buffer[PATH_MAX];
  return real(redirect(path, buffer), out);
}

EXPORT int lstat(const char *path, struct stat *out) {
  REAL(lstat);
  char buffer[PATH_MAX];
  return real(redirect(path, buffer), out);
}

EXPORT int fstatat(int dir, const char *path, struct stat *out, int flags) {
  REAL(fstatat);
  char buffer[PATH_MAX];
  return real(dir, redirect(path, buffer), out, flags);
}

EXPORT int faccessat(int dir, const char *path, int mode, int flags) {
  REAL(faccessat);
  char buffer[PATH_MAX];
  return real(dir, redirect(path, buffer), mode, flags);
}

/*
 * The newer way to ask about a file. Old Android versions do not have it, and then nothing calls
 * it either, so it is declared here instead of relying on the headers.
 */
struct statx;
EXPORT int statx(int dir, const char *path, int flags, unsigned int mask, struct statx *out) {
  static int (*real)(int, const char *, int, unsigned int, struct statx *);
  if (real == NULL) real = (int (*)(int, const char *, int, unsigned int, struct statx *))dlsym(RTLD_NEXT, "statx");
  char buffer[PATH_MAX];
  return real(dir, redirect(path, buffer), flags, mask, out);
}

/*
 * open and its relatives take the file mode as an optional extra argument. Android's headers
 * declare them in several forms at once, so their types are written out here instead of using REAL.
 */
static mode_t mode_of(int flags, va_list args) {
  int wanted = (flags & O_CREAT) != 0;
#ifdef O_TMPFILE
  wanted = wanted || (flags & O_TMPFILE) == O_TMPFILE;
#endif
  return wanted ? (mode_t)va_arg(args, int) : 0;
}

EXPORT int open(const char *path, int flags, ...) {
  static int (*real)(const char *, int, ...);
  if (real == NULL) real = (int (*)(const char *, int, ...))dlsym(RTLD_NEXT, "open");
  va_list args;
  va_start(args, flags);
  mode_t mode = mode_of(flags, args);
  va_end(args);
  char buffer[PATH_MAX];
  return real(redirect(path, buffer), flags, mode);
}

EXPORT int open64(const char *path, int flags, ...) {
  static int (*real)(const char *, int, ...);
  if (real == NULL) real = (int (*)(const char *, int, ...))dlsym(RTLD_NEXT, "open64");
  va_list args;
  va_start(args, flags);
  mode_t mode = mode_of(flags, args);
  va_end(args);
  char buffer[PATH_MAX];
  return real(redirect(path, buffer), flags, mode);
}

EXPORT int openat(int dir, const char *path, int flags, ...) {
  static int (*real)(int, const char *, int, ...);
  if (real == NULL) real = (int (*)(int, const char *, int, ...))dlsym(RTLD_NEXT, "openat");
  va_list args;
  va_start(args, flags);
  mode_t mode = mode_of(flags, args);
  va_end(args);
  char buffer[PATH_MAX];
  return real(dir, redirect(path, buffer), flags, mode);
}

EXPORT FILE *fopen(const char *path, const char *mode) {
  REAL(fopen);
  char buffer[PATH_MAX];
  return real(redirect(path, buffer), mode);
}

EXPORT DIR *opendir(const char *path) {
  REAL(opendir);
  char buffer[PATH_MAX];
  return real(redirect(path, buffer));
}

EXPORT int mkdir(const char *path, mode_t mode) {
  REAL(mkdir);
  char buffer[PATH_MAX];
  return real(redirect(path, buffer), mode);
}

EXPORT int mkdirat(int dir, const char *path, mode_t mode) {
  REAL(mkdirat);
  char buffer[PATH_MAX];
  return real(dir, redirect(path, buffer), mode);
}

EXPORT int rename(const char *from, const char *to) {
  REAL(rename);
  char first[PATH_MAX];
  char second[PATH_MAX];
  return real(redirect(from, first), redirect(to, second));
}

EXPORT int renameat(int from_dir, const char *from, int to_dir, const char *to) {
  REAL(renameat);
  char first[PATH_MAX];
  char second[PATH_MAX];
  return real(from_dir, redirect(from, first), to_dir, redirect(to, second));
}

EXPORT int unlink(const char *path) {
  REAL(unlink);
  char buffer[PATH_MAX];
  return real(redirect(path, buffer));
}

EXPORT int unlinkat(int dir, const char *path, int flags) {
  REAL(unlinkat);
  char buffer[PATH_MAX];
  return real(dir, redirect(path, buffer), flags);
}

EXPORT int rmdir(const char *path) {
  REAL(rmdir);
  char buffer[PATH_MAX];
  return real(redirect(path, buffer));
}

EXPORT ssize_t readlink(const char *path, char *out, size_t size) {
  REAL(readlink);
  char buffer[PATH_MAX];
  return real(redirect(path, buffer), out, size);
}

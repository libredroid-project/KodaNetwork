// SPDX-License-Identifier: GPL-3.0-only
// Only decode archive entries. The app owns all output paths and never applies archive permissions.
#include <jni.h>
#include <archive.h>
#include <archive_entry.h>
#include <fcntl.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

#define BLOCK 65536
#define FAILED (-1)
#define ENCRYPTED 1

JNIEXPORT jint JNICALL Java_eu_kodanetwork_mchost_util_RarExtract_decode(
        JNIEnv *env, jclass type, jbyteArray filename, jobject sink) {
    (void)type;
    jclass cls = (*env)->GetObjectClass(env, sink);
    if (!cls) return FAILED;
    jmethodID begin = (*env)->GetMethodID(env, cls, "beginRar", "([BJZ)V");
    if (!begin) return FAILED;
    jmethodID write = (*env)->GetMethodID(env, cls, "write", "([BI)V");
    if (!write) return FAILED;
    jmethodID finish = (*env)->GetMethodID(env, cls, "finish", "()V");
    if (!finish) return FAILED;
    jbyteArray block = (*env)->NewByteArray(env, BLOCK);
    if (!block) return FAILED;
    jsize len = (*env)->GetArrayLength(env, filename);
    if (len <= 0 || len > 4096) return FAILED;
    char path[4097];
    (*env)->GetByteArrayRegion(env, filename, 0, len, (jbyte *)path);
    if ((*env)->ExceptionCheck(env) || memchr(path, 0, len)) return FAILED;
    path[len] = 0;
    int fd = open(path, O_RDONLY | O_CLOEXEC | O_NOFOLLOW | O_NONBLOCK);
    if (fd < 0) return FAILED;
    struct stat st;
    struct archive *a = archive_read_new();
    void *buffer = malloc(BLOCK);
    int result = FAILED;
    if (!a || !buffer || fstat(fd, &st) || !S_ISREG(st.st_mode)) goto cleanup;
    if (archive_read_support_format_rar(a) != ARCHIVE_OK ||
        archive_read_support_format_rar5(a) != ARCHIVE_OK ||
        archive_read_open_fd(a, fd, BLOCK) != ARCHIVE_OK) goto cleanup;

    for (;;) {
        struct archive_entry *entry = NULL;
        int ret = archive_read_next_header(a, &entry);
        if (archive_read_has_encrypted_entries(a) > 0) {
            result = ENCRYPTED;
            goto cleanup;
        }
        if (ret == ARCHIVE_EOF) {
            result = 0;
            break;
        }
        if (ret != ARCHIVE_OK || !entry) goto cleanup;
        if (archive_entry_is_encrypted(entry)) {
            result = ENCRYPTED;
            goto cleanup;
        }
        int kind = archive_entry_filetype(entry);
        if ((kind != AE_IFDIR && kind != AE_IFREG) || archive_entry_symlink(entry) ||
            archive_entry_hardlink_is_set(entry) || (kind == AE_IFREG && !archive_entry_size_is_set(entry)))
            goto cleanup;
        const char *name = archive_entry_pathname_utf8(entry);
        if (!name) name = archive_entry_pathname(entry);
        if (!name) goto cleanup;
        size_t size = strnlen(name, 4097);
        if (!size || size > 4096) goto cleanup;
        jbyteArray bytes = (*env)->NewByteArray(env, (jsize)size);
        if (!bytes) goto cleanup;
        (*env)->SetByteArrayRegion(env, bytes, 0, (jsize)size, (const jbyte *)name);
        if ((*env)->ExceptionCheck(env)) goto cleanup;
        (*env)->CallVoidMethod(env, sink, begin, bytes, (jlong)archive_entry_size(entry), kind == AE_IFDIR);
        (*env)->DeleteLocalRef(env, bytes);
        if ((*env)->ExceptionCheck(env)) goto cleanup;

        // Read through the end of each stream so libarchive verifies any CRC or BLAKE2 checksum.
        while (kind == AE_IFREG) {
            la_ssize_t n = archive_read_data(a, buffer, BLOCK);
            if (n < 0 || n > BLOCK) goto cleanup;
            if (n == 0) break;
            (*env)->SetByteArrayRegion(env, block, 0, (jsize)n, buffer);
            if ((*env)->ExceptionCheck(env)) goto cleanup;
            (*env)->CallVoidMethod(env, sink, write, block, (jint)n);
            if ((*env)->ExceptionCheck(env)) goto cleanup;
        }
        (*env)->CallVoidMethod(env, sink, finish);
        if ((*env)->ExceptionCheck(env)) goto cleanup;
    }
cleanup:
    if (a && archive_read_free(a) != ARCHIVE_OK && result == 0) result = FAILED;
    free(buffer);
    close(fd);
    return result;
}

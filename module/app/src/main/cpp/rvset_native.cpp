// Rvset native bridge: Dobby-based ARM64 entry instrumentation + memory helpers.
// Loaded into the target process by NativeBridge (Java).
#include <jni.h>
#include <dlfcn.h>
#include <unistd.h>
#include <stdint.h>
#include <string.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/syscall.h>
#include <sys/uio.h>
#include <android/log.h>

#include "dobby.h"

#define TAG "RvsetNative"

static JavaVM *g_vm = nullptr;
static jclass g_bridge = nullptr;
static jmethodID g_on_event = nullptr;
static int g_installed = 0;

static JNIEnv *get_env(bool &attached) {
    attached = false;
    if (g_vm == nullptr) return nullptr;
    JNIEnv *env = nullptr;
    jint r = g_vm->GetEnv((void **) &env, JNI_VERSION_1_6);
    if (r == JNI_EDETACHED) {
        if (g_vm->AttachCurrentThread(&env, nullptr) != JNI_OK) return nullptr;
        attached = true;
    } else if (r != JNI_OK) {
        return nullptr;
    }
    return env;
}

static __thread int t_in_hook = 0;

extern "C" void rvset_instrument_cb(void *address, DobbyRegisterContext *ctx) {
    if (t_in_hook) return;
    t_in_hook = 1;
    bool attached = false;
    JNIEnv *env = get_env(attached);
    if (env != nullptr && g_bridge != nullptr && g_on_event != nullptr) {
        env->CallStaticVoidMethod(g_bridge, g_on_event,
                                  (jlong) (uintptr_t) address,
                                  (jlong) (uintptr_t) ctx,
                                  (jlong) ctx->general.regs.x0,
                                  (jlong) ctx->general.regs.x1,
                                  (jlong) ctx->general.regs.x2,
                                  (jlong) ctx->general.regs.x3,
                                  (jlong) ctx->general.regs.x4,
                                  (jlong) ctx->general.regs.x5,
                                  (jlong) ctx->general.regs.x6,
                                  (jlong) ctx->general.regs.x7);
        if (env->ExceptionCheck()) env->ExceptionClear();
    }
    if (attached && g_vm != nullptr) g_vm->DetachCurrentThread();
    t_in_hook = 0;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_rvset_hook_NativeBridge_nativeInit(JNIEnv *env, jclass clazz) {
    if (g_bridge == nullptr) {
        g_bridge = (jclass) env->NewGlobalRef(clazz);
        g_on_event = env->GetStaticMethodID(clazz, "onNativeEvent", "(JJJJJJJJJJ)V");
        if (g_on_event == nullptr) return -1;
    }
    env->GetJavaVM(&g_vm);
    return 0;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_rvset_hook_NativeBridge_nativeVersion(JNIEnv *env, jclass) {
    return env->NewStringUTF("rvset-native/0.4.0 arm64 dobby");
}

static void *resolve_symbol(const char *image, const char *symbol) {
    if (image != nullptr && image[0] != '\0') {
        void *handle = dlopen(image, RTLD_NOW | RTLD_GLOBAL);
        if (handle != nullptr) {
            void *p = dlsym(handle, symbol);
            if (p != nullptr) return p;
        }
        FILE *fp = fopen("/proc/self/maps", "r");
        if (fp != nullptr) {
            char line[2048];
            while (fgets(line, sizeof(line), fp) != nullptr) {
                char *slash = strchr(line, '/');
                if (slash == nullptr) continue;
                char *nl = strchr(slash, '\n');
                if (nl != nullptr) *nl = '\0';
                size_t ll = strlen(slash);
                size_t il = strlen(image);
                if (ll < il) continue;
                if (strcmp(slash + ll - il, image) != 0) continue;
                void *h = dlopen(slash, RTLD_NOW | RTLD_GLOBAL);
                if (h != nullptr) {
                    void *p = dlsym(h, symbol);
                    if (p != nullptr) { fclose(fp); return p; }
                }
            }
            fclose(fp);
        }
        return nullptr;
    }
    void *p = dlsym(RTLD_DEFAULT, symbol);
    return p;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_rvset_hook_NativeBridge_nativeResolve(JNIEnv *env, jclass, jstring image, jstring symbol) {
    if (symbol == nullptr) return 0;
    const char *sym = env->GetStringUTFChars(symbol, nullptr);
    const char *img = image != nullptr ? env->GetStringUTFChars(image, nullptr) : nullptr;
    void *p = resolve_symbol(img, sym);
    if (img != nullptr) env->ReleaseStringUTFChars(image, img);
    env->ReleaseStringUTFChars(symbol, sym);
    return (jlong) (uintptr_t) p;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_rvset_hook_NativeBridge_nativeInstrument(JNIEnv *, jclass, jlong address) {
    if (address == 0) return -2;
    if (DobbyInstrument((void *) (uintptr_t) address, rvset_instrument_cb) == 0) {
        g_installed++;
        return 0;
    }
    return -1;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_rvset_hook_NativeBridge_nativeDestroy(JNIEnv *, jclass, jlong address) {
    if (address == 0) return -2;
    int r = DobbyDestroy((void *) (uintptr_t) address);
    if (r == 0) g_installed--;
    return r;
}

static size_t safe_read(uintptr_t addr, void *dst, size_t len) {
    if (addr == 0 || len == 0) return 0;
    struct iovec local;
    struct iovec remote;
    local.iov_base = dst;
    local.iov_len = len;
    remote.iov_base = (void *) addr;
    remote.iov_len = len;
    long r = syscall(__NR_process_vm_readv, getpid(), &local, 1, &remote, 1, 0);
    if (r > 0) return (size_t) r;
    // Fallback for devices whose seccomp policy rejects process_vm_readv.
    // Callers only pass pointers that are valid for the traced call.
    memcpy(dst, (const void *) addr, len);
    return len;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_rvset_hook_NativeBridge_nativeReadBytes(JNIEnv *env, jclass, jlong address, jint len) {
    if (address == 0 || len <= 0) return nullptr;
    if (len > 512) len = 512;
    unsigned char buf[512];
    memset(buf, 0, sizeof(buf));
    size_t n = safe_read((uintptr_t) address, buf, (size_t) len);
    if (n == 0) return nullptr;
    jbyteArray arr = env->NewByteArray((jsize) n);
    if (arr != nullptr) env->SetByteArrayRegion(arr, 0, (jsize) n, (const jbyte *) buf);
    return arr;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_rvset_hook_NativeBridge_nativeGetReg(JNIEnv *, jclass, jlong ctx, jint idx) {
    if (ctx == 0) return 0;
    DobbyRegisterContext *c = (DobbyRegisterContext *) (uintptr_t) ctx;
    if (idx >= 0 && idx <= 28) {
        return (jlong) (&c->general.regs.x0)[idx];
    }
    if (idx == 29) return (jlong) c->fp;
    if (idx == 30) return (jlong) c->lr;
    return 0;
}

extern "C" JNIEXPORT void JNICALL
Java_com_rvset_hook_NativeBridge_nativeSetReg(JNIEnv *, jclass, jlong ctx, jint idx, jlong value) {
    if (ctx == 0) return;
    DobbyRegisterContext *c = (DobbyRegisterContext *) (uintptr_t) ctx;
    if (idx >= 0 && idx <= 28) {
        (&c->general.regs.x0)[idx] = (uint64_t) value;
    } else if (idx == 29) {
        c->fp = (uint64_t) value;
    } else if (idx == 30) {
        c->lr = (uint64_t) value;
    }
}

extern "C" JNIEXPORT jint JNICALL
Java_com_rvset_hook_NativeBridge_nativeInstalledCount(JNIEnv *, jclass) {
    return g_installed;
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *) {
    g_vm = vm;
    return JNI_VERSION_1_6;
}

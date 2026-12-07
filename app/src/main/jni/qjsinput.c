// CodePad QuickJS 输入桥：给进程内的 QuickJS 补上 __cp_readline / __cp_emit。
// 只依赖 libquickjsbridge.so 已导出的 JS_* 符号，不修改原库。
//
// 构建（设备上已有 CodePad，且 C 工具链已解压；产物提交到 jniLibs）：
//   adb push libquickjsbridge.so /data/local/tmp/
//   adb shell run-as com.codepad.ide mkdir -p files/qjsbuild
//   adb shell run-as com.codepad.ide cp /data/local/tmp/libquickjsbridge.so files/qjsbuild/
//   # 把本文件放到 files/qjsbuild/qjsinput.c 后：
//   adb shell run-as com.codepad.ide sh -c 'cd files/qjsbuild && \
//     TMPDIR=/data/user/0/com.codepad.ide/cache \
//     LD_LIBRARY_PATH=../tc/lib ../tc/bin/clang --target=aarch64-linux-android26 \
//     --sysroot=../tc/sysroot -shared -fPIC -O2 -o libqjsinput.so qjsinput.c \
//     -L. -lquickjsbridge'
//   adb exec-out run-as com.codepad.ide cat files/qjsbuild/libqjsinput.so \
//     > app/src/main/jniLibs/arm64-v8a/libqjsinput.so
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

typedef struct JSContext JSContext;

typedef union JSValueUnion {
    int32_t int32;
    double float64;
    void *ptr;
} JSValueUnion;

typedef struct JSValue {
    JSValueUnion u;
    int64_t tag;
} JSValue;

typedef JSValue JSCFunction(JSContext *ctx, JSValue this_val, int argc, JSValue *argv);

extern JSValue JS_GetGlobalObject(JSContext *ctx);
extern JSValue JS_NewCFunction2(JSContext *ctx, JSCFunction *func, const char *name,
                                int length, int cproto, int magic);
extern JSValue JS_NewStringUTF16(JSContext *ctx, const uint16_t *buf, size_t len);
extern int JS_SetPropertyStr(JSContext *ctx, JSValue this_obj, const char *prop_name, JSValue val);
extern const char *JS_ToCStringLen2(JSContext *ctx, size_t *plen, JSValue val, int cesu8);
extern void JS_FreeCString(JSContext *ctx, const char *ptr);
extern void JS_FreeValue(JSContext *ctx, JSValue v);

#define JS_TAG_NULL 2
#define JS_TAG_UNDEFINED 3

static JSValue js_null(void) {
    JSValue v;
    v.u.int32 = 0;
    v.tag = JS_TAG_NULL;
    return v;
}

static JSValue js_undefined(void) {
    JSValue v;
    v.u.int32 = 0;
    v.tag = JS_TAG_UNDEFINED;
    return v;
}

static JavaVM *g_vm = NULL;
static jclass g_bridge = NULL;
static jmethodID g_read = NULL;
static jmethodID g_write = NULL;

static JNIEnv *get_env(void) {
    if (g_vm == NULL) return NULL;
    JNIEnv *env = NULL;
    if ((*g_vm)->GetEnv(g_vm, (void **) &env, JNI_VERSION_1_6) != JNI_OK) {
        if ((*g_vm)->AttachCurrentThread(g_vm, &env, NULL) != JNI_OK) return NULL;
    }
    return env;
}

static JSValue js_readline(JSContext *ctx, JSValue this_val, int argc, JSValue *argv) {
    (void) this_val;
    (void) argc;
    (void) argv;
    JNIEnv *env = get_env();
    if (env == NULL || g_bridge == NULL || g_read == NULL) return js_null();
    jstring line = (jstring) (*env)->CallStaticObjectMethod(env, g_bridge, g_read);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        return js_null();
    }
    if (line == NULL) return js_null();
    const jchar *chars = (*env)->GetStringChars(env, line, NULL);
    jsize n = (*env)->GetStringLength(env, line);
    JSValue v = js_null();
    if (chars != NULL) {
        v = JS_NewStringUTF16(ctx, (const uint16_t *) chars, (size_t) n);
        (*env)->ReleaseStringChars(env, line, chars);
    }
    (*env)->DeleteLocalRef(env, line);
    return v;
}

static JSValue js_emit(JSContext *ctx, JSValue this_val, int argc, JSValue *argv) {
    (void) this_val;
    if (argc < 1) return js_undefined();
    JNIEnv *env = get_env();
    if (env == NULL || g_bridge == NULL || g_write == NULL) return js_undefined();
    size_t len = 0;
    // cesu8=1 与 JNI NewStringUTF 的编码一致（非 BMP 字符会变成代理对）
    const char *s = JS_ToCStringLen2(ctx, &len, argv[0], 1);
    if (s == NULL) return js_undefined();
    jstring text = (*env)->NewStringUTF(env, s);
    JS_FreeCString(ctx, s);
    if (text != NULL) {
        (*env)->CallStaticVoidMethod(env, g_bridge, g_write, text);
        (*env)->DeleteLocalRef(env, text);
    }
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
    return js_undefined();
}

JNIEXPORT void JNICALL
Java_com_codepad_ide_run_QjsInput_nativeInstall(JNIEnv *env, jclass clazz, jlong handle) {
    (void) clazz;
    JSContext *ctx = (JSContext *) (intptr_t) handle;
    if (ctx == NULL) return;

    if (g_vm == NULL) (*env)->GetJavaVM(env, &g_vm);
    if (g_bridge == NULL) {
        jclass local = (*env)->FindClass(env, "com/codepad/ide/run/JsIoBridge");
        if (local != NULL) {
            g_bridge = (jclass) (*env)->NewGlobalRef(env, local);
            (*env)->DeleteLocalRef(env, local);
        }
    }
    if (g_bridge != NULL) {
        if (g_read == NULL) {
            g_read = (*env)->GetStaticMethodID(env, g_bridge, "readLine", "()Ljava/lang/String;");
        }
        if (g_write == NULL) {
            g_write = (*env)->GetStaticMethodID(env, g_bridge, "write", "(Ljava/lang/String;)V");
        }
    }
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        return;
    }

    JSValue global = JS_GetGlobalObject(ctx);
    if (global.tag < 0) {
        JSValue read = JS_NewCFunction2(ctx, js_readline, "__cp_readline", 0, 0, 0);
        JS_SetPropertyStr(ctx, global, "__cp_readline", read);
        JSValue emit = JS_NewCFunction2(ctx, js_emit, "__cp_emit", 1, 0, 0);
        JS_SetPropertyStr(ctx, global, "__cp_emit", emit);
        JS_FreeValue(ctx, global);
    }
}

#include <jni.h>
#include <stdlib.h>
#include <time.h>
#include "quickjs.h"

typedef struct {
    int64_t deadline;
    int remaining;
} ScriptBudget;

static int64_t now_ms(void) {
    struct timespec now;
    clock_gettime(CLOCK_MONOTONIC, &now);
    return (int64_t)now.tv_sec * 1000 + now.tv_nsec / 1000000;
}

static int interrupt(JSContext *ctx, void *opaque) {
    ScriptBudget *budget = opaque;
    return --budget->remaining <= 0 || now_ms() >= budget->deadline;
}

static void fail(JNIEnv *env, const char *message) {
    jclass error = (*env)->FindClass(env, "java/lang/IllegalArgumentException");
    (*env)->ThrowNew(env, error, message);
}

JNIEXPORT jbyteArray JNICALL
Java_com_tikara_moonveil_core_pipeline_QuickJsRuntime_evaluate(
    JNIEnv *env, jobject self, jbyteArray program, jlong timeout, jint max_output) {
    jsize length = (*env)->GetArrayLength(env, program);
    char *code = malloc((size_t)length + 1);
    if (!code) {
        fail(env, "Script source allocation failed");
        return NULL;
    }
    (*env)->GetByteArrayRegion(env, program, 0, length, (jbyte *)code);
    code[length] = 0;
    JSRuntime *runtime = JS_NewRuntime();
    if (!runtime) {
        free(code);
        fail(env, "QuickJS runtime allocation failed");
        return NULL;
    }
    ScriptBudget budget = { now_ms() + timeout, 10000 };
    JS_SetMemoryLimit(runtime, 32 * 1024 * 1024);
    JS_SetCanBlock(runtime, false);
    JS_SetMaxStackSize(runtime, 256 * 1024);
    JS_SetInterruptHandler(runtime, interrupt, &budget);
    JSContext *ctx = JS_NewContext(runtime);
    jbyteArray output = NULL;
    if (ctx) {
        JSValue result = JS_Eval(ctx, code, length, "moonveil.js", JS_EVAL_TYPE_GLOBAL);
        if (JS_IsException(result)) {
            JSValue error = JS_GetException(ctx);
            if (budget.remaining <= 0 || now_ms() >= budget.deadline) {
                fail(env, "Script execution budget exceeded");
            } else {
                size_t size = 0;
                const uint16_t *message = JS_ToCStringLenUTF16(ctx, &size, error);
                if (message) {
                    jstring detail = (*env)->NewString(env, message, size > 512 ? 512 : (jsize)size);
                    jclass cls = (*env)->FindClass(env, "java/lang/IllegalArgumentException");
                    jmethodID ctor = (*env)->GetMethodID(env, cls, "<init>", "(Ljava/lang/String;)V");
                    (*env)->Throw(env, (*env)->NewObject(env, cls, ctor, detail));
                    JS_FreeCStringUTF16(ctx, message);
                } else {
                    fail(env, "Script execution failed");
                }
            }
            JS_FreeValue(ctx, error);
        } else if (JS_IsString(result)) {
            size_t size = 0;
            const char *json = JS_ToCStringLen(ctx, &size, result);
            if (json && size <= (size_t)max_output) {
                output = (*env)->NewByteArray(env, (jsize)size);
                if (output) (*env)->SetByteArrayRegion(env, output, 0, (jsize)size, (const jbyte *)json);
            } else {
                fail(env, "Script output exceeds budget");
            }
            JS_FreeCString(ctx, json);
        } else {
            fail(env, "Expected a configuration object");
        }
        JS_FreeValue(ctx, result);
        JS_FreeContext(ctx);
    } else {
        fail(env, "QuickJS context allocation failed");
    }
    JS_FreeRuntime(runtime);
    free(code);
    return output;
}

#include <jni.h>
#include <stdlib.h>
#include "libmoonveil_core.h"

JNIEXPORT jbyteArray JNICALL Java_com_tikara_moonveil_core_config_Age_transform(
    JNIEnv *env, jobject self, jbyteArray data, jbyteArray key, jboolean decrypt) {
    jsize size = (*env)->GetArrayLength(env, data);
    jsize key_size = key ? (*env)->GetArrayLength(env, key) : 0;
    if (key && !key_size) return NULL;
    jbyte *input = size ? (*env)->GetByteArrayElements(env, data, NULL) : NULL;
    if (size && !input) return NULL;
    jbyte *material = key ? (*env)->GetByteArrayElements(env, key, NULL) : NULL;
    if (key && !material) {
        if (input) (*env)->ReleaseByteArrayElements(env, data, input, JNI_ABORT);
        return NULL;
    }
    int length = 0;
    void *output = moonveilAge(input, size, material, key_size, decrypt, &length);
    if (input) (*env)->ReleaseByteArrayElements(env, data, input, JNI_ABORT);
    if (material) (*env)->ReleaseByteArrayElements(env, key, material, JNI_ABORT);
    if (!output) return NULL;
    jbyteArray result = (*env)->NewByteArray(env, length);
    if (result) (*env)->SetByteArrayRegion(env, result, 0, length, output);
    volatile unsigned char *bytes = output;
    for (int i = 0; i < length; i++) bytes[i] = 0;
    free(output);
    return result;
}

JNIEXPORT jint JNICALL Java_com_tikara_moonveil_core_clash_NativeCore_nativeStart(
    JNIEnv *env, jclass klass, jstring home, jstring config_path, jstring protector) {
    const char *home_chars = (*env)->GetStringUTFChars(env, home, 0);
    const char *config_chars = (*env)->GetStringUTFChars(env, config_path, 0);
    const char *protector_chars = (*env)->GetStringUTFChars(env, protector, 0);
    int result = moonveilStart((char *)home_chars, (char *)config_chars, (char *)protector_chars);
    (*env)->ReleaseStringUTFChars(env, home, home_chars);
    (*env)->ReleaseStringUTFChars(env, config_path, config_chars);
    (*env)->ReleaseStringUTFChars(env, protector, protector_chars);
    return result;
}

JNIEXPORT jboolean JNICALL Java_com_tikara_moonveil_core_clash_NativeCore_nativeSetMode(
    JNIEnv *env, jobject self, jstring mode) {
    const char *name = (*env)->GetStringUTFChars(env, mode, NULL);
    if (!name) return JNI_FALSE;
    int result = moonveilSetMode((char *)name);
    (*env)->ReleaseStringUTFChars(env, mode, name);
    return result == 0;
}

JNIEXPORT void JNICALL Java_com_tikara_moonveil_core_clash_NativeCore_nativeStop(
    JNIEnv *env, jclass klass) {
    moonveilStop();
}

JNIEXPORT jint JNICALL Java_com_tikara_moonveil_core_clash_NativeCore_nativeStartTun(
    JNIEnv *env, jclass klass, jint fd, jstring stack, jstring gateway, jstring dns) {
    const char *stack_chars = (*env)->GetStringUTFChars(env, stack, 0);
    const char *gateway_chars = (*env)->GetStringUTFChars(env, gateway, 0);
    const char *dns_chars = (*env)->GetStringUTFChars(env, dns, 0);
    int result = moonveilStartTun(fd, (char *)stack_chars, (char *)gateway_chars, (char *)dns_chars);
    (*env)->ReleaseStringUTFChars(env, stack, stack_chars);
    (*env)->ReleaseStringUTFChars(env, gateway, gateway_chars);
    (*env)->ReleaseStringUTFChars(env, dns, dns_chars);
    return result;
}

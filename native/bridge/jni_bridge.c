#include <jni.h>
#include "libmoonveil_core.h"

JNIEXPORT jint JNICALL Java_com_tikara_moonveil_core_clash_NativeCore_nativeStart(
    JNIEnv *env, jclass klass, jstring home, jstring config_path) {
    const char *home_chars = (*env)->GetStringUTFChars(env, home, 0);
    const char *config_chars = (*env)->GetStringUTFChars(env, config_path, 0);
    int result = moonveilStart((char *)home_chars, (char *)config_chars);
    (*env)->ReleaseStringUTFChars(env, home, home_chars);
    (*env)->ReleaseStringUTFChars(env, config_path, config_chars);
    return result;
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

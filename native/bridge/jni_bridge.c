#include <jni.h>
#include <stdlib.h>
#include "libmoonveil_core.h"

static jbyteArray takeBytes(JNIEnv *env, void *output, int length) {
    if (!output) return NULL;
    jbyteArray result = (*env)->NewByteArray(env, length);
    if (result) (*env)->SetByteArrayRegion(env, result, 0, length, output);
    volatile unsigned char *bytes = output;
    for (int i = 0; i < length; i++) bytes[i] = 0;
    free(output);
    return result;
}

JNIEXPORT jbyteArray JNICALL Java_com_tikara_moonveil_core_config_Age_transform(
    JNIEnv *env, jobject self, jbyteArray data, jbyteArray key, jint operation) {
    jsize size = (*env)->GetArrayLength(env, data);
    jsize key_size = (*env)->GetArrayLength(env, key);
    if (!key_size) return NULL;
    jbyte *input = size ? (*env)->GetByteArrayElements(env, data, NULL) : NULL;
    if (size && !input) return NULL;
    jbyte *material = (*env)->GetByteArrayElements(env, key, NULL);
    if (!material) {
        if (input) (*env)->ReleaseByteArrayElements(env, data, input, JNI_ABORT);
        return NULL;
    }
    int length = 0;
    void *output = moonveilAge(input, size, material, key_size, operation, &length);
    if (input) (*env)->ReleaseByteArrayElements(env, data, input, JNI_ABORT);
    (*env)->ReleaseByteArrayElements(env, key, material, JNI_ABORT);
    return takeBytes(env, output, length);
}

JNIEXPORT jbyteArray JNICALL Java_com_tikara_moonveil_core_config_Age_generateKeyPairNative(
    JNIEnv *env, jobject self, jboolean hybrid) {
    int length = 0;
    void *output = moonveilAgeKeyPair(hybrid ? 1 : 0, &length);
    return takeBytes(env, output, length);
}

JNIEXPORT jint JNICALL Java_com_tikara_moonveil_core_clash_NativeCore_nativeStart(
    JNIEnv *env, jclass klass, jstring storage, jstring config_path, jstring protector, jbyteArray identity) {
    jsize size = identity ? (*env)->GetArrayLength(env, identity) : 0;
    jbyte *key = size ? (*env)->GetByteArrayElements(env, identity, NULL) : NULL;
    if (size && !key) return 4;
    const char *storage_chars = (*env)->GetStringUTFChars(env, storage, 0);
    const char *config_chars = (*env)->GetStringUTFChars(env, config_path, 0);
    const char *protector_chars = (*env)->GetStringUTFChars(env, protector, 0);
    int result = moonveilStart((char *)storage_chars, (char *)config_chars, (char *)protector_chars, key, size);
    if (key) (*env)->ReleaseByteArrayElements(env, identity, key, JNI_ABORT);
    (*env)->ReleaseStringUTFChars(env, storage, storage_chars);
    (*env)->ReleaseStringUTFChars(env, config_path, config_chars);
    (*env)->ReleaseStringUTFChars(env, protector, protector_chars);
    return result;
}

JNIEXPORT jbyteArray JNICALL Java_com_tikara_moonveil_core_clash_NativeCore_nativeConvert(
    JNIEnv *env, jobject self, jbyteArray data) {
    jbyte *input = (*env)->GetByteArrayElements(env, data, NULL);
    if (!input) return NULL;
    int length = 0;
    void *output = moonveilConvert(input, (*env)->GetArrayLength(env, data), &length);
    (*env)->ReleaseByteArrayElements(env, data, input, JNI_ABORT);
    return takeBytes(env, output, length);
}

JNIEXPORT jboolean JNICALL Java_com_tikara_moonveil_core_clash_NativeCore_nativeVerifyGeo(
    JNIEnv *env, jobject self, jstring path, jstring kind) {
    const char *file = (*env)->GetStringUTFChars(env, path, NULL);
    const char *name = (*env)->GetStringUTFChars(env, kind, NULL);
    int valid = moonveilVerifyGeo((char *)file, (char *)name);
    (*env)->ReleaseStringUTFChars(env, path, file);
    (*env)->ReleaseStringUTFChars(env, kind, name);
    return valid != 0;
}

JNIEXPORT void JNICALL Java_com_tikara_moonveil_core_clash_NativeCore_nativeTimeZone(
    JNIEnv *env, jobject self, jstring zone, jint offset) {
    const char *name = (*env)->GetStringUTFChars(env, zone, NULL);
    if (!name) return;
    moonveilTimeZone((char *)name, offset);
    (*env)->ReleaseStringUTFChars(env, zone, name);
}

JNIEXPORT void JNICALL Java_com_tikara_moonveil_core_clash_NativeCore_nativeSystemDns(
    JNIEnv *env, jobject self, jstring servers) {
    const char *addresses = (*env)->GetStringUTFChars(env, servers, NULL);
    if (!addresses) return;
    moonveilSystemDNS((char *)addresses);
    (*env)->ReleaseStringUTFChars(env, servers, addresses);
}

JNIEXPORT jboolean JNICALL Java_com_tikara_moonveil_core_clash_NativeCore_nativeSetMode(
    JNIEnv *env, jobject self, jstring mode) {
    const char *name = (*env)->GetStringUTFChars(env, mode, NULL);
    if (!name) return JNI_FALSE;
    int result = moonveilSetMode((char *)name);
    (*env)->ReleaseStringUTFChars(env, mode, name);
    return result == 0;
}

JNIEXPORT jint JNICALL Java_com_tikara_moonveil_core_clash_NativeCore_nativeSystemProxy(
    JNIEnv *env, jobject self, jboolean enabled) {
    return moonveilSystemProxy(enabled);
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

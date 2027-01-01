/* JNI-мост к tinyasr (блок 18, пункт 2).
 *
 * Методы регистрируются в JNI_OnLoad через RegisterNatives: имена и сигнатуры
 * заданы здесь и не зависят от того, как Kotlin раскладывает объект.
 * Строки наружу отдаются как UTF-8 в byte[]: tinyasr отдаёт обычный UTF-8,
 * а NewStringUTF ждёт модифицированный.
 */
#include <jni.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include "tinyasr.h"

#define ERR_LEN 512

static void set_error(JNIEnv *env, jobjectArray out, const char *message) {
    if (out == NULL) return;
    if ((*env)->GetArrayLength(env, out) < 1) return;
    jstring text = (*env)->NewStringUTF(env, message != NULL ? message : "");
    (*env)->SetObjectArrayElement(env, out, 0, text);
    (*env)->DeleteLocalRef(env, text);
}

static jbyteArray to_bytes(JNIEnv *env, const char *text) {
    if (text == NULL) return NULL;
    jsize length = (jsize) strlen(text);
    jbyteArray out = (*env)->NewByteArray(env, length);
    if (out == NULL) return NULL;
    (*env)->SetByteArrayRegion(env, out, 0, length, (const jbyte *) text);
    return out;
}

static jint native_version(JNIEnv *env, jobject self) {
    (void) env;
    (void) self;
    return (jint) tinyasr_version();
}

static jlong native_load_models(JNIEnv *env, jobject self, jstring asr, jstring vad, jobjectArray err_out) {
    (void) self;
    char err[ERR_LEN];
    err[0] = '\0';
    if (asr == NULL || vad == NULL) {
        set_error(env, err_out, "путь к модели не задан");
        return 0;
    }
    const char *asr_path = (*env)->GetStringUTFChars(env, asr, NULL);
    const char *vad_path = (*env)->GetStringUTFChars(env, vad, NULL);
    if (asr_path == NULL || vad_path == NULL) {
        if (asr_path != NULL) (*env)->ReleaseStringUTFChars(env, asr, asr_path);
        if (vad_path != NULL) (*env)->ReleaseStringUTFChars(env, vad, vad_path);
        set_error(env, err_out, "не хватило памяти на пути к моделям");
        return 0;
    }
    tinyasr_models *models = tinyasr_load_file(asr_path, vad_path, err, sizeof err);
    (*env)->ReleaseStringUTFChars(env, asr, asr_path);
    (*env)->ReleaseStringUTFChars(env, vad, vad_path);
    if (models == NULL) {
        set_error(env, err_out, err[0] != '\0' ? err : "модель не загрузилась");
        return 0;
    }
    return (jlong) (intptr_t) models;
}

static void native_free_models(JNIEnv *env, jobject self, jlong handle) {
    (void) env;
    (void) self;
    tinyasr_free((tinyasr_models *) (intptr_t) handle);
}

static jint native_chunk_ms(JNIEnv *env, jobject self, jlong handle) {
    (void) env;
    (void) self;
    return (jint) tinyasr_chunk_ms((const tinyasr_models *) (intptr_t) handle);
}

static void native_set_threads(JNIEnv *env, jobject self, jlong handle, jint threads) {
    (void) env;
    (void) self;
    tinyasr_set_threads((tinyasr_models *) (intptr_t) handle, (uint32_t) threads);
}

static jint native_lang_count(JNIEnv *env, jobject self, jlong handle) {
    (void) env;
    (void) self;
    return (jint) tinyasr_lang_count((const tinyasr_models *) (intptr_t) handle);
}

static jstring native_lang(JNIEnv *env, jobject self, jlong handle, jint index) {
    (void) self;
    const char *code = tinyasr_lang((const tinyasr_models *) (intptr_t) handle, (uint32_t) index);
    if (code == NULL) return NULL;
    return (*env)->NewStringUTF(env, code);
}

static jlong native_session_new(JNIEnv *env, jobject self, jlong handle, jstring lang, jint beam, jboolean low_cpu,
                                jobjectArray err_out) {
    (void) self;
    char err[ERR_LEN];
    err[0] = '\0';
    if (lang == NULL) {
        set_error(env, err_out, "код языка не задан");
        return 0;
    }
    const char *code = (*env)->GetStringUTFChars(env, lang, NULL);
    if (code == NULL) {
        set_error(env, err_out, "не хватило памяти на код языка");
        return 0;
    }
    tinyasr_session *session = tinyasr_session_new((const tinyasr_models *) (intptr_t) handle, code, NULL,
                                                   (uint32_t) beam, low_cpu ? 1 : 0, err, sizeof err);
    (*env)->ReleaseStringUTFChars(env, lang, code);
    if (session == NULL) {
        set_error(env, err_out, err[0] != '\0' ? err : "сессия распознавания не создалась");
        return 0;
    }
    return (jlong) (intptr_t) session;
}

static jbyteArray native_session_push(JNIEnv *env, jobject self, jlong session, jfloatArray pcm) {
    (void) self;
    tinyasr_session *s = (tinyasr_session *) (intptr_t) session;
    if (s == NULL || pcm == NULL) return NULL;
    jsize count = (*env)->GetArrayLength(env, pcm);
    if (count <= 0) return NULL;
    jfloat *samples = (*env)->GetFloatArrayElements(env, pcm, NULL);
    if (samples == NULL) return NULL;
    const char *json = tinyasr_session_push(s, samples, (size_t) count);
    (*env)->ReleaseFloatArrayElements(env, pcm, samples, JNI_ABORT);
    return to_bytes(env, json);
}

static jbyteArray native_session_finish(JNIEnv *env, jobject self, jlong session) {
    (void) self;
    tinyasr_session *s = (tinyasr_session *) (intptr_t) session;
    if (s == NULL) return NULL;
    return to_bytes(env, tinyasr_session_finish(s));
}

static void native_session_free(JNIEnv *env, jobject self, jlong session) {
    (void) env;
    (void) self;
    tinyasr_session_free((tinyasr_session *) (intptr_t) session);
}

static const JNINativeMethod METHODS[] = {
    {"version", "()I", (void *) native_version},
    {"loadModels", "(Ljava/lang/String;Ljava/lang/String;[Ljava/lang/String;)J", (void *) native_load_models},
    {"freeModels", "(J)V", (void *) native_free_models},
    {"chunkMs", "(J)I", (void *) native_chunk_ms},
    {"setThreads", "(JI)V", (void *) native_set_threads},
    {"langCount", "(J)I", (void *) native_lang_count},
    {"lang", "(JI)Ljava/lang/String;", (void *) native_lang},
    {"sessionNew", "(JLjava/lang/String;IZ[Ljava/lang/String;)J", (void *) native_session_new},
    {"sessionPush", "(J[F)[B", (void *) native_session_push},
    {"sessionFinish", "(J)[B", (void *) native_session_finish},
    {"sessionFree", "(J)V", (void *) native_session_free},
};

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void) reserved;
    JNIEnv *env = NULL;
    if ((*vm)->GetEnv(vm, (void **) &env, JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    jclass cls = (*env)->FindClass(env, "net/jarvis/agent/voice/tinyasr/TinyAsrNative");
    if (cls == NULL) return JNI_ERR;
    if ((*env)->RegisterNatives(env, cls, METHODS, (jint) (sizeof(METHODS) / sizeof(METHODS[0]))) != 0) {
        return JNI_ERR;
    }
    return JNI_VERSION_1_6;
}

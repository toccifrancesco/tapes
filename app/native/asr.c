// TinyASR for dev.claudio.tapes.text.Asr. One object, one thread.
#define _GNU_SOURCE
#include <jni.h>
#include <sched.h>
#include <stdio.h>
#include <string.h>
#include "tinyasr.h"
#include "tinylid.h"

#define F(name) Java_dev_claudio_tapes_text_Asr_##name

static void complain(JNIEnv *e, const char *text) { (*e)->ThrowNew(e, (*e)->FindClass(e, "java/io/IOException"), text); }

// The fastest cores, as TinyASR's notes say: mixed with the slow ones it is slower. How many they are.
static int fast_cores(cpu_set_t *set) {
    int cap[64], n = 0, max = 0, big = 0;
    for (; n < 64; n++) {
        char path[64];
        snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%d/cpu_capacity", n);
        FILE *f = fopen(path, "r");
        if (!f) break;
        if (fscanf(f, "%d", &cap[n]) != 1) cap[n] = 0;
        fclose(f);
        if (cap[n] > max) max = cap[n];
    }
    CPU_ZERO(set);
    for (int i = 0; i < n; i++) if (max > 0 && cap[i] * 10 >= max * 9) { CPU_SET(i, set); big++; }
    return big;
}

JNIEXPORT jlong JNICALL F(load)(JNIEnv *e, jclass c, jstring model, jstring vad, jstring para) {
    char err[512] = "";
    const char *m = (*e)->GetStringUTFChars(e, model, 0), *v = (*e)->GetStringUTFChars(e, vad, 0);
    tinyasr_models *t = tinyasr_load_file(m, v, err, sizeof err);
    (*e)->ReleaseStringUTFChars(e, model, m);
    (*e)->ReleaseStringUTFChars(e, vad, v);
    if (t && para) {
        const char *p = (*e)->GetStringUTFChars(e, para, 0);
        if (!tinyasr_set_para_file(t, p, err, sizeof err)) { tinyasr_free(t); t = 0; }
        (*e)->ReleaseStringUTFChars(e, para, p);
    }
    if (!t) { complain(e, err); return 0; }
    cpu_set_t set;
    int big = fast_cores(&set);
    if (big > 0 && sched_setaffinity(0, sizeof set, &set) != 0) big = 0;
    tinyasr_set_threads(t, big > 0 ? (big > 4 ? 4 : big) : 1);
    return (jlong) (intptr_t) t;
}

JNIEXPORT void JNICALL F(unload)(JNIEnv *e, jclass c, jlong t) { tinyasr_free((tinyasr_models *) (intptr_t) t); }

JNIEXPORT jlong JNICALL F(begin)(JNIEnv *e, jclass c, jlong t, jstring lang) {
    char err[512] = "";
    const char *l = (*e)->GetStringUTFChars(e, lang, 0);
    tinyasr_file *f = tinyasr_file_new((tinyasr_models *) (intptr_t) t, l, 0, err, sizeof err);
    (*e)->ReleaseStringUTFChars(e, lang, l);
    if (!f) complain(e, err);
    return (jlong) (intptr_t) f;
}

JNIEXPORT void JNICALL F(push)(JNIEnv *e, jclass c, jlong f, jfloatArray pcm, jint n) {
    if (n < 0 || n > (*e)->GetArrayLength(e, pcm)) return;
    jfloat *p = (*e)->GetFloatArrayElements(e, pcm, 0);
    if (!p) return;
    tinyasr_file_push((tinyasr_file *) (intptr_t) f, p, n);
    (*e)->ReleaseFloatArrayElements(e, pcm, p, JNI_ABORT);
}

JNIEXPORT void JNICALL F(finish)(JNIEnv *e, jclass c, jlong f) { tinyasr_file_finish((tinyasr_file *) (intptr_t) f); }

// The next words as JSON, in UTF-8 bytes: a Java string from C wants another kind of UTF-8.
JNIEXPORT jbyteArray JNICALL F(next)(JNIEnv *e, jclass c, jlong f) {
    const char *s = tinyasr_file_next((tinyasr_file *) (intptr_t) f);
    if (!s) return 0;
    jsize n = (jsize) strlen(s);
    jbyteArray a = (*e)->NewByteArray(e, n);
    if (a) (*e)->SetByteArrayRegion(e, a, 0, n, (const jbyte *) s);
    return a;
}

JNIEXPORT void JNICALL F(end)(JNIEnv *e, jclass c, jlong f) { tinyasr_file_free((tinyasr_file *) (intptr_t) f); }

// Which of [among] is spoken. Empty if there is no speech.
JNIEXPORT jstring JNICALL F(language)(JNIEnv *e, jclass c, jbyteArray model, jbyteArray vad, jfloatArray pcm, jint n, jstring among) {
    char lang[32] = "";
    jbyte *m = (*e)->GetByteArrayElements(e, model, 0), *v = (*e)->GetByteArrayElements(e, vad, 0);
    TinylidModel *l = tinylid_load((const uint8_t *) m, (*e)->GetArrayLength(e, model));
    if (l && tinylid_set_vad(l, (const uint8_t *) v, (*e)->GetArrayLength(e, vad)) == 0 && n >= 0 && n <= (*e)->GetArrayLength(e, pcm)) {
        cpu_set_t set;
        int big = fast_cores(&set);
        if (big > 0 && sched_setaffinity(0, sizeof set, &set) == 0) tinylid_set_threads(l, big > 4 ? 4 : big);
        const char *a = (*e)->GetStringUTFChars(e, among, 0);
        jfloat *p = (*e)->GetFloatArrayElements(e, pcm, 0);
        if (tinylid_detect(l, p, n, a, lang, sizeof lang, 0) != 1) lang[0] = 0;
        (*e)->ReleaseFloatArrayElements(e, pcm, p, JNI_ABORT);
        (*e)->ReleaseStringUTFChars(e, among, a);
    }
    tinylid_free(l);
    (*e)->ReleaseByteArrayElements(e, model, m, JNI_ABORT);
    (*e)->ReleaseByteArrayElements(e, vad, v, JNI_ABORT);
    return (*e)->NewStringUTF(e, lang);
}

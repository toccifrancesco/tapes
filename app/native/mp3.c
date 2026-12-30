// LAME for dev.claudio.tapes.audio.Mp3. A handle is the encoder itself.
#include <jni.h>
#include "lame.h"

#define F(name) Java_dev_claudio_tapes_audio_Mp3_##name

JNIEXPORT jlong JNICALL F(open)(JNIEnv *e, jclass c, jint rate, jint channels, jint kbps) {
    lame_t l = lame_init();
    if (!l) return 0;
    lame_set_in_samplerate(l, rate);
    lame_set_out_samplerate(l, rate);
    lame_set_num_channels(l, channels);
    lame_set_mode(l, channels == 1 ? MONO : JOINT_STEREO);
    lame_set_brate(l, kbps);
    lame_set_quality(l, 3);
    lame_set_bWriteVbrTag(l, 0);
    lame_set_write_id3tag_automatic(l, 0);
    if (lame_init_params(l) < 0) { lame_close(l); return 0; }
    return (jlong) (intptr_t) l;
}

// Interleaved in, whole frames out. How many bytes, or less than 0.
JNIEXPORT jint JNICALL F(encode)(JNIEnv *e, jclass c, jlong h, jshortArray in, jint from, jint frames, jbyteArray out) {
    lame_t l = (lame_t) (intptr_t) h;
    int channels = lame_get_num_channels(l);
    if (from < 0 || frames < 0 || (jlong) from + (jlong) frames * channels > (*e)->GetArrayLength(e, in)) return -10;
    jshort *s = (*e)->GetPrimitiveArrayCritical(e, in, 0);
    if (!s) return -11;
    jbyte *o = (*e)->GetPrimitiveArrayCritical(e, out, 0);
    int n = -11;
    if (o) {
        int room = (*e)->GetArrayLength(e, out);
        n = channels == 1 ? lame_encode_buffer(l, s + from, s + from, frames, (unsigned char *) o, room)
                          : lame_encode_buffer_interleaved(l, s + from, frames, (unsigned char *) o, room);
        (*e)->ReleasePrimitiveArrayCritical(e, out, o, 0);
    }
    (*e)->ReleasePrimitiveArrayCritical(e, in, s, JNI_ABORT);
    return n;
}

JNIEXPORT jint JNICALL F(flush)(JNIEnv *e, jclass c, jlong h, jbyteArray out) {
    jbyte *o = (*e)->GetByteArrayElements(e, out, 0);
    int n = lame_encode_flush((lame_t) (intptr_t) h, (unsigned char *) o, (*e)->GetArrayLength(e, out));
    (*e)->ReleaseByteArrayElements(e, out, o, 0);
    return n;
}

JNIEXPORT void JNICALL F(close)(JNIEnv *e, jclass c, jlong h) { lame_close((lame_t) (intptr_t) h); }

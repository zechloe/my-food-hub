/* Lets the app use LAME. Speech at 64 kbps in one channel is about 29 MB an hour. */
#include <jni.h>
#include "lame.h"

JNIEXPORT jlong JNICALL Java_app_myfoodhub_Mp3_open(JNIEnv *e, jclass k, jint rate) {
    lame_t l = lame_init();
    if (!l) return 0;
    lame_set_num_channels(l, 1);
    lame_set_mode(l, MONO);
    lame_set_in_samplerate(l, rate);
    lame_set_out_samplerate(l, 24000);
    lame_set_VBR(l, vbr_off);
    lame_set_brate(l, 64);
    lame_set_quality(l, 5);
    if (lame_init_params(l) < 0) {
        lame_close(l);
        return 0;
    }
    return (jlong) (intptr_t) l;
}

/* n samples in, bytes out. With n = 0 it finishes. */
JNIEXPORT jint JNICALL Java_app_myfoodhub_Mp3_add(JNIEnv *e, jclass k, jlong h, jshortArray in, jint n, jbyteArray out) {
    lame_t l = (lame_t) (intptr_t) h;
    jint room = (*e)->GetArrayLength(e, out);
    if (n > (*e)->GetArrayLength(e, in)) return -1;
    jshort *a = (*e)->GetShortArrayElements(e, in, 0);
    jbyte *b = (*e)->GetByteArrayElements(e, out, 0);
    int got = n > 0 ? lame_encode_buffer(l, a, a, n, (unsigned char *) b, room) : lame_encode_flush(l, (unsigned char *) b, room);
    (*e)->ReleaseShortArrayElements(e, in, a, JNI_ABORT);
    (*e)->ReleaseByteArrayElements(e, out, b, 0);
    return got;
}

/* The first frame, written again at the end, tells players the exact length. */
JNIEXPORT jint JNICALL Java_app_myfoodhub_Mp3_tag(JNIEnv *e, jclass k, jlong h, jbyteArray out) {
    jbyte *b = (*e)->GetByteArrayElements(e, out, 0);
    size_t got = lame_get_lametag_frame((lame_t) (intptr_t) h, (unsigned char *) b, (*e)->GetArrayLength(e, out));
    (*e)->ReleaseByteArrayElements(e, out, b, 0);
    return (jint) got;
}

JNIEXPORT void JNICALL Java_app_myfoodhub_Mp3_close(JNIEnv *e, jclass k, jlong h) {
    lame_close((lame_t) (intptr_t) h);
}

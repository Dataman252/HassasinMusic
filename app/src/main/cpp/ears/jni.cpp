#include <jni.h>
#include <string>
#include <vector>
#include <cstring>
#include "ears.h"
extern "C" JNIEXPORT jlong JNICALL Java_com_hassasin_music_DjEars_open(JNIEnv * e, jclass, jstring path) {
    const char * p = e->GetStringUTFChars(path, nullptr); void * h = ears_open(p); e->ReleaseStringUTFChars(path, p); return (jlong) h;
}
extern "C" JNIEXPORT void JNICALL Java_com_hassasin_music_DjEars_close(JNIEnv *, jclass, jlong h) { ears_close((void *) h); }
extern "C" JNIEXPORT jboolean JNICALL Java_com_hassasin_music_DjEars_listen(JNIEnv * e, jclass, jlong h, jfloatArray pcm, jint n, jint threads) {
    std::vector<float> x(n); e->GetFloatArrayRegion(pcm, 0, n, x.data()); return ears_hear((void *) h, x.data(), n, threads) == 0;
}
/** [text] is UTF-8. For every piece: start in seconds, gain, length in bytes; then the end. */
extern "C" JNIEXPORT jfloatArray JNICALL Java_com_hassasin_music_DjEars_find(JNIEnv * e, jclass, jlong h, jint n, jstring lang, jbyteArray text, jint threads) {
    std::string t(e->GetArrayLength(text), ' '); e->GetByteArrayRegion(text, 0, (jsize) t.size(), (jbyte *) &t[0]);
    const char * l = e->GetStringUTFChars(lang, nullptr); int id[256]; float s[256], g[256]; const int k = ears_find((void *) h, n, l, t.c_str(), threads, 256, id, s, g); e->ReleaseStringUTFChars(lang, l);
    if (k <= 0) return nullptr;
    std::vector<float> o; for (int i = 0; i < k; i++) { o.push_back(s[i]); o.push_back(g[i]); o.push_back((float) strlen(ears_token((void *) h, id[i]))); }
    o.push_back(s[k]); jfloatArray a = e->NewFloatArray((jsize) o.size()); e->SetFloatArrayRegion(a, 0, (jsize) o.size(), o.data()); return a;
}

#include "split.h"
extern "C" JNIEXPORT jlong JNICALL Java_com_hassasin_music_DjStems_open(JNIEnv * e, jclass, jstring voice, jstring music) {
    const char * a = e->GetStringUTFChars(voice, nullptr), * b = e->GetStringUTFChars(music, nullptr); void * h = split_open(a, b); e->ReleaseStringUTFChars(voice, a); e->ReleaseStringUTFChars(music, b); return (jlong) h;
}
extern "C" JNIEXPORT void JNICALL Java_com_hassasin_music_DjStems_close(JNIEnv *, jclass, jlong h) { split_close((void *) h); }
/** Both arrays hold SPLIT_FRAMES stereo frames. */
extern "C" JNIEXPORT void JNICALL Java_com_hassasin_music_DjStems_run(JNIEnv * e, jclass, jlong h, jfloatArray pcm, jfloatArray voice, jint threads) {
    std::vector<float> x(SPLIT_FRAMES * 2), y(SPLIT_FRAMES * 2); e->GetFloatArrayRegion(pcm, 0, (jsize) x.size(), x.data());
    split_run((void *) h, x.data(), y.data(), threads); e->SetFloatArrayRegion(voice, 0, (jsize) y.size(), y.data());
}

// JNI bridge for the Maia-3 network. Wise4Chess, GPL-3.0-or-later.
#include <jni.h>

#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

#include "maia_net.h"

namespace {

void throwJava(JNIEnv *env, const char *message) {
    jclass type = env->FindClass("java/io/IOException");
    if (type != nullptr) env->ThrowNew(type, message);
}

maia::Network *network(jlong handle) { return reinterpret_cast<maia::Network *>(handle); }

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL Java_io_github_wizard302_wise4chess_engines_maia_MaiaNative_create(
    JNIEnv *env, jclass, jstring path, jintArray config, jobjectArray names, jlongArray offsets, jlongArray counts) {
    const char *chars = env->GetStringUTFChars(path, nullptr);
    std::string file(chars);
    env->ReleaseStringUTFChars(path, chars);

    jint c[9];
    if (env->GetArrayLength(config) != 9) {
        throwJava(env, "config must have 9 values");
        return 0;
    }
    env->GetIntArrayRegion(config, 0, 9, c);
    maia::Config cfg{c[0], c[1], c[2], c[3], c[4], c[5], c[6], c[7], c[8]};

    jsize n = env->GetArrayLength(names);
    std::vector<jlong> offs(n), cnts(n);
    env->GetLongArrayRegion(offsets, 0, n, offs.data());
    env->GetLongArrayRegion(counts, 0, n, cnts.data());
    std::vector<maia::TensorLocation> tensors;
    tensors.reserve(n);
    for (jsize i = 0; i < n; i++) {
        auto name = static_cast<jstring>(env->GetObjectArrayElement(names, i));
        const char *text = env->GetStringUTFChars(name, nullptr);
        tensors.push_back({text, offs[i], cnts[i]});
        env->ReleaseStringUTFChars(name, text);
        env->DeleteLocalRef(name);
    }
    try {
        return reinterpret_cast<jlong>(new maia::Network(file, cfg, tensors));
    } catch (const std::exception &e) {
        throwJava(env, e.what());
        return 0;
    }
}

JNIEXPORT void JNICALL Java_io_github_wizard302_wise4chess_engines_maia_MaiaNative_setThreads(
    JNIEnv *, jclass, jlong handle, jint threads) {
    network(handle)->setThreads(threads);
}

JNIEXPORT void JNICALL Java_io_github_wizard302_wise4chess_engines_maia_MaiaNative_evaluate(
    JNIEnv *env, jclass, jlong handle, jfloatArray features, jfloat selfElo, jfloat oppoElo, jfloatArray policy,
    jfloatArray value) {
    std::vector<float> in(env->GetArrayLength(features));
    env->GetFloatArrayRegion(features, 0, static_cast<jsize>(in.size()), in.data());
    float out[maia::kPolicySize], v[maia::kValueSize];
    network(handle)->evaluate(in.data(), selfElo, oppoElo, out, v);
    env->SetFloatArrayRegion(policy, 0, maia::kPolicySize, out);
    env->SetFloatArrayRegion(value, 0, maia::kValueSize, v);
}

JNIEXPORT void JNICALL Java_io_github_wizard302_wise4chess_engines_maia_MaiaNative_destroy(JNIEnv *, jclass,
                                                                                            jlong handle) {
    delete network(handle);
}

} // extern "C"

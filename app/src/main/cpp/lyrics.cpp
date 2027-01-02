#include <android/asset_manager_jni.h>
#include <jni.h>

#include <string>
#include <vector>

#include "ggml-backend.h"
#include "whisper.h"

static const char * MODEL = "ggml-small-q5_1.bin";

struct Call {
    JNIEnv * env;
    jobject self;
    jmethodID step;
    int percent = 0;
};

static jbyteArray fail(JNIEnv * env, const char * why) {
    if (!env->ExceptionCheck()) env->ThrowNew(env->FindClass("java/io/IOException"), why);
    return nullptr;
}

static std::string text(JNIEnv * env, jstring s) {
    const char * c = env->GetStringUTFChars(s, nullptr);
    std::string copy(c);
    env->ReleaseStringUTFChars(s, c);
    return copy;
}

// Isi hasilnya dijelaskan di heard() di modul core. Tulisannya dikirim sebagai byte, karena satu huruf bisa terbagi ke beberapa potongan.
extern "C" JNIEXPORT jbyteArray JNICALL
Java_id_arunika_citra_engine_Whisper_listen(JNIEnv * env, jobject self, jobject assets, jstring libs, jfloatArray sound, jint threads) {
    static const bool loaded = [&] { ggml_backend_load_all_from_path(text(env, libs).c_str()); return true; }();
    (void) loaded;
    if (ggml_backend_dev_count() == 0) return fail(env, "No processor library fits this phone");

    AAsset * model = AAssetManager_open(AAssetManager_fromJava(env, assets), MODEL, AASSET_MODE_STREAMING);
    if (model == nullptr) return fail(env, "The speech model is not in this app");
    whisper_model_loader loader = {};
    loader.context = model;
    loader.read = [](void * a, void * to, size_t size) -> size_t { int n = AAsset_read((AAsset *) a, to, size); return n < 0 ? 0 : n; };
    loader.eof = [](void * a) { return AAsset_getRemainingLength64((AAsset *) a) <= 0; };
    loader.close = [](void * a) { AAsset_close((AAsset *) a); };

    whisper_context_params setup = whisper_context_default_params();
    setup.use_gpu = false;
    // Waktu setiap kata dibaca dari perhatian model ke suaranya, dan itu tidak ada kalau flash attention dipakai.
    setup.flash_attn = false;
    setup.dtw_token_timestamps = true;
    setup.dtw_aheads_preset = WHISPER_AHEADS_SMALL;
    whisper_context * ctx = whisper_init_with_params(&loader, setup);
    if (ctx == nullptr) return fail(env, "The speech model can't be loaded");

    std::vector<float> samples(env->GetArrayLength(sound));
    env->GetFloatArrayRegion(sound, 0, (jsize) samples.size(), samples.data());

    Call call = { env, self, env->GetMethodID(env->GetObjectClass(self), "step", "(I)V") };
    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_BEAM_SEARCH);
    params.n_threads = threads;
    params.language = "auto";
    params.print_progress = false;
    params.print_realtime = false;
    params.print_timestamps = false;
    params.progress_callback_user_data = &call;
    params.progress_callback = [](whisper_context *, whisper_state *, int percent, void * c) { ((Call *) c)->percent = percent; };
    params.encoder_begin_callback_user_data = &call;
    params.encoder_begin_callback = [](whisper_context *, whisper_state *, void * c) {
        Call & to = *(Call *) c;
        if (!to.env->ExceptionCheck()) to.env->CallVoidMethod(to.self, to.step, to.percent);
        return !to.env->ExceptionCheck();
    };
    const int result = whisper_full(ctx, params, samples.data(), (int) samples.size());

    std::string out;
    if (result == 0) for (int s = 0; s < whisper_full_n_segments(ctx); s++) {
        out += '\x1d';
        for (int t = 0; t < whisper_full_n_tokens(ctx, s); t++) {
            const whisper_token_data data = whisper_full_get_token_data(ctx, s, t);
            if (data.id >= whisper_token_eot(ctx)) continue;
            out += std::to_string(data.t_dtw >= 0 ? data.t_dtw : whisper_full_get_segment_t0(ctx, s));
            out += '\x1f';
            out += whisper_full_get_token_text(ctx, s, t);
            out += '\x1e';
        }
    }
    whisper_free(ctx);
    if (env->ExceptionCheck()) return nullptr;
    if (result != 0) return fail(env, "The speech model stopped");
    jbyteArray bytes = env->NewByteArray((jsize) out.size());
    if (bytes != nullptr) env->SetByteArrayRegion(bytes, 0, (jsize) out.size(), (const jbyte *) out.data());
    return bytes;
}

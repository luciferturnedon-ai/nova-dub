#include <android/log.h>
#include <jni.h>

#include <atomic>
#include <cstring>
#include <string>

#include "whisper.h"

#define TAG "NovaWhisperJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {

struct NovaWhisperHandle {
    whisper_context* ctx = nullptr;
    std::atomic<bool> abort_requested{false};
};

struct CallbackContext {
    NovaWhisperHandle* handle = nullptr;
    JNIEnv* env = nullptr;
    jobject listener = nullptr;
    jmethodID on_progress_method = nullptr;
    int last_progress = -1;
};

bool nova_abort_callback(void* user_data) {
    auto* cb = static_cast<CallbackContext*>(user_data);
    if (!cb || !cb->handle) return false;
    return cb->handle->abort_requested.load(std::memory_order_relaxed);
}

bool nova_encoder_begin_callback(whisper_context* /*ctx*/, whisper_state* /*state*/, void* user_data) {
    // Return false to abort encoding cleanly when cancellation was requested.
    return !nova_abort_callback(user_data);
}

void nova_progress_callback(
        whisper_context* /*ctx*/,
        whisper_state* /*state*/,
        int progress,
        void* user_data
) {
    auto* cb = static_cast<CallbackContext*>(user_data);
    if (!cb || !cb->env || !cb->listener || !cb->on_progress_method) return;
    if (progress == cb->last_progress) return;
    cb->last_progress = progress;
    cb->env->CallVoidMethod(cb->listener, cb->on_progress_method, progress);
    if (cb->env->ExceptionCheck()) {
        cb->env->ExceptionClear();
    }
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_novadub_core_whisper_WhisperNativeEngine_nativeInitContext(
        JNIEnv* env,
        jobject /*thiz*/,
        jstring model_path_jstr
) {
    if (!model_path_jstr) return 0L;
    const char* model_path = env->GetStringUTFChars(model_path_jstr, nullptr);
    if (!model_path) return 0L;

    LOGI("Loading Whisper model from: %s", model_path);
    whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = false; // CPU/NEON inference for broad Android tablet compatibility

    whisper_context* ctx = whisper_init_from_file_with_params(model_path, cparams);
    env->ReleaseStringUTFChars(model_path_jstr, model_path);

    if (!ctx) {
        LOGE("whisper_init_from_file_with_params returned null");
        return 0L;
    }

    auto* handle = new NovaWhisperHandle();
    handle->ctx = ctx;
    handle->abort_requested.store(false, std::memory_order_relaxed);
    return reinterpret_cast<jlong>(handle);
}

JNIEXPORT void JNICALL
Java_com_novadub_core_whisper_WhisperNativeEngine_nativeRequestAbort(
        JNIEnv* /*env*/,
        jobject /*thiz*/,
        jlong handle_ptr
) {
    auto* handle = reinterpret_cast<NovaWhisperHandle*>(handle_ptr);
    if (handle) {
        handle->abort_requested.store(true, std::memory_order_relaxed);
        LOGI("Abort requested for active whisper inference");
    }
}

JNIEXPORT void JNICALL
Java_com_novadub_core_whisper_WhisperNativeEngine_nativeFreeContext(
        JNIEnv* /*env*/,
        jobject /*thiz*/,
        jlong handle_ptr
) {
    auto* handle = reinterpret_cast<NovaWhisperHandle*>(handle_ptr);
    if (handle) {
        if (handle->ctx) {
            whisper_free(handle->ctx);
            handle->ctx = nullptr;
        }
        delete handle;
        LOGI("Whisper native context freed");
    }
}

static jint run_whisper_transcribe(
        JNIEnv* env,
        jlong handle_ptr,
        jint num_threads,
        jfloatArray audio_data,
        jstring language_jstr,
        jstring initial_prompt_jstr,
        jobject progress_listener
) {
    auto* handle = reinterpret_cast<NovaWhisperHandle*>(handle_ptr);
    if (!handle || !handle->ctx || !audio_data) return -1;

    handle->abort_requested.store(false, std::memory_order_relaxed);

    const jsize n_samples = env->GetArrayLength(audio_data);
    if (n_samples <= 0) return -2;

    jfloat* samples = env->GetFloatArrayElements(audio_data, nullptr);
    if (!samples) return -3;

    const char* lang_chars = language_jstr ? env->GetStringUTFChars(language_jstr, nullptr) : nullptr;
    std::string lang = lang_chars ? std::string(lang_chars) : std::string("en");
    if (lang_chars) {
        env->ReleaseStringUTFChars(language_jstr, lang_chars);
    }

    std::string initial_prompt;
    if (initial_prompt_jstr) {
        const char* prompt_chars = env->GetStringUTFChars(initial_prompt_jstr, nullptr);
        if (prompt_chars) {
            initial_prompt = std::string(prompt_chars);
            env->ReleaseStringUTFChars(initial_prompt_jstr, prompt_chars);
        }
    }

    CallbackContext cb_ctx;
    cb_ctx.handle = handle;
    cb_ctx.env = env;
    cb_ctx.listener = progress_listener;
    if (progress_listener) {
        jclass listener_cls = env->GetObjectClass(progress_listener);
        cb_ctx.on_progress_method = env->GetMethodID(listener_cls, "onProgress", "(I)V");
        env->DeleteLocalRef(listener_cls);
    }

    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.print_realtime = false;
    params.print_progress = false;
    params.print_timestamps = false;
    params.print_special = false;
    params.translate = false;
    params.language = lang.c_str();
    params.initial_prompt = initial_prompt.empty() ? nullptr : initial_prompt.c_str();
    params.n_threads = num_threads > 0 ? num_threads : 4;
    params.offset_ms = 0;
    params.no_context = true;
    params.single_segment = false;
    params.suppress_blank = true;
    params.token_timestamps = false;
    params.abort_callback = nova_abort_callback;
    params.abort_callback_user_data = &cb_ctx;
    params.encoder_begin_callback = nova_encoder_begin_callback;
    params.encoder_begin_callback_user_data = &cb_ctx;
    params.progress_callback = nova_progress_callback;
    params.progress_callback_user_data = &cb_ctx;

    whisper_reset_timings(handle->ctx);
    const int rc = whisper_full(handle->ctx, params, samples, n_samples);

    env->ReleaseFloatArrayElements(audio_data, samples, JNI_ABORT);

    if (handle->abort_requested.load(std::memory_order_relaxed)) {
        return -99; // Cancelled
    }
    return rc;
}

JNIEXPORT jint JNICALL
Java_com_novadub_core_whisper_WhisperNativeEngine_nativeFullTranscribe(
        JNIEnv* env,
        jobject /*thiz*/,
        jlong handle_ptr,
        jint num_threads,
        jfloatArray audio_data,
        jstring language_jstr,
        jobject progress_listener
) {
    return run_whisper_transcribe(env, handle_ptr, num_threads, audio_data, language_jstr, nullptr, progress_listener);
}

JNIEXPORT jint JNICALL
Java_com_novadub_core_whisper_WhisperNativeEngine_nativeFullTranscribeWithPrompt(
        JNIEnv* env,
        jobject /*thiz*/,
        jlong handle_ptr,
        jint num_threads,
        jfloatArray audio_data,
        jstring language_jstr,
        jstring initial_prompt_jstr,
        jobject progress_listener
) {
    return run_whisper_transcribe(env, handle_ptr, num_threads, audio_data, language_jstr, initial_prompt_jstr, progress_listener);
}

JNIEXPORT jint JNICALL
Java_com_novadub_core_whisper_WhisperNativeEngine_nativeGetSegmentCount(
        JNIEnv* /*env*/,
        jobject /*thiz*/,
        jlong handle_ptr
) {
    auto* handle = reinterpret_cast<NovaWhisperHandle*>(handle_ptr);
    if (!handle || !handle->ctx) return 0;
    return whisper_full_n_segments(handle->ctx);
}

JNIEXPORT jstring JNICALL
Java_com_novadub_core_whisper_WhisperNativeEngine_nativeGetSegmentText(
        JNIEnv* env,
        jobject /*thiz*/,
        jlong handle_ptr,
        jint index
) {
    auto* handle = reinterpret_cast<NovaWhisperHandle*>(handle_ptr);
    if (!handle || !handle->ctx) return env->NewStringUTF("");
    const char* text = whisper_full_get_segment_text(handle->ctx, index);
    return env->NewStringUTF(text ? text : "");
}

JNIEXPORT jlong JNICALL
Java_com_novadub_core_whisper_WhisperNativeEngine_nativeGetSegmentT0Ms(
        JNIEnv* /*env*/,
        jobject /*thiz*/,
        jlong handle_ptr,
        jint index
) {
    auto* handle = reinterpret_cast<NovaWhisperHandle*>(handle_ptr);
    if (!handle || !handle->ctx) return 0L;
    // whisper.cpp returns centiseconds (10ms units)
    return static_cast<jlong>(whisper_full_get_segment_t0(handle->ctx, index)) * 10L;
}

JNIEXPORT jlong JNICALL
Java_com_novadub_core_whisper_WhisperNativeEngine_nativeGetSegmentT1Ms(
        JNIEnv* /*env*/,
        jobject /*thiz*/,
        jlong handle_ptr,
        jint index
) {
    auto* handle = reinterpret_cast<NovaWhisperHandle*>(handle_ptr);
    if (!handle || !handle->ctx) return 0L;
    return static_cast<jlong>(whisper_full_get_segment_t1(handle->ctx, index)) * 10L;
}

JNIEXPORT jstring JNICALL
Java_com_novadub_core_whisper_WhisperNativeEngine_nativeGetSystemInfo(
        JNIEnv* env,
        jobject /*thiz*/
) {
    const char* info = whisper_print_system_info();
    return env->NewStringUTF(info ? info : "whisper.cpp");
}

} // extern "C"

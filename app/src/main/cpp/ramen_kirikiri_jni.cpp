#include <jni.h>

#include <aaudio/AAudio.h>
#include <android/native_window_jni.h>

#include <algorithm>
#include <climits>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <limits>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <vector>

#include "tjs.h"
#include "GraphicsLoaderIntf.h"

using namespace TJS;

namespace {

constexpr uint64_t kMaxTlgPixels = 16ULL * 1024ULL * 1024ULL;
constexpr size_t kMaxTlgInputBytes = 128ULL * 1024ULL * 1024ULL;
constexpr size_t kMaxScriptChars = 8ULL * 1024ULL * 1024ULL;

void ThrowJava(JNIEnv *env, const char *className, const char *message) {
    jclass exceptionClass = env->FindClass(className);
    if (exceptionClass != nullptr) {
        env->ThrowNew(exceptionClass, message);
        env->DeleteLocalRef(exceptionClass);
    }
}

void ThrowIllegalState(JNIEnv *env, const char *message) {
    ThrowJava(env, "java/lang/IllegalStateException", message);
}

void ThrowIllegalArgument(JNIEnv *env, const char *message) {
    ThrowJava(env, "java/lang/IllegalArgumentException", message);
}

std::wstring ToWide(JNIEnv *env, jstring value) {
    if (value == nullptr) return {};
    const jsize length = env->GetStringLength(value);
    const jchar *characters = env->GetStringChars(value, nullptr);
    if (characters == nullptr) throw std::runtime_error("Unable to read Java string");

    std::wstring result;
    result.reserve(static_cast<size_t>(length));
    for (jsize i = 0; i < length; ++i) {
        uint32_t codePoint = characters[i];
        if (codePoint >= 0xD800 && codePoint <= 0xDBFF && i + 1 < length) {
            const uint32_t low = characters[i + 1];
            if (low >= 0xDC00 && low <= 0xDFFF) {
                codePoint = 0x10000 + ((codePoint - 0xD800) << 10) + (low - 0xDC00);
                ++i;
            } else {
                codePoint = 0xFFFD;
            }
        } else if (codePoint >= 0xDC00 && codePoint <= 0xDFFF) {
            codePoint = 0xFFFD;
        }

#if WCHAR_MAX <= 0xFFFF
        if (codePoint <= 0xFFFF) {
            result.push_back(static_cast<wchar_t>(codePoint));
        } else {
            codePoint -= 0x10000;
            result.push_back(static_cast<wchar_t>(0xD800 + (codePoint >> 10)));
            result.push_back(static_cast<wchar_t>(0xDC00 + (codePoint & 0x3FF)));
        }
#else
        result.push_back(static_cast<wchar_t>(codePoint));
#endif
    }

    env->ReleaseStringChars(value, characters);
    return result;
}

class MemoryBinaryStream final : public TJS::tTJSBinaryStream {
public:
    explicit MemoryBinaryStream(const std::vector<uint8_t> &bytes) : bytes_(bytes) {}

    TJS::tjs_uint64 TJS_INTF_METHOD Seek(TJS::tjs_int64 offset, TJS::tjs_int whence) override {
        int64_t base = 0;
        if (whence == 0) {
            base = 0;
        } else if (whence == 1) {
            base = static_cast<int64_t>(position_);
        } else if (whence == 2) {
            base = static_cast<int64_t>(bytes_.size());
        } else {
            throw std::runtime_error("Unsupported TLG stream seek mode");
        }

        if ((offset > 0 && base > std::numeric_limits<int64_t>::max() - offset) ||
            (offset < 0 && base < std::numeric_limits<int64_t>::min() - offset)) {
            throw std::runtime_error("TLG stream seek overflow");
        }
        const int64_t next = base + offset;
        if (next < 0 || static_cast<uint64_t>(next) > bytes_.size()) {
            throw std::runtime_error("TLG stream seek outside input");
        }
        position_ = static_cast<size_t>(next);
        return static_cast<TJS::tjs_uint64>(position_);
    }

    TJS::tjs_uint TJS_INTF_METHOD Read(void *buffer, TJS::tjs_uint requested) override {
        if (buffer == nullptr || requested == 0 || position_ >= bytes_.size()) return 0;
        const size_t count = std::min(static_cast<size_t>(requested), bytes_.size() - position_);
        std::memcpy(buffer, bytes_.data() + position_, count);
        position_ += count;
        return static_cast<TJS::tjs_uint>(count);
    }

    TJS::tjs_uint TJS_INTF_METHOD Write(const void *buffer, TJS::tjs_uint requested) override {
        (void)buffer;
        (void)requested;
        return 0;
    }

    TJS::tjs_uint64 TJS_INTF_METHOD GetSize() override {
        return static_cast<TJS::tjs_uint64>(bytes_.size());
    }

private:
    const std::vector<uint8_t> &bytes_;
    size_t position_ = 0;
};

struct TlgImage {
    TJS::tjs_uint width = 0;
    TJS::tjs_uint height = 0;
    std::vector<uint8_t> bgra;
};

void TlgSetSize(void *opaque, TJS::tjs_uint width, TJS::tjs_uint height) {
    auto *image = static_cast<TlgImage *>(opaque);
    if (width == 0 || height == 0 || width > 8192 || height > 8192) {
        throw std::runtime_error("TLG dimensions are invalid or exceed 8192x8192");
    }
    const uint64_t pixels = static_cast<uint64_t>(width) * static_cast<uint64_t>(height);
    if (pixels > kMaxTlgPixels || pixels > std::numeric_limits<size_t>::max() / 4ULL) {
        throw std::runtime_error("TLG image exceeds the configured pixel limit");
    }
    image->width = width;
    image->height = height;
    image->bgra.assign(static_cast<size_t>(pixels * 4ULL), 0);
}

void *TlgScanLine(void *opaque, TJS::tjs_int y) {
    auto *image = static_cast<TlgImage *>(opaque);
    if (y < 0) return nullptr;
    if (static_cast<TJS::tjs_uint>(y) >= image->height || image->bgra.empty()) {
        throw std::runtime_error("TLG decoder requested an invalid scanline");
    }
    return image->bgra.data() + static_cast<size_t>(y) * image->width * 4ULL;
}

TlgImage DecodeTlg(const std::vector<uint8_t> &bytes) {
    if (bytes.size() < 11 || bytes.size() > kMaxTlgInputBytes) {
        throw std::runtime_error("TLG input size is outside the configured bounds");
    }
    TlgImage image;
    MemoryBinaryStream stream(bytes);
    TVPLoadTLG(nullptr, &image, TlgSetSize, TlgScanLine, nullptr, &stream, 0, glmNormal);
    if (image.width == 0 || image.height == 0 || image.bgra.empty()) {
        throw std::runtime_error("TLG decoder returned an empty image");
    }
    return image;
}

void PutLe32(uint8_t *target, uint32_t value) {
    target[0] = static_cast<uint8_t>(value & 0xFF);
    target[1] = static_cast<uint8_t>((value >> 8) & 0xFF);
    target[2] = static_cast<uint8_t>((value >> 16) & 0xFF);
    target[3] = static_cast<uint8_t>((value >> 24) & 0xFF);
}

struct AudioState {
    double phase = 0.0;
    float frequency = 440.0f;
    float volume = 0.15f;
    int64_t framesRemaining = 0;
};

struct NativeRuntime {
    TJS::tTJS *vm = nullptr;
    AAudioStream *audioStream = nullptr;
    AudioState audioState;
    std::mutex audioMutex;

    NativeRuntime() : vm(new TJS::tTJS()) {}

    ~NativeRuntime() {
        StopAudio();
        if (vm != nullptr) {
            vm->Release();
            vm = nullptr;
        }
    }

    void StopAudio() {
        std::lock_guard<std::mutex> guard(audioMutex);
        if (audioStream != nullptr) {
            AAudioStream_requestStop(audioStream);
            AAudioStream_close(audioStream);
            audioStream = nullptr;
        }
    }
};

aaudio_data_callback_result_t AudioCallback(
    AAudioStream *stream,
    void *userData,
    void *audioData,
    int32_t numFrames
) {
    auto *state = static_cast<AudioState *>(userData);
    auto *output = static_cast<float *>(audioData);
    const int32_t sampleRate = AAudioStream_getSampleRate(stream);
    constexpr double kTwoPi = 6.28318530717958647692;

    for (int32_t frame = 0; frame < numFrames; ++frame) {
        float sample = 0.0f;
        if (state->framesRemaining > 0) {
            sample = static_cast<float>(std::sin(state->phase)) * state->volume;
            state->phase += kTwoPi * static_cast<double>(state->frequency) /
                            static_cast<double>(std::max(sampleRate, 1));
            if (state->phase >= kTwoPi) state->phase = std::fmod(state->phase, kTwoPi);
            --state->framesRemaining;
        }
        output[frame * 2] = sample;
        output[frame * 2 + 1] = sample;
    }
    return state->framesRemaining <= 0
        ? AAUDIO_CALLBACK_RESULT_STOP
        : AAUDIO_CALLBACK_RESULT_CONTINUE;
}

NativeRuntime *GetRuntime(JNIEnv *env, jlong handle) {
    if (handle == 0) {
        ThrowIllegalState(env, "KiriKiri native runtime is already closed");
        return nullptr;
    }
    return reinterpret_cast<NativeRuntime *>(handle);
}

void ExecuteScript(JNIEnv *env, NativeRuntime *runtime, jstring source, jstring name) {
    if (runtime == nullptr || runtime->vm == nullptr) {
        ThrowIllegalState(env, "KiriKiri TJS2 VM is not available");
        return;
    }
    try {
        const std::wstring script = ToWide(env, source);
        const std::wstring scriptName = ToWide(env, name);
        if (env->ExceptionCheck()) return;
        if (script.size() > kMaxScriptChars) {
            ThrowIllegalArgument(env, "TJS2 script exceeds the configured character limit");
            return;
        }
        runtime->vm->ExecScript(
            script.c_str(),
            nullptr,
            nullptr,
            scriptName.empty() ? TJS_W("ramen://script") : scriptName.c_str(),
            0
        );
    } catch (...) {
        ThrowIllegalState(env, "TJS2 script execution failed");
    }
}

}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_helterfall_ramen_runtime_kirikiri_KirikiriNativeRuntime_nativeCreate(
    JNIEnv *env, jobject /* thiz */
) {
    try {
        return reinterpret_cast<jlong>(new NativeRuntime());
    } catch (...) {
        ThrowIllegalState(env, "Unable to initialize the KiriKiri TJS2 VM");
        return 0;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_helterfall_ramen_runtime_kirikiri_KirikiriNativeRuntime_nativeDestroy(
    JNIEnv * /* env */, jobject /* thiz */, jlong handle
) {
    delete reinterpret_cast<NativeRuntime *>(handle);
}

extern "C" JNIEXPORT jstring JNICALL
Java_io_github_helterfall_ramen_runtime_kirikiri_KirikiriNativeRuntime_nativeVersion(
    JNIEnv *env, jobject /* thiz */
) {
    return env->NewStringUTF("KiriKiriZ TJS2 2.4.28 + upstream TLG5/6");
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_helterfall_ramen_runtime_kirikiri_KirikiriNativeRuntime_nativeExecute(
    JNIEnv *env, jobject /* thiz */, jlong handle, jstring source, jstring name
) {
    ExecuteScript(env, GetRuntime(env, handle), source, name);
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_helterfall_ramen_runtime_kirikiri_KirikiriNativeRuntime_nativeExecuteXp3Entry(
    JNIEnv *env,
    jobject /* thiz */,
    jlong handle,
    jobject entryProvider,
    jstring entryName,
    jstring scriptName
) {
    if (entryProvider == nullptr || entryName == nullptr) {
        ThrowIllegalArgument(env, "XP3 script provider and entry name are required");
        return;
    }

    jclass providerClass = env->GetObjectClass(entryProvider);
    if (providerClass == nullptr) return;
    jmethodID readText = env->GetMethodID(
        providerClass,
        "readEntryText",
        "(Ljava/lang/String;)Ljava/lang/String;"
    );
    if (readText == nullptr) {
        env->DeleteLocalRef(providerClass);
        ThrowIllegalState(env, "XP3 provider does not expose readEntryText(String)");
        return;
    }
    auto script = static_cast<jstring>(env->CallObjectMethod(entryProvider, readText, entryName));
    env->DeleteLocalRef(providerClass);
    if (env->ExceptionCheck() || script == nullptr) return;

    ExecuteScript(env, GetRuntime(env, handle), script, scriptName);
    env->DeleteLocalRef(script);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_io_github_helterfall_ramen_runtime_kirikiri_KirikiriNativeRuntime_nativeDecodeTlg(
    JNIEnv *env, jobject /* thiz */, jbyteArray encoded
) {
    if (encoded == nullptr) {
        ThrowIllegalArgument(env, "TLG input must not be null");
        return nullptr;
    }
    const jsize length = env->GetArrayLength(encoded);
    if (length < 11 || static_cast<size_t>(length) > kMaxTlgInputBytes) {
        ThrowIllegalArgument(env, "TLG input size is outside the configured bounds");
        return nullptr;
    }

    std::vector<uint8_t> input(static_cast<size_t>(length));
    env->GetByteArrayRegion(encoded, 0, length, reinterpret_cast<jbyte *>(input.data()));
    if (env->ExceptionCheck()) return nullptr;

    try {
        TlgImage image = DecodeTlg(input);
        const size_t payloadBytes = image.bgra.size();
        if (payloadBytes > static_cast<size_t>(std::numeric_limits<jsize>::max()) - 8ULL) {
            ThrowIllegalArgument(env, "Decoded TLG image is too large for a Java byte array");
            return nullptr;
        }
        std::vector<uint8_t> result(payloadBytes + 8ULL);
        PutLe32(result.data(), image.width);
        PutLe32(result.data() + 4, image.height);
        std::memcpy(result.data() + 8, image.bgra.data(), payloadBytes);

        jbyteArray output = env->NewByteArray(static_cast<jsize>(result.size()));
        if (output == nullptr) return nullptr;
        env->SetByteArrayRegion(
            output,
            0,
            static_cast<jsize>(result.size()),
            reinterpret_cast<const jbyte *>(result.data())
        );
        return output;
    } catch (...) {
        ThrowIllegalArgument(env, "Upstream KiriKiriZ TLG5/6 decoder rejected the image");
        return nullptr;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_helterfall_ramen_runtime_kirikiri_KirikiriNativeRuntime_nativePresentPixels(
    JNIEnv *env,
    jobject /* thiz */,
    jobject surface,
    jint width,
    jint height,
    jbyteArray bgraPixels
) {
    if (surface == nullptr || bgraPixels == nullptr || width <= 0 || height <= 0 ||
        width > 8192 || height > 8192) {
        ThrowIllegalArgument(env, "Surface, pixels, or image dimensions are invalid");
        return;
    }
    const uint64_t expected = static_cast<uint64_t>(width) *
                             static_cast<uint64_t>(height) * 4ULL;
    if (expected > static_cast<uint64_t>(std::numeric_limits<jsize>::max()) ||
        env->GetArrayLength(bgraPixels) != static_cast<jsize>(expected)) {
        ThrowIllegalArgument(env, "Pixel buffer length does not match image dimensions");
        return;
    }

    ANativeWindow *window = ANativeWindow_fromSurface(env, surface);
    if (window == nullptr) {
        ThrowIllegalState(env, "Android could not obtain the rendering surface");
        return;
    }

    const int geometryResult = ANativeWindow_setBuffersGeometry(
        window, width, height, WINDOW_FORMAT_RGBA_8888
    );
    if (geometryResult != 0) {
        ANativeWindow_release(window);
        ThrowIllegalState(env, "Android could not configure the rendering surface");
        return;
    }

    ANativeWindow_Buffer buffer;
    if (ANativeWindow_lock(window, &buffer, nullptr) != 0) {
        ANativeWindow_release(window);
        ThrowIllegalState(env, "Android could not lock the rendering surface");
        return;
    }

    std::vector<uint8_t> source(static_cast<size_t>(expected));
    env->GetByteArrayRegion(
        bgraPixels, 0, static_cast<jsize>(expected),
        reinterpret_cast<jbyte *>(source.data())
    );
    if (env->ExceptionCheck()) {
        ANativeWindow_unlockAndPost(window);
        ANativeWindow_release(window);
        return;
    }

    auto *destination = static_cast<uint8_t *>(buffer.bits);
    for (jint y = 0; y < height && y < buffer.height; ++y) {
        const uint8_t *src = source.data() + static_cast<size_t>(y) * width * 4ULL;
        uint8_t *dst = destination + static_cast<size_t>(y) * buffer.stride * 4ULL;
        const jint rowWidth = std::min(width, buffer.width);
        for (jint x = 0; x < rowWidth; ++x) {
            dst[x * 4] = src[x * 4 + 2];     // R
            dst[x * 4 + 1] = src[x * 4 + 1]; // G
            dst[x * 4 + 2] = src[x * 4];     // B
            dst[x * 4 + 3] = src[x * 4 + 3]; // A
        }
    }
    ANativeWindow_unlockAndPost(window);
    ANativeWindow_release(window);
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_helterfall_ramen_runtime_kirikiri_KirikiriNativeRuntime_nativeStartTone(
    JNIEnv *env,
    jobject /* thiz */,
    jlong handle,
    jfloat frequency,
    jlong durationMillis,
    jfloat volume
) {
    NativeRuntime *runtime = GetRuntime(env, handle);
    if (runtime == nullptr) return;
    if (!std::isfinite(frequency) || !std::isfinite(volume) ||
        frequency < 20.0f || frequency > 12000.0f ||
        durationMillis <= 0 || durationMillis > 30000) {
        ThrowIllegalArgument(env, "Tone parameters are outside the supported range");
        return;
    }

    std::lock_guard<std::mutex> guard(runtime->audioMutex);
    if (runtime->audioStream != nullptr) {
        AAudioStream_requestStop(runtime->audioStream);
        AAudioStream_close(runtime->audioStream);
        runtime->audioStream = nullptr;
    }

    runtime->audioState.phase = 0.0;
    runtime->audioState.frequency = frequency;
    runtime->audioState.volume = std::max(0.0f, std::min(volume, 0.5f));
    runtime->audioState.framesRemaining = 0;

    AAudioStreamBuilder *builder = nullptr;
    aaudio_result_t result = AAudio_createStreamBuilder(&builder);
    if (result != AAUDIO_OK || builder == nullptr) {
        ThrowIllegalState(env, "AAudio stream builder could not be created");
        return;
    }

    AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_OUTPUT);
    AAudioStreamBuilder_setFormat(builder, AAUDIO_FORMAT_PCM_FLOAT);
    AAudioStreamBuilder_setChannelCount(builder, 2);
    AAudioStreamBuilder_setSampleRate(builder, 48000);
    AAudioStreamBuilder_setDataCallback(builder, AudioCallback, &runtime->audioState);
    result = AAudioStreamBuilder_openStream(builder, &runtime->audioStream);
    AAudioStreamBuilder_delete(builder);
    if (result != AAUDIO_OK || runtime->audioStream == nullptr) {
        runtime->audioStream = nullptr;
        ThrowIllegalState(env, "AAudio could not open an output stream");
        return;
    }

    const int32_t sampleRate = AAudioStream_getSampleRate(runtime->audioStream);
    runtime->audioState.framesRemaining =
        static_cast<int64_t>(sampleRate) * durationMillis / 1000LL;
    result = AAudioStream_requestStart(runtime->audioStream);
    if (result != AAUDIO_OK) {
        AAudioStream_close(runtime->audioStream);
        runtime->audioStream = nullptr;
        ThrowIllegalState(env, "AAudio could not start playback");
    }
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_helterfall_ramen_runtime_kirikiri_KirikiriNativeRuntime_nativeStopTone(
    JNIEnv *env, jobject /* thiz */, jlong handle
) {
    NativeRuntime *runtime = GetRuntime(env, handle);
    if (runtime != nullptr) runtime->StopAudio();
}


extern "C" JNIEXPORT jbyteArray JNICALL
Java_io_github_helterfall_ramen_runtime_kirikiri_KirikiriNativeRuntime_nativeReadXp3Entry(
    JNIEnv *env,
    jobject /* thiz */,
    jobject entryProvider,
    jstring entryName
) {
    if (entryProvider == nullptr || entryName == nullptr) {
        ThrowIllegalArgument(env, "XP3 resource provider and entry name are required");
        return nullptr;
    }
    jclass providerClass = env->GetObjectClass(entryProvider);
    if (providerClass == nullptr) return nullptr;
    jmethodID readBytes = env->GetMethodID(
        providerClass,
        "readEntryBytes",
        "(Ljava/lang/String;)[B"
    );
    if (readBytes == nullptr) {
        env->DeleteLocalRef(providerClass);
        ThrowIllegalState(env, "XP3 provider does not expose readEntryBytes(String)");
        return nullptr;
    }
    auto bytes = static_cast<jbyteArray>(
        env->CallObjectMethod(entryProvider, readBytes, entryName)
    );
    env->DeleteLocalRef(providerClass);
    if (env->ExceptionCheck() || bytes == nullptr) return nullptr;
    return bytes;
}

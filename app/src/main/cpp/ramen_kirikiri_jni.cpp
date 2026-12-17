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
#include <utility>
#include <vector>

#define STB_VORBIS_HEADER_ONLY
#include "stb_vorbis.c"

#include "tjs.h"
#include "tjsError.h"
#include "GraphicsLoaderIntf.h"
#include "SystemImpl.h"
#include "SystemIntf.h"
#include "StorageImpl.h"
#include "AndroidTvpStubs.h"

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void * /* reserved */) {
    TVPAndroidSetJavaVm(vm);
    return JNI_VERSION_1_6;
}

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

std::string WideToUtf8(const std::wstring &value) {
    std::string result;
    result.reserve(value.size());
    for (size_t i = 0; i < value.size(); ++i) {
        uint32_t cp = static_cast<uint32_t>(value[i]);
#if WCHAR_MAX <= 0xFFFF
        if (cp >= 0xD800 && cp <= 0xDBFF && i + 1 < value.size()) {
            const uint32_t low = static_cast<uint32_t>(value[i + 1]);
            if (low >= 0xDC00 && low <= 0xDFFF) {
                cp = 0x10000 + ((cp - 0xD800) << 10) + (low - 0xDC00);
                ++i;
            } else cp = 0xFFFD;
        } else if (cp >= 0xDC00 && cp <= 0xDFFF) cp = 0xFFFD;
#else
        if (cp > 0x10FFFF || (cp >= 0xD800 && cp <= 0xDFFF)) cp = 0xFFFD;
#endif
        if (cp <= 0x7F) result.push_back(static_cast<char>(cp));
        else if (cp <= 0x7FF) {
            result.push_back(static_cast<char>(0xC0 | (cp >> 6)));
            result.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        } else if (cp <= 0xFFFF) {
            result.push_back(static_cast<char>(0xE0 | (cp >> 12)));
            result.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
            result.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        } else {
            result.push_back(static_cast<char>(0xF0 | (cp >> 18)));
            result.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3F)));
            result.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
            result.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        }
    }
    return result;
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

aaudio_data_callback_result_t AudioCallback(
    AAudioStream *stream,
    void *userData,
    void *audioData,
    int32_t numFrames
);

struct AudioState {
    double phase = 0.0;
    float frequency = 440.0f;
    float volume = 0.15f;
    int64_t framesRemaining = 0;
    int64_t framePosition = 0;
    int pcmChannels = 0;
    std::vector<int16_t> pcm;
};

struct NativeRuntime;
NativeRuntime *gActiveNativeRuntime = nullptr;

jstring NewJavaString(JNIEnv *env, const std::wstring &value) {
    if (env == nullptr) return nullptr;
    std::vector<jchar> utf16;
    utf16.reserve(value.size());
    for (wchar_t raw : value) {
        uint32_t cp = static_cast<uint32_t>(raw);
#if WCHAR_MAX > 0xFFFF
        if (cp > 0x10FFFF || (cp >= 0xD800 && cp <= 0xDFFF)) cp = 0xFFFD;
        if (cp <= 0xFFFF) utf16.push_back(static_cast<jchar>(cp));
        else {
            cp -= 0x10000;
            utf16.push_back(static_cast<jchar>(0xD800 + (cp >> 10)));
            utf16.push_back(static_cast<jchar>(0xDC00 + (cp & 0x3FF)));
        }
#else
        utf16.push_back(static_cast<jchar>(cp));
#endif
    }
    return env->NewString(utf16.empty() ? nullptr : utf16.data(), static_cast<jsize>(utf16.size()));
}

struct NativeRuntime {
    TJS::tTJS *vm = nullptr;
    AAudioStream *audioStream = nullptr;
    AudioState audioState;
    std::mutex audioMutex;
    JavaVM *javaVm = nullptr;
    jobject javaOwner = nullptr;
    jmethodID renderTextMethod = nullptr;
    jmethodID platformCommandMethod = nullptr;
    std::mutex scriptMutex;

    NativeRuntime(JNIEnv *env, jobject owner) {
        if (env == nullptr || owner == nullptr || env->GetJavaVM(&javaVm) != JNI_OK) {
            throw std::runtime_error("Unable to retain the Kotlin runtime owner");
        }
        javaOwner = env->NewGlobalRef(owner);
        if (javaOwner == nullptr) throw std::runtime_error("Unable to retain the Kotlin runtime owner");
        jclass ownerClass = env->GetObjectClass(owner);
        if (ownerClass != nullptr) {
            renderTextMethod = env->GetMethodID(ownerClass, "renderTextFromTjs", "(Ljava/lang/String;)V");
            platformCommandMethod = env->GetMethodID(
                ownerClass, "dispatchTjsPlatformCommand",
                "(Ljava/lang/String;JJIIIIILjava/lang/String;[B)J"
            );
            env->DeleteLocalRef(ownerClass);
        }
        if (renderTextMethod == nullptr || platformCommandMethod == nullptr || env->ExceptionCheck()) {
            env->DeleteGlobalRef(javaOwner);
            javaOwner = nullptr;
            if (env->ExceptionCheck()) env->ExceptionClear();
            throw std::runtime_error("Kotlin runtime is missing renderTextFromTjs(String)");
        }
        vm = new TJS::tTJS();
        try {
            TVPAndroidRegisterSystem(vm);
            gActiveNativeRuntime = this;
        } catch (...) {
            vm->Release();
            vm = nullptr;
            env->DeleteGlobalRef(javaOwner);
            javaOwner = nullptr;
            throw;
        }
    }

    ~NativeRuntime() {
        if (gActiveNativeRuntime == this) gActiveNativeRuntime = nullptr;
        StopAudio();
        TVPAndroidUnmountXp3Provider();
        TVPAndroidUnmountGameDirectory();
        if (vm != nullptr) {
            TVPAndroidUnregisterSystem(vm);
            vm->Release();
            vm = nullptr;
        }
        ReleaseJavaOwner();
    }

    void ReleaseJavaOwner() {
        if (javaOwner == nullptr || javaVm == nullptr) return;
        JNIEnv *env = nullptr;
        bool attached = false;
        const jint status = javaVm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6);
        if (status == JNI_EDETACHED) {
            if (javaVm->AttachCurrentThread(&env, nullptr) != JNI_OK) return;
            attached = true;
        } else if (status != JNI_OK) {
            return;
        }
        env->DeleteGlobalRef(javaOwner);
        javaOwner = nullptr;
        if (attached) javaVm->DetachCurrentThread();
    }

    bool DrawTjsText(const tjs_char *text) {
        if (text == nullptr || javaVm == nullptr || javaOwner == nullptr || renderTextMethod == nullptr) return false;
        JNIEnv *env = nullptr;
        bool attached = false;
        const jint status = javaVm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6);
        if (status == JNI_EDETACHED) {
            if (javaVm->AttachCurrentThread(&env, nullptr) != JNI_OK) return false;
            attached = true;
        } else if (status != JNI_OK) {
            return false;
        }
        std::vector<jchar> utf16;
        for (size_t i = 0; text[i] != 0; ++i) {
            uint32_t cp = static_cast<uint32_t>(text[i]);
#if WCHAR_MAX > 0xFFFF
            if (cp > 0x10FFFF || (cp >= 0xD800 && cp <= 0xDFFF)) cp = 0xFFFD;
            if (cp <= 0xFFFF) {
                utf16.push_back(static_cast<jchar>(cp));
            } else {
                cp -= 0x10000;
                utf16.push_back(static_cast<jchar>(0xD800 + (cp >> 10)));
                utf16.push_back(static_cast<jchar>(0xDC00 + (cp & 0x3FF)));
            }
#else
            utf16.push_back(static_cast<jchar>(cp));
#endif
        }
        jstring value = env->NewString(utf16.empty() ? nullptr : utf16.data(), static_cast<jsize>(utf16.size()));
        if (value == nullptr) {
            if (attached) javaVm->DetachCurrentThread();
            return false;
        }
        env->CallVoidMethod(javaOwner, renderTextMethod, value);
        env->DeleteLocalRef(value);
        const bool success = !env->ExceptionCheck();
        if (!success) env->ExceptionClear();
        if (attached) javaVm->DetachCurrentThread();
        return success;
    }

    JNIEnv *GetJniEnv(bool *attached) const {
        if (attached) *attached = false;
        if (javaVm == nullptr) return nullptr;
        JNIEnv *env = nullptr;
        const jint status = javaVm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6);
        if (status == JNI_OK) return env;
        if (status != JNI_EDETACHED || javaVm->AttachCurrentThread(&env, nullptr) != JNI_OK)
            return nullptr;
        if (attached) *attached = true;
        return env;
    }

    void ReleaseJniEnv(JNIEnv *env, bool attached) const {
        if (attached && env != nullptr && javaVm != nullptr) javaVm->DetachCurrentThread();
    }

    std::int64_t PlatformCommand(
        const char *operation, std::int64_t windowId, std::int64_t layerId,
        tjs_int a, tjs_int b, tjs_int c, tjs_int d, tjs_int e,
        const ttstr &text, const tjs_uint8 *bytes, size_t length
    ) {
        if (javaOwner == nullptr || platformCommandMethod == nullptr || operation == nullptr)
            return 0;
        if (length > 64ULL * 1024ULL * 1024ULL ||
            length > static_cast<size_t>(std::numeric_limits<jsize>::max())) return 0;
        bool attached = false;
        JNIEnv *env = GetJniEnv(&attached);
        if (env == nullptr) return 0;
        jstring operationValue = env->NewStringUTF(operation);
        jstring textValue = NewJavaString(env, text.AsStdString());
        jbyteArray byteValue = nullptr;
        if (bytes != nullptr && length > 0) {
            byteValue = env->NewByteArray(static_cast<jsize>(length));
            if (byteValue != nullptr) {
                env->SetByteArrayRegion(byteValue, 0, static_cast<jsize>(length),
                                         reinterpret_cast<const jbyte *>(bytes));
            }
        }
        jlong result = 0;
        if (operationValue != nullptr && textValue != nullptr &&
            ((bytes == nullptr || length == 0) || byteValue != nullptr) && !env->ExceptionCheck()) {
            result = env->CallLongMethod(
                javaOwner, platformCommandMethod, operationValue,
                static_cast<jlong>(windowId), static_cast<jlong>(layerId),
                static_cast<jint>(a), static_cast<jint>(b), static_cast<jint>(c),
                static_cast<jint>(d), static_cast<jint>(e), textValue, byteValue
            );
        }
        if (env->ExceptionCheck()) {
            env->ExceptionDescribe();
            env->ExceptionClear();
            result = 0;
        }
        if (operationValue) env->DeleteLocalRef(operationValue);
        if (textValue) env->DeleteLocalRef(textValue);
        if (byteValue) env->DeleteLocalRef(byteValue);
        ReleaseJniEnv(env, attached);
        return static_cast<std::int64_t>(result);
    }

    void DispatchTouch(tjs_int action, tjs_real x, tjs_real y, tjs_uint32 pointerId) {
        std::lock_guard<std::mutex> guard(scriptMutex);
        if (vm == nullptr) return;
        TVPAndroidDispatchTouch(action, x, y, pointerId);
    }

    void StopAudioLocked() {
        if (audioStream != nullptr) {
            AAudioStream_requestStop(audioStream);
            AAudioStream_close(audioStream);
            audioStream = nullptr;
        }
        audioState.pcm.clear();
        audioState.pcmChannels = 0;
        audioState.framesRemaining = 0;
        audioState.framePosition = 0;
    }

    void StopAudio() {
        std::lock_guard<std::mutex> guard(audioMutex);
        StopAudioLocked();
    }

    aaudio_result_t OpenOutputLocked(int32_t sampleRate) {
        AAudioStreamBuilder *builder = nullptr;
        aaudio_result_t result = AAudio_createStreamBuilder(&builder);
        if (result != AAUDIO_OK || builder == nullptr) return result;

        AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_OUTPUT);
        AAudioStreamBuilder_setFormat(builder, AAUDIO_FORMAT_PCM_FLOAT);
        AAudioStreamBuilder_setChannelCount(builder, 2);
        AAudioStreamBuilder_setSampleRate(builder, sampleRate);
        // These metadata setters were added in Android 28. The native
        // target remains API 26; older devices use AAudio's default attributes.
#if defined(__ANDROID_API__) && __ANDROID_API__ >= 28
        AAudioStreamBuilder_setUsage(builder, AAUDIO_USAGE_GAME);
        AAudioStreamBuilder_setContentType(builder, AAUDIO_CONTENT_TYPE_MUSIC);
#endif
        AAudioStreamBuilder_setDataCallback(builder, AudioCallback, &audioState);
        result = AAudioStreamBuilder_openStream(builder, &audioStream);
        AAudioStreamBuilder_delete(builder);
        if (result != AAUDIO_OK || audioStream == nullptr) {
            audioStream = nullptr;
            return result;
        }
        result = AAudioStream_requestStart(audioStream);
        if (result != AAUDIO_OK) {
            AAudioStream_close(audioStream);
            audioStream = nullptr;
        }
        return result;
    }

    void StartTone(float frequency, int64_t durationMillis, float volume) {
        std::lock_guard<std::mutex> guard(audioMutex);
        StopAudioLocked();
        audioState.phase = 0.0;
        audioState.frequency = frequency;
        audioState.volume = std::max(0.0f, std::min(volume, 0.5f));
        audioState.framesRemaining = 0;
        const int32_t sampleRate = 48000;
        audioState.framesRemaining =
            static_cast<int64_t>(sampleRate) * durationMillis / 1000LL;
        if (OpenOutputLocked(sampleRate) != AAUDIO_OK) {
            StopAudioLocked();
            throw std::runtime_error("AAudio could not start tone playback");
        }
    }

    void StartPcm(std::vector<int16_t> samples, int channels, int sampleRate) {
        std::lock_guard<std::mutex> guard(audioMutex);
        StopAudioLocked();
        if (channels != 1 && channels != 2) {
            throw std::runtime_error("Only mono and stereo Ogg Vorbis are supported");
        }
        if (sampleRate < 8000 || sampleRate > 192000 || samples.empty() ||
            samples.size() % static_cast<size_t>(channels) != 0) {
            throw std::runtime_error("Decoded Ogg Vorbis stream has invalid PCM parameters");
        }
        audioState.pcm = std::move(samples);
        audioState.pcmChannels = channels;
        audioState.volume = 1.0f;
        audioState.framePosition = 0;
        audioState.framesRemaining =
            static_cast<int64_t>(audioState.pcm.size() / static_cast<size_t>(channels));
        if (OpenOutputLocked(sampleRate) != AAUDIO_OK) {
            StopAudioLocked();
            throw std::runtime_error("AAudio could not start Ogg Vorbis playback");
        }
    }
};

aaudio_data_callback_result_t AudioCallback(
    AAudioStream * /* stream */,
    void *userData,
    void *audioData,
    int32_t numFrames
) {
    auto *state = static_cast<AudioState *>(userData);
    auto *output = static_cast<float *>(audioData);
    constexpr double kTwoPi = 6.28318530717958647692;

    for (int32_t frame = 0; frame < numFrames; ++frame) {
        float left = 0.0f;
        float right = 0.0f;
        if (state->framesRemaining > 0) {
            if (!state->pcm.empty()) {
                const size_t index = static_cast<size_t>(state->framePosition) *
                                     static_cast<size_t>(state->pcmChannels);
                const float l = static_cast<float>(state->pcm[index]) / 32768.0f;
                const float r = state->pcmChannels == 1
                    ? l
                    : static_cast<float>(state->pcm[index + 1]) / 32768.0f;
                left = l * state->volume;
                right = r * state->volume;
                ++state->framePosition;
            } else {
                left = static_cast<float>(std::sin(state->phase)) * state->volume;
                right = left;
                state->phase += kTwoPi * static_cast<double>(state->frequency) / 48000.0;
                if (state->phase >= kTwoPi) state->phase = std::fmod(state->phase, kTwoPi);
            }
            --state->framesRemaining;
        }
        output[frame * 2] = left;
        output[frame * 2 + 1] = right;
    }
    return state->framesRemaining <= 0
        ? AAUDIO_CALLBACK_RESULT_STOP
        : AAUDIO_CALLBACK_RESULT_CONTINUE;
}

std::vector<int16_t> DecodeOggVorbis(
    const uint8_t *bytes,
    int byteCount,
    int *outChannels,
    int *outSampleRate
) {
    if (bytes == nullptr || byteCount <= 0 || outChannels == nullptr || outSampleRate == nullptr) {
        throw std::runtime_error("Ogg Vorbis input is empty");
    }
    int error = 0;
    stb_vorbis *decoder = stb_vorbis_open_memory(bytes, byteCount, &error, nullptr);
    if (decoder == nullptr) throw std::runtime_error("stb_vorbis rejected the Ogg Vorbis stream");

    const stb_vorbis_info info = stb_vorbis_get_info(decoder);
    if ((info.channels != 1 && info.channels != 2) ||
        info.sample_rate < 8000 || info.sample_rate > 192000) {
        stb_vorbis_close(decoder);
        throw std::runtime_error("Ogg Vorbis channel count or sample rate is unsupported");
    }

    constexpr size_t kMaxDecodedPcmBytes = 64ULL * 1024ULL * 1024ULL;
    const size_t channels = static_cast<size_t>(info.channels);
    std::vector<int16_t> output;
    std::vector<int16_t> chunk(4096U * channels);
    try {
        for (;;) {
            const int frames = stb_vorbis_get_samples_short_interleaved(
                decoder, info.channels, chunk.data(), static_cast<int>(chunk.size())
            );
            if (frames <= 0) break;
            const size_t sampleCount = static_cast<size_t>(frames) * channels;
            if (sampleCount > (kMaxDecodedPcmBytes / sizeof(int16_t)) - output.size()) {
                throw std::runtime_error("Decoded Ogg Vorbis data exceeds the 64 MiB PCM limit");
            }
            output.insert(output.end(), chunk.begin(), chunk.begin() + sampleCount);
        }
    } catch (...) {
        stb_vorbis_close(decoder);
        throw;
    }
    stb_vorbis_close(decoder);
    if (output.empty()) throw std::runtime_error("Ogg Vorbis stream contains no decoded samples");
    *outChannels = info.channels;
    *outSampleRate = static_cast<int>(info.sample_rate);
    return output;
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
        std::lock_guard<std::mutex> guard(runtime->scriptMutex);
        runtime->vm->ExecScript(
            script.c_str(),
            nullptr,
            nullptr,
            scriptName.empty() ? TJS_W("ramen://script") : scriptName.c_str(),
            0
        );
    } catch (const TJS::eTJSScriptException &failure) {
        std::string message = WideToUtf8(failure.GetMessage().AsStdString());
        const std::string trace = WideToUtf8(failure.GetTrace().AsStdString());
        if (!trace.empty()) message += "\\n" + trace;
        ThrowIllegalState(env, message.empty() ? "TJS2 script exception" : message.c_str());
    } catch (const TJS::eTJSError &failure) {
        const std::string message = WideToUtf8(failure.GetMessage().AsStdString());
        ThrowIllegalState(env, message.empty() ? "TJS2 runtime error" : message.c_str());
    } catch (const std::exception &failure) {
        ThrowIllegalState(env, failure.what());
    } catch (...) {
        ThrowIllegalState(env, "Unknown TJS2 script execution failure");
    }
}

}  // namespace

std::int64_t TVPAndroidPlatformCommand(
    const char *operation, std::int64_t windowId, std::int64_t layerId,
    tjs_int a, tjs_int b, tjs_int c, tjs_int d, tjs_int e,
    const ttstr &text, const tjs_uint8 *bytes, size_t length
) {
    if (gActiveNativeRuntime == nullptr) return 0;
    return gActiveNativeRuntime->PlatformCommand(
        operation, windowId, layerId, a, b, c, d, e, text, bytes, length
    );
}

bool TVPAndroidPlayOggBytes(const tjs_uint8 *bytes, size_t length) {
    if (gActiveNativeRuntime == nullptr || bytes == nullptr || length == 0 ||
        length > static_cast<size_t>(std::numeric_limits<int>::max())) {
        return false;
    }
    try {
        int channels = 0;
        int sampleRate = 0;
        std::vector<int16_t> pcm = DecodeOggVorbis(
            bytes, static_cast<int>(length), &channels, &sampleRate
        );
        gActiveNativeRuntime->StartPcm(std::move(pcm), channels, sampleRate);
        return true;
    } catch (...) {
        return false;
    }
}

void TVPAndroidStopWave() {
    if (gActiveNativeRuntime != nullptr) gActiveNativeRuntime->StopAudio();
}

bool TVPAndroidDrawTjsText(const ttstr &text) {
    return gActiveNativeRuntime != nullptr && gActiveNativeRuntime->DrawTjsText(text.c_str());
}

extern "C" JNIEXPORT jlong JNICALL
Java_io_github_helterfall_ramen_runtime_kirikiri_KirikiriNativeRuntime_nativeCreate(
    JNIEnv *env, jobject thiz
) {
    try {
        return reinterpret_cast<jlong>(new NativeRuntime(env, thiz));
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
Java_io_github_helterfall_ramen_runtime_kirikiri_KirikiriNativeRuntime_nativeMountXp3Provider(
    JNIEnv *env, jobject /* thiz */, jlong handle, jobject provider, jstring archiveStorageName
) {
    NativeRuntime *runtime = GetRuntime(env, handle);
    if (runtime == nullptr || runtime->vm == nullptr) return;
    if (provider == nullptr || archiveStorageName == nullptr) {
        ThrowIllegalArgument(env, "XP3 provider and archive storage name are required");
        return;
    }
    try {
        const std::wstring wideName = ToWide(env, archiveStorageName);
        if (env->ExceptionCheck()) return;
        TVPAndroidMountXp3Provider(env, provider, ttstr(wideName.c_str()));
    } catch (...) {
        ThrowIllegalState(env, "Unable to mount the Kotlin XP3 storage provider");
    }
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_helterfall_ramen_runtime_kirikiri_KirikiriNativeRuntime_nativeUnmountXp3Provider(
    JNIEnv *env, jobject /* thiz */, jlong handle
) {
    NativeRuntime *runtime = GetRuntime(env, handle);
    if (runtime == nullptr) return;
    try {
        TVPAndroidUnmountXp3Provider();
    } catch (...) {
        ThrowIllegalState(env, "Unable to unmount the XP3 storage provider");
    }
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_helterfall_ramen_runtime_kirikiri_KirikiriNativeRuntime_nativeMountGameDirectory(
    JNIEnv *env, jobject /* thiz */, jlong handle, jstring absolutePath
) {
    NativeRuntime *runtime = GetRuntime(env, handle);
    if (runtime == nullptr || runtime->vm == nullptr) return;
    if (absolutePath == nullptr) {
        ThrowIllegalArgument(env, "Game directory path must not be null");
        return;
    }
    try {
        const std::wstring widePath = ToWide(env, absolutePath);
        if (env->ExceptionCheck()) return;
        if (widePath.empty() || widePath.front() != L'/') {
            ThrowIllegalArgument(env, "Game directory path must be absolute");
            return;
        }
        TVPAndroidMountGameDirectory(ttstr(widePath.c_str()));
    } catch (...) {
        ThrowIllegalState(env, "Unable to mount the read-only game directory");
    }
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_helterfall_ramen_runtime_kirikiri_KirikiriNativeRuntime_nativeUnmountGameDirectory(
    JNIEnv *env, jobject /* thiz */, jlong handle
) {
    NativeRuntime *runtime = GetRuntime(env, handle);
    if (runtime == nullptr) return;
    try {
        TVPAndroidUnmountGameDirectory();
    } catch (...) {
        ThrowIllegalState(env, "Unable to unmount the game directory");
    }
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
Java_io_github_helterfall_ramen_runtime_kirikiri_KirikiriNativeRuntime_nativeDispatchTouch(
    JNIEnv *env, jobject /* thiz */, jlong handle, jint action,
    jfloat x, jfloat y, jint pointerId
) {
    NativeRuntime *runtime = GetRuntime(env, handle);
    if (runtime == nullptr || !std::isfinite(x) || !std::isfinite(y) ||
        pointerId < 0 || pointerId > 65535) return;
    runtime->DispatchTouch(action, static_cast<tjs_real>(x), static_cast<tjs_real>(y),
                           static_cast<tjs_uint32>(pointerId));
}

extern "C" JNIEXPORT void JNICALL
Java_io_github_helterfall_ramen_runtime_kirikiri_KirikiriNativeRuntime_nativeDispatchTouch(
    JNIEnv *env, jobject /* thiz */, jlong handle, jint action,
    jfloat x, jfloat y, jint pointerId
) {
    NativeRuntime *runtime = GetRuntime(env, handle);
    if (runtime == nullptr || !std::isfinite(x) || !std::isfinite(y) ||
        pointerId < 0 || pointerId > 65535) return;
    runtime->DispatchTouch(action, static_cast<tjs_real>(x), static_cast<tjs_real>(y),
                           static_cast<tjs_uint32>(pointerId));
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

    try {
        runtime->StartTone(
            frequency,
            durationMillis,
            std::max(0.0f, std::min(volume, 0.5f))
        );
    } catch (...) {
        ThrowIllegalState(env, "AAudio could not start tone playback");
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


extern "C" JNIEXPORT void JNICALL
Java_io_github_helterfall_ramen_runtime_kirikiri_KirikiriNativeRuntime_nativePlayOggVorbis(
    JNIEnv *env,
    jobject /* thiz */,
    jlong handle,
    jbyteArray encoded
) {
    NativeRuntime *runtime = GetRuntime(env, handle);
    if (runtime == nullptr) return;
    if (encoded == nullptr) {
        ThrowIllegalArgument(env, "Ogg Vorbis input must not be null");
        return;
    }
    const jsize length = env->GetArrayLength(encoded);
    if (length <= 0 || static_cast<size_t>(length) > 64ULL * 1024ULL * 1024ULL) {
        ThrowIllegalArgument(env, "Ogg Vorbis input exceeds the 64 MiB compressed-data limit");
        return;
    }
    std::vector<uint8_t> bytes(static_cast<size_t>(length));
    env->GetByteArrayRegion(
        encoded, 0, length, reinterpret_cast<jbyte *>(bytes.data())
    );
    if (env->ExceptionCheck()) return;

    try {
        int channels = 0;
        int sampleRate = 0;
        std::vector<int16_t> pcm = DecodeOggVorbis(
            bytes.data(), static_cast<int>(bytes.size()), &channels, &sampleRate
        );
        runtime->StartPcm(std::move(pcm), channels, sampleRate);
    } catch (...) {
        ThrowIllegalArgument(env, "Ogg Vorbis decode or playback failed");
    }
}

// SPDX-License-Identifier: BSD-3-Clause
// Android-only auxiliary adapters for optional plugins and Ogg WaveSoundBuffer.
// Window and Layer are provided by the shared KiriKiriZ WindowIntf/LayerIntf.

#include "tjsCommHead.h"

#include "AndroidTvpStubs.h"
#include "StorageIntf.h"

#include <algorithm>
#include <cwctype>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

using namespace TJS;

namespace {
constexpr tjs_uint64 kMaxWaveBytes = 64ULL * 1024ULL * 1024ULL;

tjs_error TJS_INTF_METHOD EmptyConstructor(
    tTJSVariant *, tjs_int, tTJSVariant **, iTJSDispatch2 *
) {
    return TJS_S_OK;
}

tjs_error TJS_INTF_METHOD StubMethod(
    tTJSVariant *result, tjs_int, tTJSVariant **, iTJSDispatch2 *
) {
    if (result) *result = true;
    return TJS_S_OK;
}

tjs_error TJS_INTF_METHOD StubStaticMethod(
    tTJSVariant *result, tjs_int, tTJSVariant **, iTJSDispatch2 *
) {
    if (result) *result = (tjs_int)0;
    return TJS_S_OK;
}

tjs_error TJS_INTF_METHOD WaveOpen(
    tTJSVariant *result, tjs_int numparams, tTJSVariant **param, iTJSDispatch2 *objthis
) {
    if (numparams < 1) return TJS_E_BADPARAMCOUNT;
    tTJSVariant storage(*param[0]);
    const tjs_error status = objthis->PropSet(
        TJS_MEMBERENSURE | TJS_IGNOREPROP,
        TJS_W("_ramenAudioStorage"),
        nullptr,
        &storage,
        objthis
    );
    if (TJS_FAILED(status)) return status;
    if (result) *result = true;
    return TJS_S_OK;
}

tjs_error TJS_INTF_METHOD WavePlay(
    tTJSVariant *result, tjs_int, tTJSVariant **, iTJSDispatch2 *objthis
) {
    tTJSVariant storage;
    if (TJS_FAILED(objthis->PropGet(
        TJS_MEMBERMUSTEXIST, TJS_W("_ramenAudioStorage"), nullptr, &storage, objthis
    ))) {
        if (result) *result = false;
        return TJS_S_OK;
    }

    try {
        std::unique_ptr<tTJSBinaryStream> stream(
            TVPCreateStream(ttstr(storage), TJS_BS_READ)
        );
        if (!stream) {
            if (result) *result = false;
            return TJS_S_OK;
        }
        const tjs_uint64 size = stream->GetSize();
        if (size < 4 || size > kMaxWaveBytes) {
            if (result) *result = false;
            return TJS_S_OK;
        }
        std::vector<tjs_uint8> bytes(static_cast<size_t>(size));
        stream->ReadBuffer(bytes.data(), static_cast<tjs_uint>(bytes.size()));
        const bool played = TVPAndroidPlayOggBytes(bytes.data(), bytes.size());
        if (result) *result = played;
    } catch (...) {
        if (result) *result = false;
    }
    return TJS_S_OK;
}

tjs_error TJS_INTF_METHOD WaveStop(
    tTJSVariant *result, tjs_int, tTJSVariant **, iTJSDispatch2 *
) {
    TVPAndroidStopWave();
    if (result) *result = true;
    return TJS_S_OK;
}

tjs_error TJS_INTF_METHOD PluginLink(
    tTJSVariant *result, tjs_int numparams, tTJSVariant **param, iTJSDispatch2 *
) {
    if (numparams < 1) return TJS_E_BADPARAMCOUNT;
    std::wstring requested = ttstr(*param[0]).AsStdString();
    std::transform(requested.begin(), requested.end(), requested.begin(),
        [](wchar_t ch) { return static_cast<wchar_t>(towlower(ch)); });
    const bool supported =
        requested.find(L"fstat") != std::wstring::npos ||
        requested.find(L"csvparser") != std::wstring::npos ||
        requested.find(L"wuvorbis") != std::wstring::npos ||
        requested.find(L"extrans") != std::wstring::npos;
    if (result) *result = supported;
    return TJS_S_OK;
}

class AndroidAuxiliaryTvpInstance final : public tTJSNativeInstance {};

class AndroidAuxiliaryTvpClass final : public tTJSNativeClass {
public:
    enum class Kind { Wave, Plugin };

    AndroidAuxiliaryTvpClass(const tjs_char *name, Kind kind)
        : tTJSNativeClass(ttstr(name)), name_(name), kind_(kind)
    {
        SetClassID(TJSRegisterNativeClass(name));
        iTJSDispatch2 *ctor = TJSCreateNativeClassConstructor(EmptyConstructor);
        RegisterNCM(name_.c_str(), ctor, name_.c_str(), nitMethod);

        if (kind_ == Kind::Wave) {
            RegisterNCM(TJS_W("open"), TJSCreateNativeClassMethod(WaveOpen), name_.c_str(), nitMethod);
            RegisterNCM(TJS_W("play"), TJSCreateNativeClassMethod(WavePlay), name_.c_str(), nitMethod);
            RegisterNCM(TJS_W("stop"), TJSCreateNativeClassMethod(WaveStop), name_.c_str(), nitMethod);
            RegisterMethod(TJS_W("close"));
            RegisterMethod(TJS_W("fade"));
            RegisterMethod(TJS_W("stopFade"));
            RegisterMethod(TJS_W("setVolume"));
            RegisterMethod(TJS_W("setPos"));
        } else {
            RegisterStaticMethod(TJS_W("stat"));
            RegisterStaticMethod(TJS_W("fstat"));
            RegisterStaticMethod(TJS_W("isFile"));
            RegisterStaticMethod(TJS_W("isDirectory"));
            RegisterStaticMethod(TJS_W("getSize"));
            RegisterStaticMethod(TJS_W("getFileSize"));
            RegisterStaticMethod(TJS_W("parse"));
            RegisterStaticMethod(TJS_W("parseCSV"));
            RegisterStaticMethod(TJS_W("decode"));
            RegisterStaticMethod(TJS_W("transition"));
            RegisterStaticMethod(TJS_W("trans"));
        }
    }

protected:
    iTJSNativeInstance *CreateNativeInstance() override
    {
        return new AndroidAuxiliaryTvpInstance();
    }

private:
    void RegisterMethod(const tjs_char *method)
    {
        RegisterNCM(method, TJSCreateNativeClassMethod(StubMethod), name_.c_str(), nitMethod);
    }

    void RegisterStaticMethod(const tjs_char *method)
    {
        RegisterNCM(method, TJSCreateNativeClassMethod(StubStaticMethod),
                    name_.c_str(), nitMethod, TJS_STATICMEMBER);
    }

    ttstr name_;
    Kind kind_;
};

void RegisterGlobal(TJS::tTJS *engine, const tjs_char *name,
                    AndroidAuxiliaryTvpClass::Kind kind)
{
    iTJSDispatch2 *global = engine->GetGlobalNoAddRef();
    if (global == nullptr) throw std::runtime_error("TJS global object is unavailable");
    iTJSDispatch2 *nativeClass = new AndroidAuxiliaryTvpClass(name, kind);
    tTJSVariant value(nativeClass);
    nativeClass->Release();
    if (TJS_FAILED(global->PropSet(
        TJS_MEMBERENSURE | TJS_IGNOREPROP, name, nullptr, &value, global
    ))) {
        throw std::runtime_error("Unable to register Android auxiliary TVP adapter");
    }
}

void RegisterPluginsClass(TJS::tTJS *engine)
{
    iTJSDispatch2 *global = engine->GetGlobalNoAddRef();
    if (global == nullptr) throw std::runtime_error("TJS global object is unavailable");
    auto *nativeClass = new tTJSNativeClass(TJS_W("Plugins"));
    nativeClass->SetClassID(TJSRegisterNativeClass(TJS_W("Plugins")));
    nativeClass->RegisterNCM(
        TJS_W("link"), TJSCreateNativeClassMethod(PluginLink),
        TJS_W("Plugins"), nitMethod, TJS_STATICMEMBER
    );
    tTJSVariant value(nativeClass);
    nativeClass->Release();
    if (TJS_FAILED(global->PropSet(
        TJS_MEMBERENSURE | TJS_IGNOREPROP, TJS_W("Plugins"), nullptr, &value, global
    ))) {
        throw std::runtime_error("Unable to register Plugins compatibility class");
    }
}
}

void TVPAndroidRegisterPlatformStubs(TJS::tTJS *engine)
{
    if (engine == nullptr) throw std::invalid_argument("TJS engine is null");
    RegisterGlobal(engine, TJS_W("WaveSoundBuffer"), AndroidAuxiliaryTvpClass::Kind::Wave);
    RegisterGlobal(engine, TJS_W("fstat"), AndroidAuxiliaryTvpClass::Kind::Plugin);
    RegisterGlobal(engine, TJS_W("csvParser"), AndroidAuxiliaryTvpClass::Kind::Plugin);
    RegisterGlobal(engine, TJS_W("wuvorbis"), AndroidAuxiliaryTvpClass::Kind::Plugin);
    RegisterGlobal(engine, TJS_W("extrans"), AndroidAuxiliaryTvpClass::Kind::Plugin);
    RegisterPluginsClass(engine);
}

// SPDX-License-Identifier: BSD-3-Clause
// Minimal Android TJS object adapters for the native host. Window/Layer are
// compatibility objects; actual pixel presentation is performed by the
// Surface/Canvas adapters in KirikiriTvpPlatformAdapters.kt.

#include "tjsCommHead.h"

#include "AndroidTvpStubs.h"
#include "StorageIntf.h"
#include "MsgIntf.h"

#include <algorithm>
#include <cwctype>
#include <stdexcept>
#include <memory>
#include <string>
#include <vector>

using namespace TJS;

namespace {

class AndroidTvpStubInstance final : public tTJSNativeInstance {};

tjs_error TJS_INTF_METHOD StubConstructor(
    tTJSVariant *result, tjs_int numparams, tTJSVariant **param, iTJSDispatch2 *objthis
) {
    (void)result;
    (void)numparams;
    (void)param;
    (void)objthis;
    return TJS_S_OK;
}

tjs_error TJS_INTF_METHOD StubSuccess(
    tTJSVariant *result, tjs_int numparams, tTJSVariant **param, iTJSDispatch2 *objthis
) {
    (void)numparams;
    (void)param;
    (void)objthis;
    if (result) *result = true;
    return TJS_S_OK;
}

tjs_error TJS_INTF_METHOD StubZero(
    tTJSVariant *result, tjs_int numparams, tTJSVariant **param, iTJSDispatch2 *objthis
) {
    (void)numparams;
    (void)param;
    (void)objthis;
    if (result) *result = (tjs_int)0;
    return TJS_S_OK;
}

tjs_error TJS_INTF_METHOD StubGetWidth(tTJSVariant *result, iTJSDispatch2 *objthis) {
    (void)objthis;
    if (result) *result = (tjs_int)1280;
    return TJS_S_OK;
}

tjs_error TJS_INTF_METHOD StubGetHeight(tTJSVariant *result, iTJSDispatch2 *objthis) {
    (void)objthis;
    if (result) *result = (tjs_int)720;
    return TJS_S_OK;
}

tjs_error TJS_INTF_METHOD StubSetProperty(const tTJSVariant *param, iTJSDispatch2 *objthis) {
    (void)param;
    (void)objthis;
    return TJS_S_OK;
}

tjs_error TJS_INTF_METHOD LayerDrawText(
    tTJSVariant *result, tjs_int numparams, tTJSVariant **param, iTJSDispatch2 *objthis
) {
    (void)objthis;
    // Match KiriKiriZ Layer.drawText(x, y, text, color, ...): the text is param[2].
    if (numparams < 4) return TJS_E_BADPARAMCOUNT;
    const ttstr text(*param[2]);
    const bool rendered = TVPAndroidDrawTjsText(text);
    if (result) *result = rendered;
    return TJS_S_OK;
}

tjs_error TJS_INTF_METHOD PluginLink(
    tTJSVariant *result, tjs_int numparams, tTJSVariant **param, iTJSDispatch2 *objthis
) {
    (void)objthis;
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
    tTJSVariant *result, tjs_int numparams, tTJSVariant **param, iTJSDispatch2 *objthis
) {
    (void)numparams;
    (void)param;
    tTJSVariant storage;
    if (TJS_FAILED(objthis->PropGet(
        TJS_MEMBERMUSTEXIST,
        TJS_W("_ramenAudioStorage"),
        nullptr,
        &storage,
        objthis
    ))) {
        if (result) *result = false;
        return TJS_S_OK;
    }

    try {
        const ttstr storageName(storage);
        std::unique_ptr<tTJSBinaryStream> stream(TVPCreateStream(storageName, TJS_BS_READ));
        if (!stream) {
            if (result) *result = false;
            return TJS_S_OK;
        }
        const tjs_uint64 size = stream->GetSize();
        if (size < 4 || size > 64ULL * 1024ULL * 1024ULL) {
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
    tTJSVariant *result, tjs_int numparams, tTJSVariant **param, iTJSDispatch2 *objthis
) {
    (void)numparams;
    (void)param;
    (void)objthis;
    TVPAndroidStopWave();
    if (result) *result = true;
    return TJS_S_OK;
}

class AndroidTvpStubClass : public tTJSNativeClass {
public:
    enum class Kind { Window, Layer, Wave, PluginObject };

    AndroidTvpStubClass(const tjs_char *name, Kind kind)
        : tTJSNativeClass(ttstr(name)), name_(name), kind_(kind) {
        SetClassID(TJSRegisterNativeClass(name));

        RegisterNCM(name_.c_str(), TJSCreateNativeClassConstructor(StubConstructor),
                    name_.c_str(), nitMethod);

        if (kind_ == Kind::Window) {
            RegisterMethod(TJS_W("show"));
            RegisterMethod(TJS_W("close"));
            RegisterMethod(TJS_W("update"));
            RegisterMethod(TJS_W("setCaption"));
            RegisterMethod(TJS_W("setSize"));
            RegisterMethod(TJS_W("setFullScreen"));
            RegisterMethod(TJS_W("toForeground"));
            RegisterProperty(TJS_W("width"), StubGetWidth, StubSetProperty);
            RegisterProperty(TJS_W("height"), StubGetHeight, StubSetProperty);
        } else if (kind_ == Kind::Layer) {
            RegisterMethod(TJS_W("clear"));
            RegisterMethod(TJS_W("update"));
            RegisterNCM(TJS_W("drawText"), TJSCreateNativeClassMethod(LayerDrawText),
                        name_.c_str(), nitMethod);
            RegisterMethod(TJS_W("drawImage"));
            RegisterMethod(TJS_W("fillRect"));
            RegisterMethod(TJS_W("setSize"));
            RegisterMethod(TJS_W("setPos"));
            RegisterMethod(TJS_W("setVisible"));
            RegisterMethod(TJS_W("setOpacity"));
            RegisterMethod(TJS_W("setZOrder"));
            RegisterProperty(TJS_W("width"), StubGetWidth, StubSetProperty);
            RegisterProperty(TJS_W("height"), StubGetHeight, StubSetProperty);
        } else if (kind_ == Kind::Wave) {
            RegisterNCM(TJS_W("open"), TJSCreateNativeClassMethod(WaveOpen),
                        name_.c_str(), nitMethod);
            RegisterNCM(TJS_W("play"), TJSCreateNativeClassMethod(WavePlay),
                        name_.c_str(), nitMethod);
            RegisterNCM(TJS_W("stop"), TJSCreateNativeClassMethod(WaveStop),
                        name_.c_str(), nitMethod);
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
    iTJSNativeInstance *CreateNativeInstance() override {
        return new AndroidTvpStubInstance();
    }

private:
    void RegisterMethod(const tjs_char *method) {
        RegisterNCM(method, TJSCreateNativeClassMethod(StubSuccess), name_.c_str(), nitMethod);
    }

    void RegisterStaticMethod(const tjs_char *method) {
        RegisterNCM(method, TJSCreateNativeClassMethod(StubZero), name_.c_str(),
                    nitMethod, TJS_STATICMEMBER);
    }

    void RegisterProperty(const tjs_char *property,
                         tTJSNativeClassPropertyGetCallback getter,
                         tTJSNativeClassPropertySetCallback setter) {
        RegisterNCM(property, TJSCreateNativeClassProperty(getter, setter),
                    name_.c_str(), nitProperty);
    }

    ttstr name_;
    Kind kind_;
};

void RegisterGlobal(TJS::tTJS *engine, const tjs_char *name, AndroidTvpStubClass::Kind kind) {
    iTJSDispatch2 *global = engine->GetGlobalNoAddRef();
    if (global == nullptr) throw std::runtime_error("TJS global object is unavailable");
    iTJSDispatch2 *nativeClass = new AndroidTvpStubClass(name, kind);
    tTJSVariant value(nativeClass);
    nativeClass->Release();
    const tjs_error status = global->PropSet(
        TJS_MEMBERENSURE | TJS_IGNOREPROP, name, nullptr, &value, global
    );
    if (TJS_FAILED(status)) throw std::runtime_error("Unable to register Android TVP adapter");
}

void RegisterPluginsClass(TJS::tTJS *engine) {
    iTJSDispatch2 *global = engine->GetGlobalNoAddRef();
    if (global == nullptr) throw std::runtime_error("TJS global object is unavailable");
    auto *nativeClass = new tTJSNativeClass(TJS_W("Plugins"));
    nativeClass->SetClassID(TJSRegisterNativeClass(TJS_W("Plugins")));
    nativeClass->RegisterNCM(
        TJS_W("link"),
        TJSCreateNativeClassMethod(PluginLink),
        TJS_W("Plugins"),
        nitMethod,
        TJS_STATICMEMBER
    );
    tTJSVariant value(nativeClass);
    nativeClass->Release();
    const tjs_error status = global->PropSet(
        TJS_MEMBERENSURE | TJS_IGNOREPROP, TJS_W("Plugins"), nullptr, &value, global
    );
    if (TJS_FAILED(status)) throw std::runtime_error("Unable to register Plugins compatibility class");
}

} // namespace

void TVPAndroidRegisterPlatformStubs(TJS::tTJS *engine) {
    if (engine == nullptr) throw std::invalid_argument("TJS engine is null");
    RegisterGlobal(engine, TJS_W("Window"), AndroidTvpStubClass::Kind::Window);
    RegisterGlobal(engine, TJS_W("Layer"), AndroidTvpStubClass::Kind::Layer);
    RegisterGlobal(engine, TJS_W("WaveSoundBuffer"), AndroidTvpStubClass::Kind::Wave);
    RegisterGlobal(engine, TJS_W("fstat"), AndroidTvpStubClass::Kind::PluginObject);
    RegisterGlobal(engine, TJS_W("csvParser"), AndroidTvpStubClass::Kind::PluginObject);
    RegisterGlobal(engine, TJS_W("wuvorbis"), AndroidTvpStubClass::Kind::PluginObject);
    RegisterGlobal(engine, TJS_W("extrans"), AndroidTvpStubClass::Kind::PluginObject);
    RegisterPluginsClass(engine);
}

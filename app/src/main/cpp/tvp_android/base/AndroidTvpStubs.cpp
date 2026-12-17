// SPDX-License-Identifier: BSD-3-Clause
// Android TJS Window/Layer bridge backed by the Kotlin Surface/Canvas host.
// This is not the upstream TVP LayerManager/DrawDevice implementation.

#include "tjsCommHead.h"
#include "AndroidTvpStubs.h"
#include "StorageIntf.h"
#include "MsgIntf.h"

#include <algorithm>
#include <cwctype>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

using namespace TJS;
extern TJS::tTJS *TVPGetScriptEngine();

namespace {
constexpr tjs_uint64 kMaxLayerImageBytes = 64ULL * 1024ULL * 1024ULL;
class AndroidTvpStubInstance final : public tTJSNativeInstance {};

tjs_error TJS_INTF_METHOD StubConstructor(tTJSVariant *, tjs_int, tTJSVariant **, iTJSDispatch2 *) {
    return TJS_S_OK;
}
tjs_error TJS_INTF_METHOD StubSuccess(tTJSVariant *result, tjs_int, tTJSVariant **, iTJSDispatch2 *) {
    if (result) *result = true;
    return TJS_S_OK;
}
tjs_error TJS_INTF_METHOD StubZero(tTJSVariant *result, tjs_int, tTJSVariant **, iTJSDispatch2 *) {
    if (result) *result = (tjs_int)0;
    return TJS_S_OK;
}
tjs_error TJS_INTF_METHOD StubSetProperty(const tTJSVariant *, iTJSDispatch2 *) {
    return TJS_S_OK;
}

bool ReadHandle(iTJSDispatch2 *object, const tjs_char *property, std::int64_t *handle) {
    if (!object || !handle) return false;
    tTJSVariant value;
    if (TJS_FAILED(object->PropGet(TJS_MEMBERMUSTEXIST, property, nullptr, &value, object))) return false;
    *handle = static_cast<tjs_int64>(value);
    return true;
}
void StoreHandle(iTJSDispatch2 *object, const tjs_char *property, std::int64_t handle) {
    if (!object) return;
    tTJSVariant value(static_cast<tjs_int64>(handle));
    object->PropSet(TJS_MEMBERENSURE | TJS_IGNOREPROP, property, nullptr, &value, object);
}
std::int64_t ReadActiveWindow() {
    TJS::tTJS *engine = TVPGetScriptEngine();
    if (!engine) return 0;
    iTJSDispatch2 *global = engine->GetGlobalNoAddRef();
    if (!global) return 0;
    tTJSVariant value;
    if (TJS_FAILED(global->PropGet(TJS_MEMBERMUSTEXIST, TJS_W("__ramenActiveWindow"), nullptr, &value, global))) return 0;
    std::int64_t id = 0;
    ReadHandle(value.AsObjectNoAddRef(), TJS_W("_ramenWindowId"), &id);
    return id;
}
void SetActiveWindow(iTJSDispatch2 *window) {
    TJS::tTJS *engine = TVPGetScriptEngine();
    if (!engine || !window) return;
    iTJSDispatch2 *global = engine->GetGlobalNoAddRef();
    if (!global) return;
    tTJSVariant value(window, window);
    global->PropSet(TJS_MEMBERENSURE | TJS_IGNOREPROP, TJS_W("__ramenActiveWindow"), nullptr, &value, global);
}
std::int64_t WindowId(iTJSDispatch2 *object) {
    std::int64_t id = 0;
    return ReadHandle(object, TJS_W("_ramenWindowId"), &id) ? id : ReadActiveWindow();
}
std::int64_t LayerId(iTJSDispatch2 *object) {
    std::int64_t id = 0;
    ReadHandle(object, TJS_W("_ramenLayerId"), &id);
    return id;
}
std::int64_t Call(const char *op, std::int64_t wid=0, std::int64_t lid=0,
                  tjs_int a=0, tjs_int b=0, tjs_int c=0, tjs_int d=0, tjs_int e=0,
                  const ttstr &text=ttstr(), const tjs_uint8 *bytes=nullptr, std::size_t size=0) {
    return TVPAndroidPlatformCommand(op, wid, lid, a, b, c, d, e, text, bytes, size);
}

tjs_error TJS_INTF_METHOD WindowConstructor(tTJSVariant *, tjs_int n, tTJSVariant **p, iTJSDispatch2 *obj) {
    if (!obj) return TJS_E_NATIVECLASSCRASH;
    tjs_int w = n > 0 ? static_cast<tjs_int>(*p[0]) : 1280;
    tjs_int h = n > 1 ? static_cast<tjs_int>(*p[1]) : 720;
    w = std::max<tjs_int>(1, std::min<tjs_int>(8192, w));
    h = std::max<tjs_int>(1, std::min<tjs_int>(8192, h));
    StoreHandle(obj, TJS_W("_ramenWindowId"), Call("create-window", 0, 0, w, h));
    SetActiveWindow(obj);
    return TJS_S_OK;
}
tjs_error TJS_INTF_METHOD LayerConstructor(tTJSVariant *, tjs_int n, tTJSVariant **p, iTJSDispatch2 *obj) {
    if (!obj) return TJS_E_NATIVECLASSCRASH;
    std::int64_t wid = 0;
    if (n > 0 && p[0]->Type() == tvtObject) ReadHandle(p[0]->AsObjectNoAddRef(), TJS_W("_ramenWindowId"), &wid);
    if (wid == 0) wid = ReadActiveWindow();
    StoreHandle(obj, TJS_W("_ramenWindowId"), wid);
    StoreHandle(obj, TJS_W("_ramenLayerId"), Call("create-layer", wid));
    return TJS_S_OK;
}

tjs_error TJS_INTF_METHOD WindowPresent(tTJSVariant *r, tjs_int, tTJSVariant **, iTJSDispatch2 *obj) {
    const bool ok = Call("present-window", WindowId(obj)) != 0;
    if (r) *r = ok;
    return TJS_S_OK;
}
tjs_error TJS_INTF_METHOD WindowClose(tTJSVariant *r, tjs_int, tTJSVariant **, iTJSDispatch2 *obj) {
    Call("destroy-window", WindowId(obj));
    StoreHandle(obj, TJS_W("_ramenWindowId"), 0);
    if (r) *r = true;
    return TJS_S_OK;
}
tjs_error TJS_INTF_METHOD WindowResize(tTJSVariant *r, tjs_int n, tTJSVariant **p, iTJSDispatch2 *obj) {
    if (n < 2) return TJS_E_BADPARAMCOUNT;
    const tjs_int w = static_cast<tjs_int>(*p[0]), h = static_cast<tjs_int>(*p[1]);
    if (w < 1 || h < 1 || w > 8192 || h > 8192) return TJS_E_INVALIDPARAM;
    Call("resize-window", WindowId(obj), 0, w, h);
    if (r) *r = true;
    return TJS_S_OK;
}
tjs_error TJS_INTF_METHOD WindowWidth(tTJSVariant *r, iTJSDispatch2 *obj) {
    auto v = Call("window-width", WindowId(obj));
    if (r) *r = static_cast<tjs_int>(v > 0 ? v : 1280);
    return TJS_S_OK;
}
tjs_error TJS_INTF_METHOD WindowHeight(tTJSVariant *r, iTJSDispatch2 *obj) {
    auto v = Call("window-height", WindowId(obj));
    if (r) *r = static_cast<tjs_int>(v > 0 ? v : 720);
    return TJS_S_OK;
}

tjs_error TJS_INTF_METHOD LayerClear(tTJSVariant *r, tjs_int n, tTJSVariant **p, iTJSDispatch2 *obj) {
    tjs_int color = n > 0 ? static_cast<tjs_int>(*p[0]) : 0;
    if (r) *r = (Call("clear-layer", WindowId(obj), LayerId(obj), color) != 0);
    return TJS_S_OK;
}
tjs_error TJS_INTF_METHOD LayerUpdate(tTJSVariant *r, tjs_int, tTJSVariant **, iTJSDispatch2 *obj) {
    if (r) *r = (Call("present-window", WindowId(obj)) != 0);
    return TJS_S_OK;
}
tjs_error TJS_INTF_METHOD LayerDrawText(tTJSVariant *r, tjs_int n, tTJSVariant **p, iTJSDispatch2 *obj) {
    if (n < 4) return TJS_E_BADPARAMCOUNT;
    const ttstr text(*p[2]);
    const tjs_int x = static_cast<tjs_int>(*p[0]);
    const tjs_int y = static_cast<tjs_int>(*p[1]);
    const tjs_int color = static_cast<tjs_int>(*p[3]);
    const tjs_int size = n > 4 ? std::max<tjs_int>(1, std::min<tjs_int>(512, static_cast<tjs_int>(*p[4]))) : 28;
    if (r) *r = (Call("draw-text", WindowId(obj), LayerId(obj), x, y, color, size, 0, text) != 0);
    return TJS_S_OK;
}
tjs_error TJS_INTF_METHOD LayerFillRect(tTJSVariant *r, tjs_int n, tTJSVariant **p, iTJSDispatch2 *obj) {
    if (n < 5) return TJS_E_BADPARAMCOUNT;
    const tjs_int x = static_cast<tjs_int>(*p[0]), y = static_cast<tjs_int>(*p[1]);
    const tjs_int w = static_cast<tjs_int>(*p[2]), h = static_cast<tjs_int>(*p[3]);
    const tjs_int color = static_cast<tjs_int>(*p[4]);
    if (r) *r = (Call("fill-rect", WindowId(obj), LayerId(obj), x, y, w, h, color) != 0);
    return TJS_S_OK;
}
bool ReadImage(const ttstr &name, std::vector<tjs_uint8> *bytes) {
    if (!bytes) return false;
    std::unique_ptr<tTJSBinaryStream> stream(TVPCreateStream(name, TJS_BS_READ));
    if (!stream) return false;
    const tjs_uint64 size = stream->GetSize();
    if (size < 4 || size > kMaxLayerImageBytes) return false;
    bytes->resize(static_cast<size_t>(size));
    stream->ReadBuffer(bytes->data(), static_cast<tjs_uint>(bytes->size()));
    return true;
}
tjs_error TJS_INTF_METHOD LayerLoadImages(tTJSVariant *r, tjs_int n, tTJSVariant **p, iTJSDispatch2 *obj) {
    if (n < 1) return TJS_E_BADPARAMCOUNT;
    try {
        const ttstr name(*p[0]);
        std::vector<tjs_uint8> bytes;
        const bool ok = ReadImage(name, &bytes) &&
            Call("load-image", WindowId(obj), LayerId(obj), 0, 0, 0, 0, 0, name, bytes.data(), bytes.size()) != 0;
        if (r) *r = ok;
    } catch (...) { if (r) *r = false; }
    return TJS_S_OK;
}
tjs_error TJS_INTF_METHOD LayerDrawImage(tTJSVariant *r, tjs_int n, tTJSVariant **p, iTJSDispatch2 *obj) {
    if (n < 3) return TJS_E_BADPARAMCOUNT;
    try {
        const tjs_int x = static_cast<tjs_int>(*p[0]), y = static_cast<tjs_int>(*p[1]);
        const ttstr name(*p[2]);
        std::vector<tjs_uint8> bytes;
        const bool ok = ReadImage(name, &bytes) &&
            Call("load-image", WindowId(obj), LayerId(obj), x, y, 0, 0, 0, name, bytes.data(), bytes.size()) != 0;
        if (r) *r = ok;
    } catch (...) { if (r) *r = false; }
    return TJS_S_OK;
}
tjs_error TJS_INTF_METHOD LayerSetPos(tTJSVariant *r, tjs_int n, tTJSVariant **p, iTJSDispatch2 *obj) {
    if (n < 2) return TJS_E_BADPARAMCOUNT;
    Call("set-position", WindowId(obj), LayerId(obj), static_cast<tjs_int>(*p[0]), static_cast<tjs_int>(*p[1]));
    if (r) *r = true;
    return TJS_S_OK;
}
tjs_error TJS_INTF_METHOD LayerSetVisible(tTJSVariant *r, tjs_int n, tTJSVariant **p, iTJSDispatch2 *obj) {
    if (n < 1) return TJS_E_BADPARAMCOUNT;
    Call("set-visible", WindowId(obj), LayerId(obj), static_cast<tjs_int>(*p[0]) != 0 ? 1 : 0);
    if (r) *r = true;
    return TJS_S_OK;
}
tjs_error TJS_INTF_METHOD LayerSetOpacity(tTJSVariant *r, tjs_int n, tTJSVariant **p, iTJSDispatch2 *obj) {
    if (n < 1) return TJS_E_BADPARAMCOUNT;
    const tjs_int opacity = std::max<tjs_int>(0, std::min<tjs_int>(255, static_cast<tjs_int>(*p[0])));
    Call("set-opacity", WindowId(obj), LayerId(obj), opacity);
    if (r) *r = true;
    return TJS_S_OK;
}
tjs_error TJS_INTF_METHOD LayerSetZOrder(tTJSVariant *r, tjs_int n, tTJSVariant **p, iTJSDispatch2 *obj) {
    if (n < 1) return TJS_E_BADPARAMCOUNT;
    Call("set-z-order", WindowId(obj), LayerId(obj), static_cast<tjs_int>(*p[0]));
    if (r) *r = true;
    return TJS_S_OK;
}
tjs_error TJS_INTF_METHOD LayerSetSize(tTJSVariant *r, tjs_int n, tTJSVariant **p, iTJSDispatch2 *obj) {
    if (n < 2) return TJS_E_BADPARAMCOUNT;
    const tjs_int w = static_cast<tjs_int>(*p[0]), h = static_cast<tjs_int>(*p[1]);
    if (w < 1 || h < 1 || w > 8192 || h > 8192) return TJS_E_INVALIDPARAM;
    Call("resize-layer", WindowId(obj), LayerId(obj), w, h);
    if (r) *r = true;
    return TJS_S_OK;
}
tjs_error TJS_INTF_METHOD LayerWidth(tTJSVariant *r, iTJSDispatch2 *obj) {
    auto v = Call("layer-width", WindowId(obj), LayerId(obj));
    if (r) *r = static_cast<tjs_int>(v > 0 ? v : 0);
    return TJS_S_OK;
}
tjs_error TJS_INTF_METHOD LayerHeight(tTJSVariant *r, iTJSDispatch2 *obj) {
    auto v = Call("layer-height", WindowId(obj), LayerId(obj));
    if (r) *r = static_cast<tjs_int>(v > 0 ? v : 0);
    return TJS_S_OK;
}

tjs_error TJS_INTF_METHOD PluginLink(tTJSVariant *r, tjs_int n, tTJSVariant **p, iTJSDispatch2 *) {
    if (n < 1) return TJS_E_BADPARAMCOUNT;
    std::wstring requested = ttstr(*p[0]).AsStdString();
    std::transform(requested.begin(), requested.end(), requested.begin(),
        [](wchar_t ch) { return static_cast<wchar_t>(towlower(ch)); });
    const bool supported = requested.find(L"fstat") != std::wstring::npos ||
        requested.find(L"csvparser") != std::wstring::npos ||
        requested.find(L"wuvorbis") != std::wstring::npos ||
        requested.find(L"extrans") != std::wstring::npos;
    if (r) *r = supported;
    return TJS_S_OK;
}
tjs_error TJS_INTF_METHOD WaveOpen(tTJSVariant *r, tjs_int n, tTJSVariant **p, iTJSDispatch2 *obj) {
    if (n < 1) return TJS_E_BADPARAMCOUNT;
    tTJSVariant storage(*p[0]);
    const tjs_error status = obj->PropSet(TJS_MEMBERENSURE | TJS_IGNOREPROP,
        TJS_W("_ramenAudioStorage"), nullptr, &storage, obj);
    if (TJS_FAILED(status)) return status;
    if (r) *r = true;
    return TJS_S_OK;
}
tjs_error TJS_INTF_METHOD WavePlay(tTJSVariant *r, tjs_int, tTJSVariant **, iTJSDispatch2 *obj) {
    tTJSVariant storage;
    if (TJS_FAILED(obj->PropGet(TJS_MEMBERMUSTEXIST, TJS_W("_ramenAudioStorage"), nullptr, &storage, obj))) {
        if (r) *r = false;
        return TJS_S_OK;
    }
    try {
        std::unique_ptr<tTJSBinaryStream> stream(TVPCreateStream(ttstr(storage), TJS_BS_READ));
        if (!stream) { if (r) *r = false; return TJS_S_OK; }
        const tjs_uint64 size = stream->GetSize();
        if (size < 4 || size > kMaxLayerImageBytes) { if (r) *r = false; return TJS_S_OK; }
        std::vector<tjs_uint8> bytes(static_cast<size_t>(size));
        stream->ReadBuffer(bytes.data(), static_cast<tjs_uint>(bytes.size()));
        if (r) *r = TVPAndroidPlayOggBytes(bytes.data(), bytes.size());
    } catch (...) { if (r) *r = false; }
    return TJS_S_OK;
}
tjs_error TJS_INTF_METHOD WaveStop(tTJSVariant *r, tjs_int, tTJSVariant **, iTJSDispatch2 *) {
    TVPAndroidStopWave();
    if (r) *r = true;
    return TJS_S_OK;
}

class AndroidTvpStubClass : public tTJSNativeClass {
public:
    enum class Kind { Window, Layer, Wave, PluginObject };
    AndroidTvpStubClass(const tjs_char *name, Kind kind)
        : tTJSNativeClass(ttstr(name)), name_(name), kind_(kind) {
        SetClassID(TJSRegisterNativeClass(name));
        iTJSDispatch2 *ctor = nullptr;
        if (kind_ == Kind::Window) ctor = TJSCreateNativeClassConstructor(WindowConstructor);
        else if (kind_ == Kind::Layer) ctor = TJSCreateNativeClassConstructor(LayerConstructor);
        else ctor = TJSCreateNativeClassConstructor(StubConstructor);
        RegisterNCM(name_.c_str(), ctor, name_.c_str(), nitMethod);

        if (kind_ == Kind::Window) {
            RegisterNCM(TJS_W("show"), TJSCreateNativeClassMethod(WindowPresent), name_.c_str(), nitMethod);
            RegisterNCM(TJS_W("close"), TJSCreateNativeClassMethod(WindowClose), name_.c_str(), nitMethod);
            RegisterNCM(TJS_W("update"), TJSCreateNativeClassMethod(WindowPresent), name_.c_str(), nitMethod);
            RegisterNCM(TJS_W("setSize"), TJSCreateNativeClassMethod(WindowResize), name_.c_str(), nitMethod);
            RegisterMethod(TJS_W("setCaption"));
            RegisterMethod(TJS_W("setFullScreen"));
            RegisterMethod(TJS_W("toForeground"));
            RegisterProperty(TJS_W("width"), WindowWidth, StubSetProperty);
            RegisterProperty(TJS_W("height"), WindowHeight, StubSetProperty);
        } else if (kind_ == Kind::Layer) {
            RegisterNCM(TJS_W("clear"), TJSCreateNativeClassMethod(LayerClear), name_.c_str(), nitMethod);
            RegisterNCM(TJS_W("update"), TJSCreateNativeClassMethod(LayerUpdate), name_.c_str(), nitMethod);
            RegisterNCM(TJS_W("drawText"), TJSCreateNativeClassMethod(LayerDrawText), name_.c_str(), nitMethod);
            RegisterNCM(TJS_W("drawImage"), TJSCreateNativeClassMethod(LayerDrawImage), name_.c_str(), nitMethod);
            RegisterNCM(TJS_W("loadImages"), TJSCreateNativeClassMethod(LayerLoadImages), name_.c_str(), nitMethod);
            RegisterNCM(TJS_W("fillRect"), TJSCreateNativeClassMethod(LayerFillRect), name_.c_str(), nitMethod);
            RegisterNCM(TJS_W("setSize"), TJSCreateNativeClassMethod(LayerSetSize), name_.c_str(), nitMethod);
            RegisterNCM(TJS_W("setPos"), TJSCreateNativeClassMethod(LayerSetPos), name_.c_str(), nitMethod);
            RegisterNCM(TJS_W("setVisible"), TJSCreateNativeClassMethod(LayerSetVisible), name_.c_str(), nitMethod);
            RegisterNCM(TJS_W("setOpacity"), TJSCreateNativeClassMethod(LayerSetOpacity), name_.c_str(), nitMethod);
            RegisterNCM(TJS_W("setZOrder"), TJSCreateNativeClassMethod(LayerSetZOrder), name_.c_str(), nitMethod);
            RegisterProperty(TJS_W("width"), LayerWidth, StubSetProperty);
            RegisterProperty(TJS_W("height"), LayerHeight, StubSetProperty);
        } else if (kind_ == Kind::Wave) {
            RegisterNCM(TJS_W("open"), TJSCreateNativeClassMethod(WaveOpen), name_.c_str(), nitMethod);
            RegisterNCM(TJS_W("play"), TJSCreateNativeClassMethod(WavePlay), name_.c_str(), nitMethod);
            RegisterNCM(TJS_W("stop"), TJSCreateNativeClassMethod(WaveStop), name_.c_str(), nitMethod);
            RegisterMethod(TJS_W("close"));
            RegisterMethod(TJS_W("fade"));
            RegisterMethod(TJS_W("stopFade"));
            RegisterMethod(TJS_W("setVolume"));
            RegisterMethod(TJS_W("setPos"));
        } else {
            for (const tjs_char *name : {TJS_W("stat"), TJS_W("fstat"), TJS_W("isFile"),
                 TJS_W("isDirectory"), TJS_W("getSize"), TJS_W("getFileSize"), TJS_W("parse"),
                 TJS_W("parseCSV"), TJS_W("decode"), TJS_W("transition"), TJS_W("trans")})
                RegisterStaticMethod(name);
        }
    }
protected:
    iTJSNativeInstance *CreateNativeInstance() override { return new AndroidTvpStubInstance(); }
private:
    void RegisterMethod(const tjs_char *name) {
        RegisterNCM(name, TJSCreateNativeClassMethod(StubSuccess), name_.c_str(), nitMethod);
    }
    void RegisterStaticMethod(const tjs_char *name) {
        RegisterNCM(name, TJSCreateNativeClassMethod(StubZero), name_.c_str(), nitMethod, TJS_STATICMEMBER);
    }
    void RegisterProperty(const tjs_char *name, tTJSNativeClassPropertyGetCallback getter,
                          tTJSNativeClassPropertySetCallback setter) {
        RegisterNCM(name, TJSCreateNativeClassProperty(getter, setter), name_.c_str(), nitProperty);
    }
    ttstr name_;
    Kind kind_;
};

void RegisterGlobal(TJS::tTJS *engine, const tjs_char *name, AndroidTvpStubClass::Kind kind) {
    iTJSDispatch2 *global = engine->GetGlobalNoAddRef();
    if (!global) throw std::runtime_error("TJS global object is unavailable");
    iTJSDispatch2 *klass = new AndroidTvpStubClass(name, kind);
    tTJSVariant value(klass);
    klass->Release();
    if (TJS_FAILED(global->PropSet(TJS_MEMBERENSURE | TJS_IGNOREPROP, name, nullptr, &value, global)))
        throw std::runtime_error("Unable to register Android TVP adapter");
}
void RegisterPluginsClass(TJS::tTJS *engine) {
    iTJSDispatch2 *global = engine->GetGlobalNoAddRef();
    if (!global) throw std::runtime_error("TJS global object is unavailable");
    auto *klass = new tTJSNativeClass(TJS_W("Plugins"));
    klass->SetClassID(TJSRegisterNativeClass(TJS_W("Plugins")));
    klass->RegisterNCM(TJS_W("link"), TJSCreateNativeClassMethod(PluginLink),
                       TJS_W("Plugins"), nitMethod, TJS_STATICMEMBER);
    tTJSVariant value(klass);
    klass->Release();
    if (TJS_FAILED(global->PropSet(TJS_MEMBERENSURE | TJS_IGNOREPROP,
                                   TJS_W("Plugins"), nullptr, &value, global)))
        throw std::runtime_error("Unable to register Plugins compatibility class");
}
} // namespace

void TVPAndroidRegisterPlatformStubs(TJS::tTJS *engine) {
    if (!engine) throw std::invalid_argument("TJS engine is null");
    RegisterGlobal(engine, TJS_W("Window"), AndroidTvpStubClass::Kind::Window);
    RegisterGlobal(engine, TJS_W("Layer"), AndroidTvpStubClass::Kind::Layer);
    RegisterGlobal(engine, TJS_W("WaveSoundBuffer"), AndroidTvpStubClass::Kind::Wave);
    RegisterGlobal(engine, TJS_W("fstat"), AndroidTvpStubClass::Kind::PluginObject);
    RegisterGlobal(engine, TJS_W("csvParser"), AndroidTvpStubClass::Kind::PluginObject);
    RegisterGlobal(engine, TJS_W("wuvorbis"), AndroidTvpStubClass::Kind::PluginObject);
    RegisterGlobal(engine, TJS_W("extrans"), AndroidTvpStubClass::Kind::PluginObject);
    RegisterPluginsClass(engine);
}

void TVPAndroidDispatchTouch(tjs_int action, tjs_real x, tjs_real y, tjs_uint32 pointerId) {
    TJS::tTJS *engine = TVPGetScriptEngine();
    if (!engine) return;
    iTJSDispatch2 *global = engine->GetGlobalNoAddRef();
    if (!global) return;
    tTJSVariant active;
    if (TJS_FAILED(global->PropGet(TJS_MEMBERMUSTEXIST, TJS_W("__ramenActiveWindow"),
                                   nullptr, &active, global))) return;
    iTJSDispatch2 *window = active.AsObjectNoAddRef();
    if (!window) return;
    const tjs_char *method = nullptr;
    if (action == 0 || action == 5) method = TJS_W("onTouchDown");
    else if (action == 1 || action == 3 || action == 6) method = TJS_W("onTouchUp");
    else if (action == 2) method = TJS_W("onTouchMove");
    if (!method) return;
    tTJSVariant args[5] = {
        tTJSVariant(x), tTJSVariant(y), tTJSVariant(static_cast<tjs_real>(1.0)),
        tTJSVariant(static_cast<tjs_real>(1.0)), tTJSVariant(static_cast<tjs_int>(pointerId))
    };
    tTJSVariant *params[5] = {&args[0], &args[1], &args[2], &args[3], &args[4]};
    window->FuncCall(0, method, nullptr, nullptr, 5, params, window);
}

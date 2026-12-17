// SPDX-License-Identifier: BSD-3-Clause
// Android host services required by the shared KiriKiriZ SystemIntf.

#include "tjsCommHead.h"
#include "tjsError.h"

#include "SystemIntf.h"
#include "AndroidTvpStubs.h"
#include "StorageIntf.h"
#include "ScriptMgnIntf.h"
#include "TickCount.h"
#include "SystemImpl.h"
#include "SysInitImpl.h"
#include "EventIntf.h"
#include "GraphicsLoaderIntf.h"
#include "WindowIntf.h"
#include "LayerIntf.h"
#include "Random.h"
#include "ScriptMgnIntf.h"
#include "MsgIntf.h"

#include <atomic>
#include <chrono>
#include <algorithm>
#include <vector>
#include <mutex>
#include <random>
#include <stdexcept>
#include <cstdlib>
#include <functional>

// Keep the Android System services independent of LayerIntf.h and its Win32-era
// drawing headers; SystemIntf only needs the standalone color helper signature.
extern tjs_uint32 TVPToActualColor(tjs_uint32 color);

const tjs_char *TVPInternalError = TJS_W("KiriKiri internal error");
const tjs_char *TVPCannotCreateInstance = TJS_W("This TVP class cannot be instantiated");
const tjs_char *TVPErrorInRetrievingSystemOnActivateOnDeactivate =
    TJS_W("Could not retrieve System activation handler");
const tjs_char *TVPCannotFindStorage = TJS_W("Storage was not found");
const tjs_char *TVPCannotGetLocalName = TJS_W("Storage has no local filesystem path");
const tjs_char *TVPCannotOpenStorage = TJS_W("Storage could not be opened");
const tjs_char *TVPCannotWriteToArchive = TJS_W("Cannot write into a read-only archive");
const tjs_char *TVPFilenameContainsSharpWarn = TJS_W("Storage name contains a legacy archive delimiter");
const tjs_char *TVPInfoRebuildingAutoPath = TJS_W("Rebuilding storage search paths");
const tjs_char *TVPInvalidPathName = TJS_W("Invalid storage path");
const tjs_char *TVPMediaNameHadAlreadyBeenRegistered = TJS_W("Storage media name is already registered");
const tjs_char *TVPMediaNameIsNotRegistered = TJS_W("Storage media name is not registered");
const tjs_char *TVPMissingPathDelimiterAtLast = TJS_W("Storage directory path must end with a delimiter");
const tjs_char *TVPStorageInArchiveNotFound = TJS_W("Storage entry was not found in the archive");
const tjs_char *TVPTjsCharMustBeTwoOrFour = TJS_W("Unsupported TJS character width");
const tjs_char *TVPUnsupportedMediaName = TJS_W("Unsupported storage media");

bool TVPTerminated = false;
bool TVPTerminateOnWindowClose = true;
bool TVPTerminateOnNoWindowStartup = false;
int TVPTerminateCode = 0;
bool TVPSystemUninitCalled = false;
tjs_int TVPDrawThreadNum = 1;

namespace {
struct AndroidAtExitHandler {
    tjs_int priority;
    void (*handler)();
};

std::mutex g_atExitMutex;
std::vector<AndroidAtExitHandler> g_atExitHandlers;
std::once_flag g_atExitRegistration;

void RunAndroidAtExitHandlers()
{
    std::vector<AndroidAtExitHandler> handlers;
    {
        std::lock_guard<std::mutex> guard(g_atExitMutex);
        handlers.swap(g_atExitHandlers);
    }
    std::stable_sort(handlers.begin(), handlers.end(),
        [](const AndroidAtExitHandler &a, const AndroidAtExitHandler &b) {
            return a.priority < b.priority;
        });
    for (const auto &entry : handlers) {
        if (entry.handler == nullptr) continue;
        try { entry.handler(); } catch (...) { /* process shutdown must continue */ }
    }
}

std::atomic<bool> g_systemEventsDisabled{false};
std::atomic<tjs_uint64> g_graphicCacheLimit{0};
std::mutex g_scriptEngineMutex;
TJS::tTJS *g_scriptEngine = nullptr;
}

void TVPAndroidRegisterSystem(TJS::tTJS *engine)
{
    if (engine == nullptr) throw std::invalid_argument("TJS2 engine is null");

    iTJSDispatch2 *global = engine->GetGlobalNoAddRef();
    if (global == nullptr) throw std::runtime_error("TJS2 global object is unavailable");

    auto registerClass = [global](const tjs_char *name, iTJSDispatch2 *nativeClass) {
        if (nativeClass == nullptr) throw std::runtime_error("Could not create a TVP native class");
        tTJSVariant value(nativeClass);
        nativeClass->Release();
        const tjs_error result = global->PropSet(
            TJS_MEMBERENSURE | TJS_IGNOREPROP,
            name,
            nullptr,
            &value,
            global
        );
        if (TJS_FAILED(result)) throw std::runtime_error("Could not register a TVP native class");
    };

    registerClass(TJS_W("System"), TVPCreateNativeClass_System());
    registerClass(TJS_W("Storages"), TVPCreateNativeClass_Storages());
    registerClass(TJS_W("Scripts"), TVPCreateNativeClass_Scripts());
    // Native Window/Layer are the shared KiriKiriZ classes; only their
    // platform leaf implementations are Android-owned.
    registerClass(TJS_W("Window"), TVPCreateNativeClass_Window());
    registerClass(TJS_W("Layer"), TVPCreateNativeClass_Layer());
    TVPAndroidRegisterPlatformStubs(engine);

    std::lock_guard<std::mutex> guard(g_scriptEngineMutex);
    g_scriptEngine = engine;
}

void TVPAndroidUnregisterSystem(TJS::tTJS *engine)
{
    std::lock_guard<std::mutex> guard(g_scriptEngineMutex);
    if (g_scriptEngine == engine) g_scriptEngine = nullptr;
}

TJS::tTJS *TVPGetScriptEngine()
{
    std::lock_guard<std::mutex> guard(g_scriptEngineMutex);
    return g_scriptEngine;
}

namespace {
thread_local bool gAndroidEventPumpActive = false;
thread_local bool gAndroidEventPumpPending = false;
}

void TVPInvokeEvents()
{
    if (gAndroidEventPumpActive) {
        gAndroidEventPumpPending = true;
        return;
    }
    gAndroidEventPumpActive = true;
    unsigned int passes = 0;
    do {
        gAndroidEventPumpPending = false;
        TVPDeliverAllEvents();
        ++passes;
    } while (gAndroidEventPumpPending && passes < 8);
    gAndroidEventPumpActive = false;
}

void TVPEventReceived()
{
    // The Android host pumps events synchronously at input/script boundaries.
}

void TVPCallDeliverAllEventsOnIdle()
{
    // There is no desktop idle callback; the bounded synchronous pump above
    // retries events posted while another event was being delivered.
    gAndroidEventPumpPending = true;
}

void TVPBreathe()
{
    // No nested UI event delivery is allowed while the VM is executing.
}

bool TVPGetBreathing()
{
    return false;
}

void TVPAddAtExitHandler(tjs_int priority, void (*handler)())
{
    if (handler == nullptr) return;
    std::call_once(g_atExitRegistration, [] { std::atexit(RunAndroidAtExitHandlers); });
    std::lock_guard<std::mutex> guard(g_atExitMutex);
    g_atExitHandlers.push_back(AndroidAtExitHandler{priority, handler});
}

void TVPTerminateAsync(int code)
{
    TVPTerminateCode = code;
    TVPTerminated = true;
}

void TVPTerminateSync(int code)
{
    TVPTerminateAsync(code);
    throw std::runtime_error("Synchronous TVP termination requested");
}

void TVPMainWindowClosed()
{
    if (TVPTerminateOnWindowClose) TVPTerminateAsync(0);
}

void TVPAddLog(const ttstr &line)
{
    (void)line;
}

void TVPAddContinuousHandler(tTJSVariantClosure closure)
{
    (void)closure;
}

void TVPRemoveContinuousHandler(tTJSVariantClosure closure)
{
    (void)closure;
}

namespace {
std::mutex g_compactHookMutex;
std::vector<tTVPCompactEventCallbackIntf *> g_compactHooks;
}

void TVPAddCompactEventHook(tTVPCompactEventCallbackIntf *callback)
{
    if (callback == nullptr) return;
    std::lock_guard<std::mutex> guard(g_compactHookMutex);
    if (std::find(g_compactHooks.begin(), g_compactHooks.end(), callback) == g_compactHooks.end()) {
        g_compactHooks.push_back(callback);
    }
}

void TVPRemoveCompactEventHook(tTVPCompactEventCallbackIntf *callback)
{
    std::lock_guard<std::mutex> guard(g_compactHookMutex);
    g_compactHooks.erase(std::remove(g_compactHooks.begin(), g_compactHooks.end(), callback),
                         g_compactHooks.end());
}

void TVPDeliverCompactEvent(tjs_int level)
{
    std::vector<tTVPCompactEventCallbackIntf *> callbacks;
    {
        std::lock_guard<std::mutex> guard(g_compactHookMutex);
        callbacks = g_compactHooks;
    }
    for (auto *callback : callbacks) {
        if (callback != nullptr) callback->OnCompact(level);
    }
}

tjs_uint64 TVPGetTickCount()
{
    const auto elapsed = std::chrono::steady_clock::now().time_since_epoch();
    return static_cast<tjs_uint64>(
        std::chrono::duration_cast<std::chrono::milliseconds>(elapsed).count()
    );
}

void TVPSetSystemEventDisabledState(bool disabled)
{
    g_systemEventsDisabled.store(disabled, std::memory_order_relaxed);
}

bool TVPGetSystemEventDisabledState()
{
    return g_systemEventsDisabled.load(std::memory_order_relaxed);
}

void TVPSetGraphicCacheLimit(tjs_uint64 limit)
{
    g_graphicCacheLimit.store(limit, std::memory_order_relaxed);
}

tjs_uint64 TVPGetGraphicCacheLimit()
{
    return g_graphicCacheLimit.load(std::memory_order_relaxed);
}

void TVPClearGraphicCache()
{
}

void TVPTouchImages(const std::vector<ttstr> &storages, tjs_int64 limit, tjs_uint64 timeout)
{
    (void)storages;
    (void)limit;
    (void)timeout;
}

tjs_uint32 TVPToActualColor(tjs_uint32 color)
{
    return color;
}

void TVPGetRandomBits128(void *dest)
{
    if (dest == nullptr) return;
    auto *bytes = static_cast<tjs_uint8 *>(dest);
    std::random_device source;
    for (size_t i = 0; i < 16; ++i) bytes[i] = static_cast<tjs_uint8>(source());
}

namespace {
ttstr AndroidFormatTvPMessage(const tjs_char *message,
                              const ttstr &first = ttstr(),
                              const ttstr &second = ttstr())
{
    if (message == nullptr) return ttstr(TJS_W("TVP error"));
    std::wstring output;
    const std::wstring one = first.AsStdString();
    const std::wstring two = second.AsStdString();
    const tjs_char *cursor = message;
    while (*cursor != 0) {
        if (*cursor == TJS_W('%') && cursor[1] == TJS_W('%')) {
            output.push_back(TJS_W('%'));
            cursor += 2;
        } else if (*cursor == TJS_W('%') && cursor[1] == TJS_W('1')) {
            output += one;
            cursor += 2;
        } else if (*cursor == TJS_W('%') && cursor[1] == TJS_W('2')) {
            output += two;
            cursor += 2;
        } else {
            output.push_back(*cursor++);
        }
    }
    return ttstr(output.c_str());
}
}

void TVPThrowExceptionMessage(const tjs_char *msg)
{
    throw TJS::eTJSError(AndroidFormatTvPMessage(msg));
}

void TVPThrowExceptionMessage(const tjs_char *msg, const ttstr &p1, tjs_int num)
{
    throw TJS::eTJSError(AndroidFormatTvPMessage(msg, p1, ttstr(num)));
}

void TVPThrowExceptionMessage(const tjs_char *msg, const ttstr &p1)
{
    throw TJS::eTJSError(AndroidFormatTvPMessage(msg, p1));
}

void TVPThrowExceptionMessage(const tjs_char *msg, const ttstr &p1, const ttstr &p2)
{
    throw TJS::eTJSError(AndroidFormatTvPMessage(msg, p1, p2));
}

ttstr TVPFormatMessage(const tjs_char *msg, const ttstr &p1)
{
    return AndroidFormatTvPMessage(msg, p1);
}

ttstr TVPFormatMessage(const tjs_char *msg, const ttstr &p1, const ttstr &p2)
{
    return AndroidFormatTvPMessage(msg, p1, p2);
}

ttstr TVPGetVersionInformation()
{
    return ttstr(TJS_W("KiriKiriZ 2.4.28; Android host services are partial"));
}

ttstr TVPGetVersionString()
{
    return ttstr(TJS_W("KiriKiriZ 2.4.28 Android"));
}

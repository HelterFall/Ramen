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
#include <android/log.h>

// Keep the Android System services independent of LayerIntf.h and its Win32-era
// drawing headers; SystemIntf only needs the standalone color helper signature.
extern tjs_uint32 TVPToActualColor(tjs_uint32 color);

// Message holders are defined by upstream msg/MsgIntf.cpp.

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
    __android_log_print(ANDROID_LOG_INFO, "KiriKiri", "%ls", line.c_str());
}

// Android keeps the same monotonic clock source for TVP tick consumers.
void TVPStartTickCount()
{
}

void TVPBeginContinuousEvent()
{
    // Let the host's event pump process continuous handlers on its next turn.
    extern bool TVPProcessContinuousHandlerEventFlag;
    TVPProcessContinuousHandlerEventFlag = true;
}

void TVPEndContinuousEvent()
{
}

void TVPDumpHWException()
{
    // Android's Java activity captures and copies the native diagnostic log.
}

void TVPOnError()
{
}

void TVPGetVersion()
{
    TVPVersionMajor = 2;
    TVPVersionMinor = 4;
    TVPVersionRelease = 28;
    TVPVersionBuild = 0;
}

ttstr TVPReadAboutStringFromResource()
{
    return ttstr(TJS_W("KiriKiriZ Android runtime"));
}

ttstr TVPGetImportantLog()
{
    return ttstr();
}

tjs_uint64 TVPGetTickCount()
{
    const auto elapsed = std::chrono::steady_clock::now().time_since_epoch();
    return static_cast<tjs_uint64>(
        std::chrono::duration_cast<std::chrono::milliseconds>(elapsed).count()
    );
}

tjs_uint32 TVPGetRoughTickCount32()
{
    return static_cast<tjs_uint32>(TVPGetTickCount());
}

void TVPSetSystemEventDisabledState(bool disabled)
{
    g_systemEventsDisabled.store(disabled, std::memory_order_relaxed);
}

bool TVPGetSystemEventDisabledState()
{
    return g_systemEventsDisabled.load(std::memory_order_relaxed);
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

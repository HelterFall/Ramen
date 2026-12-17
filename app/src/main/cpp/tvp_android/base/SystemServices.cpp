// SPDX-License-Identifier: BSD-3-Clause
// Android host services required by the shared KiriKiriZ SystemIntf.

#include "tjsCommHead.h"

#include "SystemIntf.h"
#include "SystemImpl.h"
#include "SysInitImpl.h"
#include "EventIntf.h"
#include "GraphicsLoaderIntf.h"
#include "Random.h"
#include "ScriptMgnIntf.h"
#include "MsgIntf.h"

#include <atomic>
#include <mutex>
#include <random>
#include <stdexcept>

// Keep the Android System services independent of LayerIntf.h and its Win32-era
// drawing headers; SystemIntf only needs the standalone color helper signature.
extern tjs_uint32 TVPToActualColor(tjs_uint32 color);

const tjs_char *TVPInternalError = TJS_W("KiriKiri internal error");
const tjs_char *TVPCannotCreateInstance = TJS_W("This TVP class cannot be instantiated");
const tjs_char *TVPErrorInRetrievingSystemOnActivateOnDeactivate =
    TJS_W("Could not retrieve System activation handler");

bool TVPTerminated = false;
bool TVPTerminateOnWindowClose = true;
bool TVPTerminateOnNoWindowStartup = false;
int TVPTerminateCode = 0;
bool TVPSystemUninitCalled = false;
tjs_int TVPDrawThreadNum = 1;

namespace {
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

    iTJSDispatch2 *systemClass = TVPCreateNativeClass_System();
    if (systemClass == nullptr) throw std::runtime_error("Could not create the TVP System class");

    tTJSVariant value(systemClass);
    systemClass->Release();

    const tjs_error result = global->PropSet(
        TJS_MEMBERENSURE | TJS_IGNOREPROP,
        TJS_W("System"),
        nullptr,
        &value,
        global
    );
    if (TJS_FAILED(result)) throw std::runtime_error("Could not register the TVP System class");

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

void TVPDeliverCompactEvent(tjs_int level)
{
    (void)level;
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

void TVPThrowExceptionMessage(const tjs_char *msg)
{
    (void)msg;
    throw std::runtime_error("TVP exception");
}

void TVPThrowExceptionMessage(const tjs_char *msg, const ttstr &p1, tjs_int num)
{
    (void)msg;
    (void)p1;
    (void)num;
    throw std::runtime_error("TVP exception");
}

void TVPThrowExceptionMessage(const tjs_char *msg, const ttstr &p1)
{
    (void)msg;
    (void)p1;
    throw std::runtime_error("TVP exception");
}

void TVPThrowExceptionMessage(const tjs_char *msg, const ttstr &p1, const ttstr &p2)
{
    (void)msg;
    (void)p1;
    (void)p2;
    throw std::runtime_error("TVP exception");
}

ttstr TVPFormatMessage(const tjs_char *msg, const ttstr &p1)
{
    (void)p1;
    return ttstr(msg);
}

ttstr TVPFormatMessage(const tjs_char *msg, const ttstr &p1, const ttstr &p2)
{
    (void)p1;
    (void)p2;
    return ttstr(msg);
}

ttstr TVPGetVersionInformation()
{
    return ttstr(TJS_W("KiriKiriZ 2.4.28; Android host services are partial"));
}

ttstr TVPGetVersionString()
{
    return ttstr(TJS_W("KiriKiriZ 2.4.28 Android"));
}

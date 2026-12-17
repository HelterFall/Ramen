// SPDX-License-Identifier: BSD-3-Clause
// Android TJS adapters backed by the Surface/Canvas compositor and JNI host.

#ifndef RAMEN_TVP_ANDROID_TJS_STUBS_H
#define RAMEN_TVP_ANDROID_TJS_STUBS_H

#include <cstddef>
#include <cstdint>

#include "tjsNative.h"

namespace TJS { class tTJS; }

void TVPAndroidRegisterPlatformStubs(TJS::tTJS *engine);
bool TVPAndroidPlayOggBytes(const TJS::tjs_uint8 *bytes, std::size_t length);
void TVPAndroidStopWave();
bool TVPAndroidDrawTjsText(const ttstr &text);
std::int64_t TVPAndroidPlatformCommand(
    const char *operation,
    std::int64_t windowId,
    std::int64_t layerId,
    tjs_int a, tjs_int b, tjs_int c, tjs_int d, tjs_int e,
    const ttstr &text,
    const tjs_uint8 *bytes,
    std::size_t length
);
void TVPAndroidDispatchTouch(tjs_int action, tjs_real x, tjs_real y, tjs_uint32 pointerId);

#endif

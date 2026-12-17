// SPDX-License-Identifier: BSD-3-Clause
// Android TJS compatibility adapters. These do not compile or copy the
// Win32 WindowImpl/LayerImpl/WaveImpl backends from KiriKiriZ.

#ifndef RAMEN_TVP_ANDROID_TJS_STUBS_H
#define RAMEN_TVP_ANDROID_TJS_STUBS_H

#include <cstddef>

#include "tjsNative.h"

namespace TJS { class tTJS; }

void TVPAndroidRegisterPlatformStubs(TJS::tTJS *engine);
bool TVPAndroidPlayOggBytes(const TJS::tjs_uint8 *bytes, std::size_t length);
void TVPAndroidStopWave();
bool TVPAndroidDrawTjsText(const ttstr &text);

#endif

// SPDX-License-Identifier: BSD-3-Clause
// Android platform contract for the upstream KiriKiriZ SystemIntf.

#ifndef RAMEN_TVP_ANDROID_SYSTEM_IMPL_H
#define RAMEN_TVP_ANDROID_SYSTEM_IMPL_H

#include "tjsNative.h"

namespace TJS { class tTJS; }

TJS_EXP_FUNC_DEF(bool, TVPGetAsyncKeyState, (tjs_uint keycode, bool getcurrent = true));
extern void TVPPostApplicationActivateEvent();
extern void TVPPostApplicationDeactivateEvent();
extern bool TVPShellExecute(const ttstr &target, const ttstr &param);

extern tjs_int TVPGetProcessorNum();
extern tjs_int TVPDrawThreadNum;

void TVPAndroidRegisterSystem(TJS::tTJS *engine);
void TVPAndroidUnregisterSystem(TJS::tTJS *engine);

#endif

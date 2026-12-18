// SPDX-License-Identifier: BSD-3-Clause
// Minimal Android touch-dispatch API shared by JNI and the TVP Window adapter.

#ifndef RAMEN_TVP_ANDROID_TOUCH_H
#define RAMEN_TVP_ANDROID_TOUCH_H

#include "tjsTypes.h"

void TVPAndroidDispatchTouch(tjs_int action, tjs_real x, tjs_real y, tjs_uint32 pointerId);

#endif

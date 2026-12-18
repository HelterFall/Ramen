// SPDX-License-Identifier: BSD-3-Clause
// Android platform implementation for the shared KiriKiriZ SystemIntf.

#include "tjsCommHead.h"

#include "SystemImpl.h"
#include "SystemIntf.h"

#include <unistd.h>

tTJSNativeClass *TVPCreateNativeClass_System()
{
    return new tTJSNC_System();
}

ttstr TVPGetPlatformName()
{
    return ttstr(TJS_W("Android"));
}

ttstr TVPGetOSName()
{
    return ttstr(TJS_W("Android"));
}

tjs_int TVPGetOSBits()
{
    return static_cast<tjs_int>(sizeof(void *) * 8U);
}

tjs_int TVPGetProcessorNum()
{
    const long count = sysconf(_SC_NPROCESSORS_ONLN);
    return count > 0 ? static_cast<tjs_int>(count) : 1;
}

bool TVPGetAsyncKeyState(tjs_uint keycode, bool getcurrent)
{
    (void)keycode;
    (void)getcurrent;
    return false;
}

void TVPPostApplicationActivateEvent()
{
    TVPFireOnApplicationActivateEvent(true);
}

void TVPPostApplicationDeactivateEvent()
{
    TVPFireOnApplicationActivateEvent(false);
}

bool TVPShellExecute(const ttstr &target, const ttstr &param)
{
    (void)target;
    (void)param;
    return false;
}

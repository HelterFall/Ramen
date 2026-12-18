// SPDX-License-Identifier: BSD-3-Clause
// Minimal Android-side script exception hooks for the shared TVP event system.
// Script execution itself is implemented by tvp_android/base/ScriptMgnImpl.cpp.

#include "tjsCommHead.h"

#include "tjsError.h"
#include "ScriptMgnIntf.h"
#include "EventIntf.h"
#include "DebugIntf.h"
#include "SysInitIntf.h"
#include "MsgIntf.h"

void TVPBeforeProcessUnhandledException()
{
    // Native startup diagnostics are collected by KirikiriPlayerActivity.
}

bool TVPProcessUnhandledException(eTJSScriptException &exception)
{
    (void)exception;
    return false;
}

bool TVPProcessUnhandledException(eTJSScriptError &exception)
{
    (void)exception;
    return false;
}

bool TVPProcessUnhandledException(eTJS &exception)
{
    (void)exception;
    return false;
}

void TVPShowScriptException(eTJS &exception)
{
    TVPSetSystemEventDisabledState(true);
    TVPOnError();
    if (!TVPSystemUninitCalled) {
        TVPAddLog(ttstr(TVPScriptExceptionRaised) + TJS_W("\n") + exception.GetMessage());
        TVPTerminateSync(1);
    }
}

void TVPShowScriptException(eTJSScriptError &exception)
{
    TVPSetSystemEventDisabledState(true);
    TVPOnError();
    if (!TVPSystemUninitCalled) {
        TVPAddLog(ttstr(TVPScriptExceptionRaised) + TJS_W("\n") + exception.GetMessage());
        if (exception.GetTrace().GetLen() != 0) {
            TVPAddLog(ttstr(TJS_W("trace : ")) + exception.GetTrace());
        }
        TVPTerminateSync(1);
    }
}

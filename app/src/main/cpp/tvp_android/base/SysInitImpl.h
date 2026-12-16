// SPDX-License-Identifier: BSD-3-Clause
// Minimal Android platform declarations consumed by KiriKiriZ common interfaces.

#ifndef RAMEN_TVP_ANDROID_SYS_INIT_IMPL_H
#define RAMEN_TVP_ANDROID_SYS_INIT_IMPL_H

#include <string>

extern void TVPDumpHWException();
extern void TVPInitializeBaseSystems();

extern std::wstring TVPNativeProjectDir;
extern std::wstring TVPNativeDataPath;
extern bool TVPProjectDirSelected;
extern void TVPEnsureDataPathDirectory();
extern bool TVPExecuteUserConfig();

extern bool TVPTerminated;
extern bool TVPTerminateOnWindowClose;
extern bool TVPTerminateOnNoWindowStartup;
extern int TVPTerminateCode;

#include "SysInitIntf.h"

#endif

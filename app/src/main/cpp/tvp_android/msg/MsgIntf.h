// SPDX-License-Identifier: BSD-3-Clause
// Android compatibility facade for the pinned KiriKiriZ message interface.
// Common TVP code uses the original symbolic message catalogue; Android
// supplies translated text for the subset used by the active native services.

#ifndef RAMEN_TVP_ANDROID_MSG_INTF_H
#define RAMEN_TVP_ANDROID_MSG_INTF_H

#include "tjs.h"

#define TVP_MSG_DECL_NULL(name) extern const tjs_char *name;
#define TVP_MSG_DECL(name, msg) extern const tjs_char *name;
#define TVP_MSG_DECL_CONST(name, msg) extern const tjs_char *name;
#include "MsgIntfInc.h"
#undef TVP_MSG_DECL_CONST
#undef TVP_MSG_DECL
#undef TVP_MSG_DECL_NULL

ttstr TVPFormatMessage(const tjs_char *msg, const ttstr &p1);
ttstr TVPFormatMessage(const tjs_char *msg, const ttstr &p1, const ttstr &p2);

void TVPThrowExceptionMessage(const tjs_char *msg);
void TVPThrowExceptionMessage(const tjs_char *msg, const ttstr &p1, tjs_int num);
void TVPThrowExceptionMessage(const tjs_char *msg, const ttstr &p1);
void TVPThrowExceptionMessage(const tjs_char *msg, const ttstr &p1, const ttstr &p2);

ttstr TVPGetVersionInformation();
ttstr TVPGetVersionString();

#define TVPThrowInternalError TVPThrowExceptionMessage(TVPInternalError)

#endif

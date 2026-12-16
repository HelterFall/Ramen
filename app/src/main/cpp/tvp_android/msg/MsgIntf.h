// SPDX-License-Identifier: BSD-3-Clause
// Narrow message interface used while bringing up the shared SystemIntf class.
// The full translated message catalogue is not required by this backend slice.

#ifndef RAMEN_TVP_ANDROID_MSG_INTF_H
#define RAMEN_TVP_ANDROID_MSG_INTF_H

#include "tjs.h"

extern const tjs_char *TVPInternalError;
extern const tjs_char *TVPCannotCreateInstance;
extern const tjs_char *TVPErrorInRetrievingSystemOnActivateOnDeactivate;

void TVPThrowExceptionMessage(const tjs_char *msg);
void TVPThrowExceptionMessage(const tjs_char *msg, const ttstr &p1, tjs_int num);
void TVPThrowExceptionMessage(const tjs_char *msg, const ttstr &p1);
void TVPThrowExceptionMessage(const tjs_char *msg, const ttstr &p1, const ttstr &p2);

ttstr TVPFormatMessage(const tjs_char *msg, const ttstr &p1);
ttstr TVPFormatMessage(const tjs_char *msg, const ttstr &p1, const ttstr &p2);
ttstr TVPGetVersionInformation();
ttstr TVPGetVersionString();

#define TVPThrowInternalError TVPThrowExceptionMessage(TVPInternalError)

#endif

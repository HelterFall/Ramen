#pragma once

// Minimal Android-only replacement for the Win32-oriented TVP message layer.
// The upstream TLG decoder needs message IDs and exception hooks, not the
// desktop application/message catalogue.
#include "tjsCommHead.h"
#include "tjsMessage.h"
#include "tjsError.h"

using namespace TJS;

#ifndef TJS_BS_SEEK_SET
#define TJS_BS_SEEK_SET 0
#endif

extern TJS::tTJSMessageHolder TVPTLGLoadError;
extern TJS::tTJSMessageHolder TVPTlgUnsupportedUniversalTransitionRule;
extern TJS::tTJSMessageHolder TVPUnsupportedColorCount;
extern TJS::tTJSMessageHolder TVPDataFlagMustBeZero;
extern TJS::tTJSMessageHolder TVPUnsupportedColorType;
extern TJS::tTJSMessageHolder TVPUnsupportedColorTypeColon;
extern TJS::tTJSMessageHolder TVPUnsupportedExternalGolombBitLengthTable;
extern TJS::tTJSMessageHolder TVPUnsupportedEntropyCodingMethod;
extern TJS::tTJSMessageHolder TVPTlgMalformedTagMissionColonAfterNameLength;
extern TJS::tTJSMessageHolder TVPTlgMalformedTagMissionEqualsAfterName;
extern TJS::tTJSMessageHolder TVPTlgMalformedTagMissionColonAfterVaueLength;
extern TJS::tTJSMessageHolder TVPTlgMalformedTagMissionCommaAfterTag;
extern TJS::tTJSMessageHolder TVPInvalidTlgHeaderOrVersion;

void TVPThrowExceptionMessage(const tjs_char *message);
void TVPThrowExceptionMessage(const tjs_char *message, const ttstr &p1);
void TVPThrowExceptionMessage(const tjs_char *message, const ttstr &p1, tjs_int number);
void TVPThrowExceptionMessage(const tjs_char *message, const ttstr &p1, const ttstr &p2);

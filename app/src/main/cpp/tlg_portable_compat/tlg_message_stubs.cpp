#include "MsgIntf.h"

TJS::tTJSMessageHolder TVPTLGLoadError(
    TJS_W("TVPTLGLoadError"), TJS_W("TLG decoding failed"), false);
TJS::tTJSMessageHolder TVPTlgUnsupportedUniversalTransitionRule(
    TJS_W("TVPTlgUnsupportedUniversalTransitionRule"),
    TJS_W("Unsupported TLG transition mode"), false);
TJS::tTJSMessageHolder TVPUnsupportedColorCount(
    TJS_W("TVPUnsupportedColorCount"), TJS_W("Unsupported TLG color count"), false);
TJS::tTJSMessageHolder TVPDataFlagMustBeZero(
    TJS_W("TVPDataFlagMustBeZero"), TJS_W("Invalid TLG data flags"), false);
TJS::tTJSMessageHolder TVPUnsupportedColorType(
    TJS_W("TVPUnsupportedColorType"), TJS_W("Unsupported TLG color type"), false);
TJS::tTJSMessageHolder TVPUnsupportedColorTypeColon(
    TJS_W("TVPUnsupportedColorTypeColon"), TJS_W("Unsupported TLG color type"), false);
TJS::tTJSMessageHolder TVPUnsupportedExternalGolombBitLengthTable(
    TJS_W("TVPUnsupportedExternalGolombBitLengthTable"),
    TJS_W("External TLG Golomb tables are unsupported"), false);
TJS::tTJSMessageHolder TVPUnsupportedEntropyCodingMethod(
    TJS_W("TVPUnsupportedEntropyCodingMethod"),
    TJS_W("Unsupported TLG entropy coding method"), false);
TJS::tTJSMessageHolder TVPTlgMalformedTagMissionColonAfterNameLength(
    TJS_W("TVPTlgMalformedTagMissionColonAfterNameLength"),
    TJS_W("Malformed TLG metadata"), false);
TJS::tTJSMessageHolder TVPTlgMalformedTagMissionEqualsAfterName(
    TJS_W("TVPTlgMalformedTagMissionEqualsAfterName"),
    TJS_W("Malformed TLG metadata"), false);
TJS::tTJSMessageHolder TVPTlgMalformedTagMissionColonAfterVaueLength(
    TJS_W("TVPTlgMalformedTagMissionColonAfterVaueLength"),
    TJS_W("Malformed TLG metadata"), false);
TJS::tTJSMessageHolder TVPTlgMalformedTagMissionCommaAfterTag(
    TJS_W("TVPTlgMalformedTagMissionCommaAfterTag"),
    TJS_W("Malformed TLG metadata"), false);
TJS::tTJSMessageHolder TVPInvalidTlgHeaderOrVersion(
    TJS_W("TVPInvalidTlgHeaderOrVersion"), TJS_W("Invalid TLG header or version"), false);

void TVPThrowExceptionMessage(const tjs_char *message) {
    throw TJS::eTJSError(TJS::ttstr(message));
}

void TVPThrowExceptionMessage(const tjs_char *message, const ttstr &p1) {
    (void)p1;
    throw TJS::eTJSError(TJS::ttstr(message));
}

void TVPThrowExceptionMessage(const tjs_char *message, const ttstr &p1, tjs_int number) {
    (void)p1;
    (void)number;
    throw TJS::eTJSError(TJS::ttstr(message));
}

void TVPThrowExceptionMessage(const tjs_char *message, const ttstr &p1, const ttstr &p2) {
    (void)p1;
    (void)p2;
    throw TJS::eTJSError(TJS::ttstr(message));
}

// SPDX-License-Identifier: BSD-3-Clause
// Android ScriptMgnIntf subset backed by the shared KiriKiriZ TJS2 VM and
// StorageIntf VFS. It intentionally omits unrelated Win32 UI/plugin bootstrap.

#include "tjsCommHead.h"

#include "ScriptMgnImpl.h"
#include "StorageIntf.h"
#include "MsgIntf.h"

#include <algorithm>
#include <cstdint>
#include <climits>
#include <limits>
#include <stdexcept>
#include <string>
#include <vector>

using namespace TJS;

namespace {

constexpr size_t kMaxScriptBytes = 8U * 1024U * 1024U;

std::wstring DecodeUtf8(const std::vector<uint8_t> &bytes, size_t offset) {
    std::wstring output;
    while (offset < bytes.size()) {
        const uint8_t lead = bytes[offset++];
        uint32_t cp = 0;
        size_t continuation = 0;
        if (lead < 0x80) cp = lead;
        else if ((lead & 0xE0) == 0xC0) { cp = lead & 0x1F; continuation = 1; }
        else if ((lead & 0xF0) == 0xE0) { cp = lead & 0x0F; continuation = 2; }
        else if ((lead & 0xF8) == 0xF0) { cp = lead & 0x07; continuation = 3; }
        else throw std::runtime_error("Invalid UTF-8 lead byte in TJS2 storage script");

        if (offset + continuation > bytes.size())
            throw std::runtime_error("Truncated UTF-8 sequence in TJS2 storage script");
        for (size_t i = 0; i < continuation; ++i) {
            const uint8_t next = bytes[offset++];
            if ((next & 0xC0) != 0x80)
                throw std::runtime_error("Invalid UTF-8 continuation byte in TJS2 storage script");
            cp = (cp << 6) | (next & 0x3F);
        }
        if ((continuation == 1 && cp < 0x80) ||
            (continuation == 2 && cp < 0x800) ||
            (continuation == 3 && cp < 0x10000) ||
            cp > 0x10FFFF || (cp >= 0xD800 && cp <= 0xDFFF)) {
            throw std::runtime_error("Invalid UTF-8 code point in TJS2 storage script");
        }
#if WCHAR_MAX > 0xFFFF
        output.push_back(static_cast<wchar_t>(cp));
#else
        if (cp <= 0xFFFF) {
            output.push_back(static_cast<wchar_t>(cp));
        } else {
            cp -= 0x10000;
            output.push_back(static_cast<wchar_t>(0xD800 + (cp >> 10)));
            output.push_back(static_cast<wchar_t>(0xDC00 + (cp & 0x3FF)));
        }
#endif
    }
    return output;
}

std::wstring DecodeCp932(const std::vector<uint8_t> &bytes, size_t offset) {
    if (offset > bytes.size()) throw std::runtime_error("Invalid TJS2 script encoding offset");
    const size_t length = bytes.size() - offset;
    std::string encoded;
    if (length != 0) {
        encoded.assign(reinterpret_cast<const char *>(bytes.data() + offset), length);
    }
    if (encoded.find('\0') != std::string::npos) {
        throw std::runtime_error("TJS2 storage script contains an embedded NUL byte");
    }

    const size_t characterCount = TJS::TJS_mbstowcs(nullptr, encoded.c_str(), 0);
    if (characterCount == static_cast<size_t>(-1)) {
        throw std::runtime_error("TJS2 storage script is not valid CP932 data");
    }
    std::wstring output(characterCount, L'\0');
    if (characterCount != 0) {
        const size_t converted = TJS::TJS_mbstowcs(output.data(), encoded.c_str(), characterCount);
        if (converted != characterCount) {
            throw std::runtime_error("Could not decode the complete CP932 TJS2 storage script");
        }
    }
    return output;
}

std::wstring DecodeScript(const std::vector<uint8_t> &bytes) {
    if (bytes.size() > kMaxScriptBytes) {
        throw std::runtime_error("TJS2 storage script exceeds the 8 MiB limit");
    }

    if (bytes.size() >= 2 && bytes[0] == 0xFF && bytes[1] == 0xFE) {
        if ((bytes.size() - 2) % 2 != 0) {
            throw std::runtime_error("Malformed UTF-16LE script in TVP storage");
        }
        std::wstring output;
        for (size_t i = 2; i < bytes.size(); i += 2) {
            uint32_t cp = static_cast<uint32_t>(bytes[i]) |
                          (static_cast<uint32_t>(bytes[i + 1]) << 8);
            if (cp >= 0xD800 && cp <= 0xDBFF) {
                if (i + 3 >= bytes.size()) throw std::runtime_error("Truncated UTF-16LE surrogate pair");
                const uint32_t low = static_cast<uint32_t>(bytes[i + 2]) |
                                     (static_cast<uint32_t>(bytes[i + 3]) << 8);
                if (low < 0xDC00 || low > 0xDFFF) throw std::runtime_error("Invalid UTF-16LE surrogate pair");
                cp = 0x10000 + ((cp - 0xD800) << 10) + (low - 0xDC00);
                i += 2;
            } else if (cp >= 0xDC00 && cp <= 0xDFFF) {
                throw std::runtime_error("Unexpected UTF-16LE low surrogate");
            }
#if WCHAR_MAX > 0xFFFF
            output.push_back(static_cast<wchar_t>(cp));
#else
            if (cp <= 0xFFFF) output.push_back(static_cast<wchar_t>(cp));
            else {
                cp -= 0x10000;
                output.push_back(static_cast<wchar_t>(0xD800 + (cp >> 10)));
                output.push_back(static_cast<wchar_t>(0xDC00 + (cp & 0x3FF)));
            }
#endif
        }
        return output;
    }

    if (bytes.size() >= 2 && bytes[0] == 0xFE && bytes[1] == 0xFF) {
        if ((bytes.size() - 2) % 2 != 0) {
            throw std::runtime_error("Malformed UTF-16BE script in TVP storage");
        }
        std::wstring output;
        for (size_t i = 2; i < bytes.size(); i += 2) {
            uint32_t cp = (static_cast<uint32_t>(bytes[i]) << 8) |
                          static_cast<uint32_t>(bytes[i + 1]);
            if (cp >= 0xD800 && cp <= 0xDBFF) {
                if (i + 3 >= bytes.size()) throw std::runtime_error("Truncated UTF-16BE surrogate pair");
                const uint32_t low = (static_cast<uint32_t>(bytes[i + 2]) << 8) |
                                     static_cast<uint32_t>(bytes[i + 3]);
                if (low < 0xDC00 || low > 0xDFFF) throw std::runtime_error("Invalid UTF-16BE surrogate pair");
                cp = 0x10000 + ((cp - 0xD800) << 10) + (low - 0xDC00);
                i += 2;
            } else if (cp >= 0xDC00 && cp <= 0xDFFF) {
                throw std::runtime_error("Unexpected UTF-16BE low surrogate");
            }
#if WCHAR_MAX > 0xFFFF
            output.push_back(static_cast<wchar_t>(cp));
#else
            if (cp <= 0xFFFF) output.push_back(static_cast<wchar_t>(cp));
            else {
                cp -= 0x10000;
                output.push_back(static_cast<wchar_t>(0xD800 + (cp >> 10)));
                output.push_back(static_cast<wchar_t>(0xDC00 + (cp & 0x3FF)));
            }
#endif
        }
        return output;
    }

    const bool utf8Bom = bytes.size() >= 3 && bytes[0] == 0xEF &&
                         bytes[1] == 0xBB && bytes[2] == 0xBF;
    if (utf8Bom) return DecodeUtf8(bytes, 3);

    // KiriKiri's unmarked TJS storage scripts use CP932. UTF-8 is accepted
    // when explicitly marked with its BOM; UTF-16LE/BE are handled above.
    return DecodeCp932(bytes, 0);
}

ttstr ReadStorageText(const ttstr &name) {
    std::unique_ptr<tTJSBinaryStream> stream(TVPCreateStream(name, TJS_BS_READ));
    if (!stream) throw std::runtime_error("TVP storage could not be opened");
    const tjs_uint64 size = stream->GetSize();
    if (size > kMaxScriptBytes) throw std::runtime_error("TJS2 storage script exceeds the 8 MiB limit");
    if (stream->Seek(0, TJS_BS_SEEK_SET) != 0) {
        throw std::runtime_error("TJS2 storage stream could not seek to its beginning");
    }

    std::vector<uint8_t> bytes(static_cast<size_t>(size));
    size_t offset = 0;
    while (offset < bytes.size()) {
        const size_t remaining = bytes.size() - offset;
        const tjs_uint requested = static_cast<tjs_uint>(
            std::min(remaining, static_cast<size_t>(std::numeric_limits<tjs_uint>::max()))
        );
        const tjs_uint read = stream->Read(bytes.data() + offset, requested);
        if (read == 0) {
            throw std::runtime_error("TJS2 storage stream ended before its declared size");
        }
        offset += static_cast<size_t>(read);
    }
    std::wstring decoded = DecodeScript(bytes);
    return ttstr(decoded.c_str());
}

tTJS *RequireScriptEngine() {
    tTJS *engine = TVPGetScriptEngine();
    if (engine == nullptr) TVPThrowInternalError;
    return engine;
}

} // namespace

ttstr TVPStartupScriptName(TJS_W("startup.tjs"));

void TVPExecuteStorage(const ttstr &name, tTJSVariant *result,
                       bool isexpression, const tjs_char *modestr) {
    TVPExecuteStorage(name, static_cast<iTJSDispatch2 *>(nullptr), result, isexpression, modestr);
}

void TVPExecuteStorage(const ttstr &name, iTJSDispatch2 *context, tTJSVariant *result,
                       bool isexpression, const tjs_char *modestr) {
    (void)modestr; // Android storage streams are UTF-8/BOM aware and read-only.
    const ttstr placed = TVPSearchPlacedPath(name);
    const ttstr shortName = TVPExtractStorageName(placed);
    const ttstr source = ReadStorageText(placed);
    tTJS *engine = RequireScriptEngine();
    if (isexpression) engine->EvalExpression(source, result, context, &shortName, 0);
    else engine->ExecScript(source, result, context, &shortName, 0);
}

iTJSDispatch2 *TVPGetScriptDispatch() {
    tTJS *engine = TVPGetScriptEngine();
    return engine != nullptr ? engine->GetGlobal() : nullptr;
}

void TVPExecuteScript(const ttstr &content, tTJSVariant *result) {
    RequireScriptEngine()->ExecScript(content, result);
}
void TVPExecuteScript(const ttstr &content, iTJSDispatch2 *context, tTJSVariant *result) {
    RequireScriptEngine()->ExecScript(content, result, context);
}
void TVPExecuteScript(const ttstr &content, const ttstr &name, tjs_int lineofs,
                      tTJSVariant *result) {
    RequireScriptEngine()->ExecScript(content, result, nullptr, &name, lineofs);
}
void TVPExecuteScript(const ttstr &content, const ttstr &name, tjs_int lineofs,
                      iTJSDispatch2 *context, tTJSVariant *result) {
    RequireScriptEngine()->ExecScript(content, result, context, &name, lineofs);
}
void TVPExecuteExpression(const ttstr &content, tTJSVariant *result) {
    RequireScriptEngine()->EvalExpression(content, result);
}
void TVPExecuteExpression(const ttstr &content, iTJSDispatch2 *context, tTJSVariant *result) {
    RequireScriptEngine()->EvalExpression(content, result, context);
}
void TVPExecuteExpression(const ttstr &content, const ttstr &name, tjs_int lineofs,
                          tTJSVariant *result) {
    RequireScriptEngine()->EvalExpression(content, result, nullptr, &name, lineofs);
}
void TVPExecuteExpression(const ttstr &content, const ttstr &name, tjs_int lineofs,
                          iTJSDispatch2 *context, tTJSVariant *result) {
    RequireScriptEngine()->EvalExpression(content, result, context, &name, lineofs);
}

tjs_uint32 tTJSNC_Scripts::ClassID = -1;

tTJSNC_Scripts::tTJSNC_Scripts() : inherited(TJS_W("Scripts")) {
    TJS_BEGIN_NATIVE_MEMBERS(Scripts)
    TJS_DECL_EMPTY_FINALIZE_METHOD

    TJS_BEGIN_NATIVE_CONSTRUCTOR_DECL_NO_INSTANCE(Scripts)
    {
        return TJS_S_OK;
    }
    TJS_END_NATIVE_CONSTRUCTOR_DECL(Scripts)

    TJS_BEGIN_NATIVE_METHOD_DECL(execStorage)
    {
        if (numparams < 1) return TJS_E_BADPARAMCOUNT;
        const ttstr name = *param[0];
        ttstr mode;
        if (numparams >= 2 && param[1]->Type() != tvtVoid) mode = *param[1];
        iTJSDispatch2 *context = numparams >= 3 && param[2]->Type() != tvtVoid
            ? param[2]->AsObjectNoAddRef() : nullptr;
        TVPExecuteStorage(name, context, result, false, mode.c_str());
        return TJS_S_OK;
    }
    TJS_END_NATIVE_STATIC_METHOD_DECL(execStorage)

    TJS_BEGIN_NATIVE_METHOD_DECL(evalStorage)
    {
        if (numparams < 1) return TJS_E_BADPARAMCOUNT;
        const ttstr name = *param[0];
        ttstr mode;
        if (numparams >= 2 && param[1]->Type() != tvtVoid) mode = *param[1];
        iTJSDispatch2 *context = numparams >= 3 && param[2]->Type() != tvtVoid
            ? param[2]->AsObjectNoAddRef() : nullptr;
        TVPExecuteStorage(name, context, result, true, mode.c_str());
        return TJS_S_OK;
    }
    TJS_END_NATIVE_STATIC_METHOD_DECL(evalStorage)

    TJS_BEGIN_NATIVE_METHOD_DECL(exec)
    {
        if (numparams < 1) return TJS_E_BADPARAMCOUNT;
        const ttstr source = *param[0];
        ttstr name;
        tjs_int line = 0;
        if (numparams >= 2 && param[1]->Type() != tvtVoid) name = *param[1];
        if (numparams >= 3 && param[2]->Type() != tvtVoid) line = *param[2];
        iTJSDispatch2 *context = numparams >= 4 && param[3]->Type() != tvtVoid
            ? param[3]->AsObjectNoAddRef() : nullptr;
        RequireScriptEngine()->ExecScript(source, result, context, name.IsEmpty() ? nullptr : &name, line);
        return TJS_S_OK;
    }
    TJS_END_NATIVE_STATIC_METHOD_DECL(exec)

    TJS_BEGIN_NATIVE_METHOD_DECL(eval)
    {
        if (numparams < 1) return TJS_E_BADPARAMCOUNT;
        const ttstr source = *param[0];
        ttstr name;
        tjs_int line = 0;
        if (numparams >= 2 && param[1]->Type() != tvtVoid) name = *param[1];
        if (numparams >= 3 && param[2]->Type() != tvtVoid) line = *param[2];
        iTJSDispatch2 *context = numparams >= 4 && param[3]->Type() != tvtVoid
            ? param[3]->AsObjectNoAddRef() : nullptr;
        RequireScriptEngine()->EvalExpression(source, result, context, name.IsEmpty() ? nullptr : &name, line);
        return TJS_S_OK;
    }
    TJS_END_NATIVE_STATIC_METHOD_DECL(eval)

    TJS_END_NATIVE_MEMBERS
}

tTJSNativeInstance *tTJSNC_Scripts::CreateNativeInstance() {
    TVPThrowExceptionMessage(TVPCannotCreateInstance);
    return nullptr;
}

tTJSNativeClass *TVPCreateNativeClass_Scripts() {
    return new tTJSNC_Scripts();
}

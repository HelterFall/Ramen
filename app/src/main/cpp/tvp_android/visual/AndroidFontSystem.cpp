// SPDX-License-Identifier: BSD-3-Clause
// Small Android system-font adapter for the common KiriKiriZ LayerIntf.

#include "tjsCommHead.h"
#include "LayerBitmapIntf.h"
#include "CharacterData.h"
#include "FontRasterizer.h"
#include "FontSystem.h"
#include "TVPSysFont.h"

#include <algorithm>
#include <vector>

namespace {
class AndroidFontRasterizer final : public FontRasterizer {
    tTVPFont font_;
    tjs_int ref_count_;

public:
    AndroidFontRasterizer() : font_(), ref_count_(1)
    {
        font_.Height = 16;
        font_.Flags = 0;
        font_.Angle = 0;
        font_.Face = ttstr(TJS_W("sans-serif"));
    }

    void AddRef() override { ++ref_count_; }
    void Release() override { if (ref_count_ > 1) --ref_count_; }

    void ApplyFont(tTVPNativeBaseBitmap *bitmap, bool force) override
    {
        (void)force;
        if (bitmap != nullptr) font_ = bitmap->GetFont();
        if (font_.Height <= 0) font_.Height = 16;
    }

    void ApplyFont(const tTVPFont &font) override
    {
        font_ = font;
        if (font_.Height <= 0) font_.Height = 16;
    }

    void GetTextExtent(tjs_char ch, tjs_int &width, tjs_int &height) override
    {
        (void)ch;
        height = std::max<tjs_int>(1, font_.Height);
        width = std::max<tjs_int>(1, height * 3 / 5);
    }

    tjs_int GetAscentHeight() override
    {
        return std::max<tjs_int>(1, font_.Height * 4 / 5);
    }

    tTVPCharacterData *GetBitmap(
        const tTVPFontAndCharacterData &font, tjs_int ascentX, tjs_int ascentY
    ) override
    {
        (void)font; (void)ascentX; (void)ascentY;
        // Glyph bitmaps are not yet provided by this minimal bitmap backend.
        return nullptr;
    }

    void GetGlyphDrawRect(const ttstr &text, tTVPRect &area) override
    {
        const tjs_int height = std::max<tjs_int>(1, font_.Height);
        const tjs_int width = static_cast<tjs_int>(text.GetLen()) *
                              std::max<tjs_int>(1, height * 3 / 5);
        area = tTVPRect(0, 0, width, height);
    }
};

AndroidFontRasterizer gAndroidFontRasterizer;
FontSystem gAndroidFontSystem;
}

// LayerBitmapIntf expects the font-system singleton supplied by the platform backend.
FontSystem *TVPFontSystem = &gAndroidFontSystem;

void TVPGetAllFontList(std::vector<std::wstring> &list)
{
    list.clear();
    list.emplace_back(L"sans-serif");
    list.emplace_back(L"sans-serif-condensed");
    list.emplace_back(L"serif");
    list.emplace_back(L"monospace");
}

void TVPGetFontList(std::vector<std::wstring> &list, tjs_uint32 flags, const tTVPFont &font)
{
    (void)flags;
    list.clear();
    list.push_back(font.Face.IsEmpty() ? std::wstring(L"sans-serif") : font.Face.AsStdString());
}

tjs_uint8 TVPGetCharSetFromFaceName(const tjs_char *face)
{
    (void)face;
    return 0;
}

const tjs_char *TVPGetDefaultFontName()
{
    return TJS_W("sans-serif");
}

FontRasterizer *GetCurrentRasterizer()
{
    return &gAndroidFontRasterizer;
}

void TVPSetFontRasterizer(tjs_int index)
{
    (void)index;
}

tjs_int TVPGetFontRasterizer()
{
    return 0;
}

void TVPMapPrerenderedFont(const tTVPFont &font, const ttstr &storage)
{
    (void)font;
    (void)storage;
}

void TVPUnmapPrerenderedFont(const tTVPFont &font)
{
    (void)font;
}

tjs_int TVPGetCursor(const ttstr &name)
{
    (void)name;
    return 0;
}

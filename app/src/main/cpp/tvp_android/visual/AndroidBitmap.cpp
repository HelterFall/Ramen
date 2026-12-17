// SPDX-License-Identifier: BSD-3-Clause
// Android-owned bitmap storage backing the portable KiriKiriZ LayerBitmapIntf.

#include "tjsCommHead.h"
#include "LayerBitmapImpl.h"
#include "LayerBitmapIntf.h"
#include "BitmapInfomation.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <limits>
#include <stdexcept>

namespace {
constexpr tjs_uint64 kMaxBitmapBytes = 64ULL * 1024ULL * 1024ULL;

void ValidateBitmapSize(tjs_uint width, tjs_uint height, tjs_uint bpp)
{
    if (width == 0 || height == 0 || width > 8192 || height > 8192 ||
        (bpp != 8 && bpp != 32)) {
        throw std::invalid_argument("Unsupported Android TVP bitmap size/depth");
    }
    const tjs_uint64 bytesPerPixel = bpp / 8;
    const tjs_uint64 pitch = (static_cast<tjs_uint64>(width) * bytesPerPixel + 3ULL) & ~3ULL;
    if (pitch * height > kMaxBitmapBytes) {
        throw std::length_error("Android TVP bitmap exceeds its memory limit");
    }
}
}

tTVPBitmap::tTVPBitmap(tjs_uint width, tjs_uint height, tjs_uint bpp)
    : RefCount(1), Bits(nullptr), BitmapInfo(nullptr), PitchBytes(0), PitchStep(0),
      Width(0), Height(0), ActualPalCount(0), Palette(nullptr)
{
    Allocate(width, height, bpp);
}

tTVPBitmap::tTVPBitmap(tjs_uint width, tjs_uint height, tjs_uint bpp, void *bits)
    : RefCount(1), Bits(nullptr), BitmapInfo(nullptr), PitchBytes(0), PitchStep(0),
      Width(0), Height(0), ActualPalCount(0), Palette(nullptr)
{
    ValidateBitmapSize(width, height, bpp);
    BitmapInfo = new BitmapInfomation(width, height, static_cast<int>(bpp));
    Width = static_cast<tjs_int>(width);
    Height = static_cast<tjs_int>(height);
    PitchBytes = BitmapInfo->GetPitchBytes();
    PitchStep = -PitchBytes;
    try {
        Bits = bits;
        if (bpp == 8) {
            Palette = new tjs_uint[DEFAULT_PALETTE_COUNT]();
        }
    } catch (...) {
        delete BitmapInfo;
        BitmapInfo = nullptr;
        throw;
    }
}

tTVPBitmap::tTVPBitmap(const tTVPBitmap &other)
    : RefCount(1), Bits(nullptr), BitmapInfo(nullptr), PitchBytes(0), PitchStep(0),
      Width(0), Height(0), ActualPalCount(0), Palette(nullptr)
{
    Allocate(other.GetWidth(), other.GetHeight(), other.GetBPP());
    std::memcpy(Bits, other.Bits, BitmapInfo->GetImageSize());
    ActualPalCount = other.ActualPalCount;
    if (Palette && other.Palette) {
        std::memcpy(Palette, other.Palette, sizeof(tjs_uint) * DEFAULT_PALETTE_COUNT);
    }
}

tTVPBitmap::~tTVPBitmap()
{
    delete[] static_cast<tjs_uint8 *>(Bits);
    delete BitmapInfo;
    delete[] Palette;
    Bits = nullptr;
    BitmapInfo = nullptr;
    Palette = nullptr;
}

void tTVPBitmap::Allocate(tjs_uint width, tjs_uint height, tjs_uint bpp)
{
    ValidateBitmapSize(width, height, bpp);
    std::unique_ptr<BitmapInfomation> info(
        new BitmapInfomation(width, height, static_cast<int>(bpp))
    );
    std::unique_ptr<tjs_uint8[]> bits(new tjs_uint8[info->GetImageSize()]());
    std::unique_ptr<tjs_uint[]> palette;
    if (bpp == 8) palette.reset(new tjs_uint[DEFAULT_PALETTE_COUNT]());

    delete[] static_cast<tjs_uint8 *>(Bits);
    delete BitmapInfo;
    delete[] Palette;
    BitmapInfo = info.release();
    Bits = bits.release();
    Palette = palette.release();
    Width = static_cast<tjs_int>(width);
    Height = static_cast<tjs_int>(height);
    PitchBytes = BitmapInfo->GetPitchBytes();
    PitchStep = -PitchBytes;
    ActualPalCount = bpp == 8 ? DEFAULT_PALETTE_COUNT : 0;
}

void *tTVPBitmap::GetScanLine(tjs_uint line) const
{
    if (line >= static_cast<tjs_uint>(Height)) {
        throw std::out_of_range("Android TVP bitmap scanline is out of range");
    }
    // Keep KiriKiriZ's historical bottom-up row convention.
    return static_cast<tjs_uint8 *>(Bits) +
        static_cast<size_t>(Height - line - 1) * static_cast<size_t>(PitchBytes);
}

void tTVPBitmap::SetPaletteCount(tjs_uint count)
{
    if (!Is8bit()) throw std::invalid_argument("Palette is only valid on 8bpp bitmaps");
    if (count > DEFAULT_PALETTE_COUNT) throw std::out_of_range("Palette count exceeds 256 entries");
    ActualPalCount = static_cast<tjs_int>(count);
}

tTVPNativeBaseBitmap::tTVPNativeBaseBitmap(tjs_uint width, tjs_uint height, tjs_uint bpp)
    : Font(), FontChanged(true), GlobalFontState(-1), PrerenderedFont(nullptr),
      AscentOfsX(0), AscentOfsY(0), RadianAngle(0.0), FontHash(0),
      TextWidth(0), TextHeight(0), CachedText(), Bitmap(new tTVPBitmap(width, height, bpp))
{
    Font.Height = 16;
    Font.Flags = 0;
    Font.Angle = 0;
    Font.Face = ttstr(TJS_W("sans-serif"));
}

tTVPNativeBaseBitmap::tTVPNativeBaseBitmap(const tTVPNativeBaseBitmap &other)
    : Font(other.Font), FontChanged(true), GlobalFontState(-1), PrerenderedFont(nullptr),
      AscentOfsX(0), AscentOfsY(0), RadianAngle(0.0), FontHash(0),
      TextWidth(0), TextHeight(0), CachedText(), Bitmap(other.Bitmap)
{
    Bitmap->AddRef();
}

tTVPNativeBaseBitmap::~tTVPNativeBaseBitmap()
{
    if (Bitmap) Bitmap->Release();
    Bitmap = nullptr;
    // Android text uses the host's system font renderer; no separate font handle
    // is held by this bitmap backend.
    PrerenderedFont = nullptr;
}

tjs_uint tTVPNativeBaseBitmap::GetWidth() const { return Bitmap->GetWidth(); }
void tTVPNativeBaseBitmap::SetWidth(tjs_uint width) { SetSize(width, GetHeight()); }
tjs_uint tTVPNativeBaseBitmap::GetHeight() const { return Bitmap->GetHeight(); }
void tTVPNativeBaseBitmap::SetHeight(tjs_uint height) { SetSize(GetWidth(), height); }

void tTVPNativeBaseBitmap::SetSize(tjs_uint width, tjs_uint height, bool keepimage)
{
    if (GetWidth() == width && GetHeight() == height) return;
    tTVPBitmap *replacement = new tTVPBitmap(width, height, GetBPP());
    if (keepimage) {
        const tjs_int bytesPerPixel = Bitmap->Is32bit() ? 4 : 1;
        const tjs_int copyWidth = static_cast<tjs_int>(
            std::min(width, Bitmap->GetWidth())
        );
        const tjs_int copyHeight = static_cast<tjs_int>(
            std::min(height, Bitmap->GetHeight())
        );
        for (tjs_int row = 0; row < copyHeight; ++row) {
            std::memcpy(
                replacement->GetScanLine(static_cast<tjs_uint>(row)),
                Bitmap->GetScanLine(static_cast<tjs_uint>(row)),
                static_cast<size_t>(copyWidth) * static_cast<size_t>(bytesPerPixel)
            );
        }
        if (replacement->Is8bit() && Bitmap->GetPalette() && replacement->GetPalette()) {
            std::memcpy(replacement->GetPalette(), Bitmap->GetPalette(),
                        sizeof(tjs_uint) * tTVPBitmap::DEFAULT_PALETTE_COUNT);
            replacement->SetPaletteCount(Bitmap->GetPaletteCount());
        }
    }
    Bitmap->Release();
    Bitmap = replacement;
    FontChanged = true;
}

void tTVPNativeBaseBitmap::SetSizeAndImageBuffer(tjs_uint width, tjs_uint height, void *bits)
{
    tTVPBitmap *replacement = new tTVPBitmap(width, height, GetBPP(), bits);
    Bitmap->Release();
    Bitmap = replacement;
    FontChanged = true;
}

tjs_uint tTVPNativeBaseBitmap::GetBPP() const { return Bitmap->GetBPP(); }
bool tTVPNativeBaseBitmap::Is32BPP() const { return Bitmap->Is32bit(); }
bool tTVPNativeBaseBitmap::Is8BPP() const { return Bitmap->Is8bit(); }

bool tTVPNativeBaseBitmap::Assign(const tTVPNativeBaseBitmap &other)
{
    if (this == &other) return true;
    other.Bitmap->AddRef();
    Bitmap->Release();
    Bitmap = other.Bitmap;
    Font = other.Font;
    FontChanged = true;
    CachedText.Clear();
    return true;
}

bool tTVPNativeBaseBitmap::AssignBitmap(const tTVPNativeBaseBitmap &other)
{
    if (this == &other) return true;
    other.Bitmap->AddRef();
    Bitmap->Release();
    Bitmap = other.Bitmap;
    FontChanged = true;
    CachedText.Clear();
    return true;
}

const void *tTVPNativeBaseBitmap::GetScanLine(tjs_uint line) const
{
    return Bitmap->GetScanLine(line);
}

void *tTVPNativeBaseBitmap::GetScanLineForWrite(tjs_uint line)
{
    Independ();
    return Bitmap->GetScanLine(line);
}

tjs_int tTVPNativeBaseBitmap::GetPitchBytes() const
{
    return Bitmap->GetBitmapInfomation()->GetPitchBytes();
}

void tTVPNativeBaseBitmap::Independ()
{
    if (Bitmap->IsIndependent()) return;
    tTVPBitmap *copy = new tTVPBitmap(*Bitmap);
    Bitmap->Release();
    Bitmap = copy;
}

void tTVPNativeBaseBitmap::IndependNoCopy()
{
    if (Bitmap->IsIndependent()) return;
    tTVPBitmap *replacement = new tTVPBitmap(GetWidth(), GetHeight(), GetBPP());
    Bitmap->Release();
    Bitmap = replacement;
}

void tTVPNativeBaseBitmap::Recreate()
{
    Recreate(GetWidth(), GetHeight(), GetBPP());
}

void tTVPNativeBaseBitmap::Recreate(tjs_uint width, tjs_uint height, tjs_uint bpp)
{
    tTVPBitmap *replacement = new tTVPBitmap(width, height, bpp);
    Bitmap->Release();
    Bitmap = replacement;
    FontChanged = true;
    CachedText.Clear();
}

tjs_uint tTVPNativeBaseBitmap::GetPalette(tjs_uint index) const
{
    if (!Bitmap->GetPalette() || index >= tTVPBitmap::DEFAULT_PALETTE_COUNT) return 0;
    return Bitmap->GetPalette()[index];
}

void tTVPNativeBaseBitmap::SetPalette(tjs_uint index, tjs_uint color)
{
    if (!Bitmap->GetPalette() || index >= tTVPBitmap::DEFAULT_PALETTE_COUNT) return;
    Independ();
    Bitmap->GetPalette()[index] = color;
}

void tTVPNativeBaseBitmap::SetFont(const tTVPFont &font)
{
    Font = font;
    FontChanged = true;
    CachedText.Clear();
}

void tTVPNativeBaseBitmap::GetFontList(tjs_uint32 flags, std::vector<ttstr> &list)
{
    (void)flags;
    list.clear();
    list.emplace_back(TJS_W("sans-serif"));
}

void tTVPNativeBaseBitmap::MapPrerenderedFont(const ttstr &storage)
{
    (void)storage;
}

void tTVPNativeBaseBitmap::UnmapPrerenderedFont()
{
}

void tTVPNativeBaseBitmap::ApplyFont()
{
    FontChanged = false;
    if (Font.Height <= 0) Font.Height = 16;
}

void tTVPNativeBaseBitmap::DrawTextSingle(
    const tTVPRect &destrect, tjs_int x, tjs_int y, const ttstr &text,
    tjs_uint32 color, tTVPBBBltMethod bltmode, tjs_int opa, bool holdalpha,
    bool aa, tjs_int shlevel, tjs_uint32 shadowcolor, tjs_int shwidth,
    tjs_int shofsx, tjs_int shofsy, tTVPComplexRect *updaterects
) {
    (void)destrect; (void)x; (void)y; (void)text; (void)color; (void)bltmode;
    (void)opa; (void)holdalpha; (void)aa; (void)shlevel; (void)shadowcolor;
    (void)shwidth; (void)shofsx; (void)shofsy; (void)updaterects;
    ApplyFont();
}

void tTVPNativeBaseBitmap::DrawTextMultiple(
    const tTVPRect &destrect, tjs_int x, tjs_int y, const ttstr &text,
    tjs_uint32 color, tTVPBBBltMethod bltmode, tjs_int opa, bool holdalpha,
    bool aa, tjs_int shlevel, tjs_uint32 shadowcolor, tjs_int shwidth,
    tjs_int shofsx, tjs_int shofsy, tTVPComplexRect *updaterects
) {
    (void)destrect; (void)x; (void)y; (void)text; (void)color; (void)bltmode;
    (void)opa; (void)holdalpha; (void)aa; (void)shlevel; (void)shadowcolor;
    (void)shwidth; (void)shofsx; (void)shofsy; (void)updaterects;
    ApplyFont();
}

void tTVPNativeBaseBitmap::DrawGlyph(
    iTJSDispatch2 *glyph, const tTVPRect &destrect, tjs_int x, tjs_int y,
    tjs_uint32 color, tTVPBBBltMethod bltmode, tjs_int opa, bool holdalpha,
    bool aa, tjs_int shlevel, tjs_uint32 shadowcolor, tjs_int shwidth,
    tjs_int shofsx, tjs_int shofsy, tTVPComplexRect *updaterects
) {
    (void)glyph; (void)destrect; (void)x; (void)y; (void)color; (void)bltmode;
    (void)opa; (void)holdalpha; (void)aa; (void)shlevel; (void)shadowcolor;
    (void)shwidth; (void)shofsx; (void)shofsy; (void)updaterects;
}

void tTVPNativeBaseBitmap::GetTextSize(const ttstr &text)
{
    ApplyFont();
    const tjs_int fontHeight = std::max<tjs_int>(1, Font.Height);
    TextWidth = static_cast<tjs_int>(text.GetLen()) * std::max<tjs_int>(1, fontHeight * 3 / 5);
    TextHeight = fontHeight;
    CachedText = text;
}

tjs_int tTVPNativeBaseBitmap::GetTextWidth(const ttstr &text)
{
    if (CachedText != text) GetTextSize(text);
    return TextWidth;
}

tjs_int tTVPNativeBaseBitmap::GetTextHeight(const ttstr &text)
{
    if (CachedText != text) GetTextSize(text);
    return TextHeight;
}

double tTVPNativeBaseBitmap::GetEscWidthX(const ttstr &text) { return GetTextWidth(text); }
double tTVPNativeBaseBitmap::GetEscWidthY(const ttstr &text) { (void)text; return 0.0; }
double tTVPNativeBaseBitmap::GetEscHeightX(const ttstr &text) { (void)text; return 0.0; }
double tTVPNativeBaseBitmap::GetEscHeightY(const ttstr &text) { return GetTextHeight(text); }

void tTVPNativeBaseBitmap::GetFontGlyphDrawRect(const ttstr &text, tTVPRect &area)
{
    area.left = 0;
    area.top = 0;
    area.right = GetTextWidth(text);
    area.bottom = GetTextHeight(text);
}

void TVPSetFontCacheForLowMem()
{
}

// SPDX-License-Identifier: BSD-3-Clause

#include "tjsCommHead.h"
#include "BitmapInfomation.h"

#include <stdexcept>

BitmapInfomation::BitmapInfomation(tjs_uint width, tjs_uint height, int bpp)
    : width_(width), height_(height), pitch_(0), bpp_(bpp)
{
    if (width == 0 || height == 0 || width > 8192 || height > 8192 ||
        (bpp != 8 && bpp != 32)) {
        throw std::invalid_argument("Unsupported Android TVP bitmap dimensions or depth");
    }
    const tjs_uint bytesPerPixel = static_cast<tjs_uint>(bpp / 8);
    const tjs_uint64 rawPitch = static_cast<tjs_uint64>(width) * bytesPerPixel;
    const tjs_uint64 alignedPitch = (rawPitch + 3ULL) & ~3ULL;
    const tjs_uint64 total = alignedPitch * height;
    if (total > 64ULL * 1024ULL * 1024ULL || alignedPitch > 0x7fffffffULL) {
        throw std::length_error("Android TVP bitmap exceeds the allocation limit");
    }
    pitch_ = static_cast<tjs_uint>(alignedPitch);
}

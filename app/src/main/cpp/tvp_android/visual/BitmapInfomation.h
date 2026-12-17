// SPDX-License-Identifier: BSD-3-Clause
// Android equivalent of KiriKiriZ's platform BitmapInfomation contract.

#ifndef RAMEN_TVP_ANDROID_BITMAP_INFORMATION_H
#define RAMEN_TVP_ANDROID_BITMAP_INFORMATION_H

#include <cstdint>
#include <cstring>

class BitmapInfomation {
public:
    BitmapInfomation(tjs_uint width, tjs_uint height, int bpp);
    ~BitmapInfomation() = default;

    BitmapInfomation(const BitmapInfomation &) = default;
    BitmapInfomation &operator=(const BitmapInfomation &) = default;

    unsigned int GetBPP() const { return static_cast<unsigned int>(bpp_); }
    bool Is32bit() const { return bpp_ == 32; }
    bool Is8bit() const { return bpp_ == 8; }
    int GetWidth() const { return static_cast<int>(width_); }
    int GetHeight() const { return static_cast<int>(height_); }
    tjs_uint GetImageSize() const { return static_cast<tjs_uint>(pitch_ * height_); }
    int GetPitchBytes() const { return static_cast<int>(pitch_); }

private:
    tjs_uint width_;
    tjs_uint height_;
    tjs_uint pitch_;
    int bpp_;
};

#endif

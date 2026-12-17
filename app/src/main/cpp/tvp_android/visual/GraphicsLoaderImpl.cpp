// SPDX-License-Identifier: BSD-3-Clause
// Android image loading bridge used by the original KiriKiriZ LayerIntf::LoadImages.
// PNG/JPEG use stb_image (Public Domain/MIT); TLG uses the upstream TLG decoder.

#include "tjsCommHead.h"
#include "GraphicsLoaderIntf.h"
#include "LayerBitmapIntf.h"
#include "StorageIntf.h"

#include <algorithm>
#include <cstdint>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

#define STBI_ONLY_PNG
#define STBI_ONLY_JPEG
#define STBI_NO_STDIO
#define STB_IMAGE_IMPLEMENTATION
#include "stb_image.h"

namespace {
constexpr size_t kMaxEncodedBytes = 64U * 1024U * 1024U;
constexpr tjs_uint64 kMaxPixels = 16ULL * 1024ULL * 1024ULL;

struct TlgDecodeContext {
    tTVPBaseBitmap *destination = nullptr;
};

void TlgSizeCallback(void *opaque, tjs_uint width, tjs_uint height)
{
    auto *context = static_cast<TlgDecodeContext *>(opaque);
    if (context == nullptr || context->destination == nullptr) {
        throw std::runtime_error("TLG decoder received an invalid destination");
    }
    if (width == 0 || height == 0 || width > 8192 || height > 8192 ||
        static_cast<tjs_uint64>(width) * height > kMaxPixels) {
        throw std::length_error("TLG image dimensions exceed Android limits");
    }
    context->destination->Recreate(width, height, 32);
}

void *TlgScanlineCallback(void *opaque, tjs_int y)
{
    auto *context = static_cast<TlgDecodeContext *>(opaque);
    if (context == nullptr || context->destination == nullptr || y < 0) return nullptr;
    if (static_cast<tjs_uint>(y) >= context->destination->GetHeight()) return nullptr;
    return context->destination->GetScanLineForWrite(static_cast<tjs_uint>(y));
}

std::vector<tjs_uint8> ReadStorage(const ttstr &name)
{
    std::unique_ptr<TJS::tTJSBinaryStream> stream(TVPCreateStream(name, TJS_BS_READ));
    if (!stream) throw std::runtime_error("Unable to open image storage");
    const tjs_uint64 size = stream->GetSize();
    if (size < 4 || size > kMaxEncodedBytes) {
        throw std::length_error("Encoded image exceeds Android decoder limits");
    }
    if (stream->Seek(0, TJS_BS_SEEK_SET) == static_cast<tjs_uint64>(-1)) {
        throw std::runtime_error("Unable to seek image storage");
    }
    std::vector<tjs_uint8> bytes(static_cast<size_t>(size));
    stream->ReadBuffer(bytes.data(), static_cast<tjs_uint>(bytes.size()));
    return bytes;
}

void DecodePngJpeg(
    tTVPBaseBitmap *destination,
    const std::vector<tjs_uint8> &encoded,
    tTVPGraphicLoadMode mode
) {
    int width = 0;
    int height = 0;
    int sourceChannels = 0;
    stbi_uc *decoded = stbi_load_from_memory(
        encoded.data(), static_cast<int>(encoded.size()),
        &width, &height, &sourceChannels, STBI_rgb_alpha
    );
    if (decoded == nullptr) {
        const char *reason = stbi_failure_reason();
        throw std::runtime_error(reason != nullptr ? reason : "Unsupported PNG/JPEG image");
    }

    try {
        if (width <= 0 || height <= 0 || width > 8192 || height > 8192 ||
            static_cast<tjs_uint64>(width) * static_cast<tjs_uint64>(height) > kMaxPixels) {
            throw std::length_error("Decoded image dimensions exceed Android limits");
        }

        const bool indexed = mode == glmPalettized || mode == glmGrayscale;
        destination->Recreate(
            static_cast<tjs_uint>(width),
            static_cast<tjs_uint>(height),
            indexed ? 8U : 32U
        );

        for (int y = 0; y < height; ++y) {
            const stbi_uc *source = decoded + static_cast<size_t>(y) *
                static_cast<size_t>(width) * 4ULL;
            auto *target = static_cast<tjs_uint8 *>(
                destination->GetScanLineForWrite(static_cast<tjs_uint>(y))
            );
            if (indexed) {
                for (int x = 0; x < width; ++x) {
                    const stbi_uc red = source[x * 4];
                    const stbi_uc green = source[x * 4 + 1];
                    const stbi_uc blue = source[x * 4 + 2];
                    target[x] = static_cast<tjs_uint8>(
                        (static_cast<unsigned int>(red) * 299U +
                         static_cast<unsigned int>(green) * 587U +
                         static_cast<unsigned int>(blue) * 114U) / 1000U
                    );
                }
            } else {
                auto *pixels = reinterpret_cast<tjs_uint32 *>(target);
                for (int x = 0; x < width; ++x) {
                    const tjs_uint32 red = source[x * 4];
                    const tjs_uint32 green = source[x * 4 + 1];
                    const tjs_uint32 blue = source[x * 4 + 2];
                    const tjs_uint32 alpha = source[x * 4 + 3];
                    // TVP stores little-endian ARGB words (BGRA byte order).
                    pixels[x] = (alpha << 24U) | (red << 16U) | (green << 8U) | blue;
                }
            }
        }

        if (indexed) {
            tjs_uint *palette = destination->GetBitmap()->GetPalette();
            if (palette != nullptr) {
                for (tjs_uint i = 0; i < 256; ++i) {
                    palette[i] = 0xFF000000U | (i << 16U) | (i << 8U) | i;
                }
                destination->GetBitmap()->SetPaletteCount(256);
            }
        }
    } catch (...) {
        stbi_image_free(decoded);
        throw;
    }
    stbi_image_free(decoded);
}
}

void TVPLoadGraphic(
    tTVPBaseBitmap *destination,
    const ttstr &storageName,
    tjs_int keyidx,
    tjs_uint desw,
    tjs_uint desh,
    tTVPGraphicLoadMode mode,
    ttstr *provincename,
    iTJSDispatch2 **metainfo
) {
    (void)keyidx;
    (void)desw;
    (void)desh;
    if (destination == nullptr) throw std::invalid_argument("TVP image destination is null");
    if (provincename != nullptr) provincename->Clear();
    if (metainfo != nullptr) *metainfo = nullptr;

    std::unique_ptr<TJS::tTJSBinaryStream> stream(TVPCreateStream(storageName, TJS_BS_READ));
    if (!stream) throw std::runtime_error("Unable to open image storage");
    const tjs_uint64 size = stream->GetSize();
    if (size < 4 || size > kMaxEncodedBytes) {
        throw std::length_error("Encoded image exceeds Android decoder limits");
    }
    if (stream->Seek(0, TJS_BS_SEEK_SET) == static_cast<tjs_uint64>(-1)) {
        throw std::runtime_error("Unable to seek image storage");
    }

    tjs_uint8 signature[3] = {};
    if (stream->ReadBuffer(signature, 3) != 3) {
        throw std::runtime_error("Truncated image header");
    }
    stream->Seek(0, TJS_BS_SEEK_SET);

    if (signature[0] == 'T' && signature[1] == 'L' && signature[2] == 'G') {
        TlgDecodeContext context{destination};
        TVPLoadTLG(
            nullptr, &context, TlgSizeCallback, TlgScanlineCallback,
            nullptr, stream.get(), keyidx, mode
        );
        return;
    }

    std::vector<tjs_uint8> encoded(static_cast<size_t>(size));
    stream->ReadBuffer(encoded.data(), static_cast<tjs_uint>(encoded.size()));
    DecodePngJpeg(destination, encoded, mode);
}

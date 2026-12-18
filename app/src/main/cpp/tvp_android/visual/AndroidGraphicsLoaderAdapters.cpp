// SPDX-License-Identifier: BSD-3-Clause
// Android image-codec adapters for the shared KiriKiriZ graphics loader.
//
// PNG and JPEG decoding use stb_image (public domain / MIT).  JXR and image
// encoding are intentionally unavailable on Android; those operations fail
// through the normal TVP error path instead of leaving unresolved symbols.

#include "tjsCommHead.h"

#include "GraphicsLoaderIntf.h"
#include "StorageIntf.h"
#include "MsgIntf.h"
#include "tjsDictionary.h"

#include <algorithm>
#include <cstdint>
#include <cstring>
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
constexpr tjs_uint64 kMaxEncodedBytes = 64ULL * 1024ULL * 1024ULL;
constexpr tjs_uint64 kMaxPixels = 16ULL * 1024ULL * 1024ULL;
constexpr int kMaxDimension = 8192;

struct StbiImageDeleter {
    void operator()(stbi_uc *image) const noexcept { stbi_image_free(image); }
};

std::vector<stbi_uc> ReadEncodedImage(tTJSBinaryStream *stream)
{
    if (stream == nullptr) {
        throw std::invalid_argument("Android image decoder received a null stream");
    }

    const tjs_uint64 size = stream->GetSize();
    if (size < 4 || size > kMaxEncodedBytes) {
        throw std::length_error("Encoded image exceeds Android decoder limits");
    }
    if (stream->Seek(0, TJS_BS_SEEK_SET) == static_cast<tjs_uint64>(-1)) {
        throw std::runtime_error("Unable to seek image stream");
    }

    std::vector<stbi_uc> bytes(static_cast<size_t>(size));
    stream->ReadBuffer(bytes.data(), static_cast<tjs_uint>(bytes.size()));
    return bytes;
}

void ThrowUnsupportedAndroidGraphic(const tjs_char *format)
{
    TVPThrowExceptionMessage(TVPUnknownGraphicFormat, ttstr(format));
}

void StoreImageDimensions(iTJSDispatch2 *dictionary, int width, int height)
{
    tTJSVariant widthValue(static_cast<tjs_int>(width));
    tTJSVariant heightValue(static_cast<tjs_int>(height));
    if (TJS_FAILED(dictionary->PropSet(
            TJS_MEMBERENSURE | TJS_IGNOREPROP,
            TJS_W("width"), nullptr, &widthValue, dictionary)) ||
        TJS_FAILED(dictionary->PropSet(
            TJS_MEMBERENSURE | TJS_IGNOREPROP,
            TJS_W("height"), nullptr, &heightValue, dictionary))) {
        dictionary->Release();
        throw std::runtime_error("Unable to create image-header dictionary");
    }
}

void LoadStbImage(
    void *callbackData,
    tTVPGraphicSizeCallback sizeCallback,
    tTVPGraphicScanLineCallback scanLineCallback,
    tTJSBinaryStream *stream,
    tTVPGraphicLoadMode mode
) {
    if (sizeCallback == nullptr || scanLineCallback == nullptr) {
        throw std::invalid_argument("Android image decoder received null callbacks");
    }
    if (mode == glmPalettized) {
        TVPThrowExceptionMessage(TVPImageLoadError,
            static_cast<const tjs_char *>(TVPUnsupportedColorModeForPalettImage));
    }

    std::vector<stbi_uc> encoded = ReadEncodedImage(stream);
    int width = 0;
    int height = 0;
    int sourceChannels = 0;
    if (stbi_info_from_memory(
            encoded.data(), static_cast<int>(encoded.size()),
            &width, &height, &sourceChannels) == 0) {
        const char *reason = stbi_failure_reason();
        throw std::runtime_error(reason != nullptr ? reason : "Invalid PNG/JPEG image");
    }
    if (width <= 0 || height <= 0 || width > kMaxDimension ||
        height > kMaxDimension ||
        static_cast<tjs_uint64>(width) * static_cast<tjs_uint64>(height) > kMaxPixels) {
        throw std::length_error("Decoded image dimensions exceed Android limits");
    }

    const int requestedChannels = mode == glmGrayscale ? STBI_grey : STBI_rgb_alpha;
    std::unique_ptr<stbi_uc, StbiImageDeleter> decoded(
        stbi_load_from_memory(
            encoded.data(), static_cast<int>(encoded.size()),
            &width, &height, &sourceChannels, requestedChannels));
    if (!decoded) {
        const char *reason = stbi_failure_reason();
        throw std::runtime_error(reason != nullptr ? reason : "Unable to decode PNG/JPEG image");
    }

    sizeCallback(callbackData, static_cast<tjs_uint>(width), static_cast<tjs_uint>(height));
    for (int y = 0; y < height; ++y) {
        void *scanline = scanLineCallback(callbackData, y);
        if (scanline == nullptr) break;

        if (mode == glmGrayscale) {
            const stbi_uc *source = decoded.get() + static_cast<size_t>(y) *
                static_cast<size_t>(width);
            std::memcpy(scanline, source, static_cast<size_t>(width));
        } else {
            const stbi_uc *source = decoded.get() + static_cast<size_t>(y) *
                static_cast<size_t>(width) * 4U;
            auto *destination = static_cast<tjs_uint32 *>(scanline);
            for (int x = 0; x < width; ++x) {
                const tjs_uint32 red = source[x * 4];
                const tjs_uint32 green = source[x * 4 + 1];
                const tjs_uint32 blue = source[x * 4 + 2];
                const tjs_uint32 alpha = source[x * 4 + 3];
                destination[x] = (alpha << 24U) | (red << 16U) |
                                 (green << 8U) | blue;
            }
        }
        scanLineCallback(callbackData, -1);
    }
}

void LoadStbHeader(tTJSBinaryStream *stream, iTJSDispatch2 **result)
{
    if (result == nullptr) return;
    *result = nullptr;

    const std::vector<stbi_uc> encoded = ReadEncodedImage(stream);
    int width = 0;
    int height = 0;
    int channels = 0;
    if (stbi_info_from_memory(
            encoded.data(), static_cast<int>(encoded.size()),
            &width, &height, &channels) == 0 ||
        width <= 0 || height <= 0 || width > kMaxDimension ||
        height > kMaxDimension ||
        static_cast<tjs_uint64>(width) * static_cast<tjs_uint64>(height) > kMaxPixels) {
        ThrowUnsupportedAndroidGraphic(TJS_W("invalid PNG/JPEG image header"));
    }

    iTJSDispatch2 *dictionary = TJS::TJSCreateDictionaryObject();
    if (dictionary == nullptr) {
        throw std::runtime_error("Unable to allocate image-header dictionary");
    }
    StoreImageDimensions(dictionary, width, height);
    *result = dictionary;
}

void ThrowUnsupportedSave(const ttstr &mode)
{
    TVPThrowExceptionMessage(TVPUnknownGraphicFormat, mode);
}
} // namespace

// The shared interface owns format dispatch. Keep its non-plugin operations
// available while deliberately rejecting desktop-only plugin adapters.
void tTVPGraphicHandlerType::Load(
    void *formatData,
    void *callbackData,
    tTVPGraphicSizeCallback sizeCallback,
    tTVPGraphicScanLineCallback scanLineCallback,
    tTVPMetaInfoPushCallback metaInfoPushCallback,
    tTJSBinaryStream *source,
    tjs_int32 keyIndex,
    tTVPGraphicLoadMode mode
) {
    if (IsPlugin || LoadHandler == nullptr) {
        ThrowUnsupportedAndroidGraphic(TJS_W("plugin graphic handler"));
    }
    LoadHandler(formatData, callbackData, sizeCallback, scanLineCallback,
                metaInfoPushCallback, source, keyIndex, mode);
}

void tTVPGraphicHandlerType::Save(
    const ttstr &storageName,
    const ttstr &mode,
    const tTVPBaseBitmap *image,
    iTJSDispatch2 *meta
) {
    if (IsPlugin || SaveHandler == nullptr) ThrowUnsupportedSave(mode);
    std::unique_ptr<tTJSBinaryStream> stream(
        TVPCreateStream(TVPNormalizeStorageName(storageName), TJS_BS_WRITE));
    if (!stream) throw std::runtime_error("Unable to create image output stream");
    SaveHandler(FormatData, stream.get(), image, mode, meta);
}

void tTVPGraphicHandlerType::Header(tTJSBinaryStream *source, iTJSDispatch2 **dictionary)
{
    if (IsPlugin || HeaderHandler == nullptr) {
        ThrowUnsupportedAndroidGraphic(TJS_W("plugin image header"));
    }
    HeaderHandler(FormatData, source, dictionary);
}

void TVPLoadJPEG(
    void *formatData, void *callbackData, tTVPGraphicSizeCallback sizeCallback,
    tTVPGraphicScanLineCallback scanLineCallback, tTVPMetaInfoPushCallback metaInfoPushCallback,
    tTJSBinaryStream *source, tjs_int keyIndex, tTVPGraphicLoadMode mode
) {
    (void)formatData; (void)metaInfoPushCallback; (void)keyIndex;
    LoadStbImage(callbackData, sizeCallback, scanLineCallback, source, mode);
}

void TVPLoadPNG(
    void *formatData, void *callbackData, tTVPGraphicSizeCallback sizeCallback,
    tTVPGraphicScanLineCallback scanLineCallback, tTVPMetaInfoPushCallback metaInfoPushCallback,
    tTJSBinaryStream *source, tjs_int keyIndex, tTVPGraphicLoadMode mode
) {
    (void)formatData; (void)metaInfoPushCallback; (void)keyIndex;
    LoadStbImage(callbackData, sizeCallback, scanLineCallback, source, mode);
}

void TVPLoadHeaderJPG(void *formatData, tTJSBinaryStream *source, iTJSDispatch2 **dictionary)
{
    (void)formatData;
    LoadStbHeader(source, dictionary);
}

void TVPLoadHeaderPNG(void *formatData, tTJSBinaryStream *source, iTJSDispatch2 **dictionary)
{
    (void)formatData;
    LoadStbHeader(source, dictionary);
}

void TVPLoadJXR(
    void *formatData, void *callbackData, tTVPGraphicSizeCallback sizeCallback,
    tTVPGraphicScanLineCallback scanLineCallback, tTVPMetaInfoPushCallback metaInfoPushCallback,
    tTJSBinaryStream *source, tjs_int keyIndex, tTVPGraphicLoadMode mode
) {
    (void)formatData; (void)callbackData; (void)sizeCallback; (void)scanLineCallback;
    (void)metaInfoPushCallback; (void)source; (void)keyIndex; (void)mode;
    ThrowUnsupportedAndroidGraphic(TJS_W("JPEG XR"));
}

void TVPLoadHeaderJXR(void *formatData, tTJSBinaryStream *source, iTJSDispatch2 **dictionary)
{
    (void)formatData; (void)source;
    if (dictionary != nullptr) *dictionary = nullptr;
    ThrowUnsupportedAndroidGraphic(TJS_W("JPEG XR"));
}

void TVPSaveAsJPG(
    void *formatData, tTJSBinaryStream *destination, const tTVPBaseBitmap *image,
    const ttstr &mode, iTJSDispatch2 *meta
) {
    (void)formatData; (void)destination; (void)image; (void)meta;
    ThrowUnsupportedSave(mode);
}

void TVPSaveAsPNG(
    void *formatData, tTJSBinaryStream *destination, const tTVPBaseBitmap *image,
    const ttstr &mode, iTJSDispatch2 *meta
) {
    (void)formatData; (void)destination; (void)image; (void)meta;
    ThrowUnsupportedSave(mode);
}

void TVPSaveAsJXR(
    void *formatData, tTJSBinaryStream *destination, const tTVPBaseBitmap *image,
    const ttstr &mode, iTJSDispatch2 *meta
) {
    (void)formatData; (void)destination; (void)image; (void)meta;
    ThrowUnsupportedSave(mode);
}

void TVPSaveAsTLG(
    void *formatData, tTJSBinaryStream *destination, const tTVPBaseBitmap *image,
    const ttstr &mode, iTJSDispatch2 *meta
) {
    (void)formatData; (void)destination; (void)image; (void)meta;
    ThrowUnsupportedSave(mode);
}

bool TVPAcceptSaveAsJPG(void *formatData, const ttstr &type, iTJSDispatch2 **dictionary)
{
    (void)formatData; (void)type; (void)dictionary;
    return false;
}

bool TVPAcceptSaveAsPNG(void *formatData, const ttstr &type, iTJSDispatch2 **dictionary)
{
    (void)formatData; (void)type; (void)dictionary;
    return false;
}

bool TVPAcceptSaveAsJXR(void *formatData, const ttstr &type, iTJSDispatch2 **dictionary)
{
    (void)formatData; (void)type; (void)dictionary;
    return false;
}

bool TVPAcceptSaveAsTLG(void *formatData, const ttstr &type, iTJSDispatch2 **dictionary)
{
    (void)formatData; (void)type; (void)dictionary;
    return false;
}

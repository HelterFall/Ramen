// SPDX-License-Identifier: BSD-3-Clause
// Native bitmap transfer from tTVPLayerManager to the Android ANativeWindow host.

#include "tjsCommHead.h"
#include "BasicDrawDevice.h"
#include "AndroidTvpStubs.h"
#include "LayerIntf.h"
#include "LayerManager.h"

#include <algorithm>
#include <cstring>
#include <limits>
#include <stdexcept>

namespace {
constexpr tjs_uint64 kMaxFrameBytes = 64ULL * 1024ULL * 1024ULL;
}

tTVPBasicDrawDevice::tTVPBasicDrawDevice()
    : target_ready_(true),
      frame_dirty_(true),
      show_update_rect_(false),
      frame_width_(0),
      frame_height_(0)
{
}

tTVPBasicDrawDevice::~tTVPBasicDrawDevice() = default;

void TJS_INTF_METHOD tTVPBasicDrawDevice::SetTargetWindow(HWND wnd, bool is_main)
{
    (void)is_main;
    target_ready_ = true;
    if (wnd == nullptr) frame_dirty_ = true;
    EnsureFrameSize();
}

void TJS_INTF_METHOD tTVPBasicDrawDevice::SetDestRectangle(const tTVPRect &rect)
{
    inherited::SetDestRectangle(rect);
    frame_dirty_ = true;
}

void TJS_INTF_METHOD tTVPBasicDrawDevice::NotifyLayerResize(iTVPLayerManager *manager)
{
    inherited::NotifyLayerResize(manager);
    EnsureFrameSize();
    frame_dirty_ = true;
}

void tTVPBasicDrawDevice::EnsureFrameSize()
{
    tjs_int width = 0;
    tjs_int height = 0;
    GetSrcSize(width, height);
    if (width <= 0 || height <= 0 || width > 8192 || height > 8192) return;
    const tjs_uint64 bytes = static_cast<tjs_uint64>(width) *
                             static_cast<tjs_uint64>(height) * 4ULL;
    if (bytes > kMaxFrameBytes) return;
    if (width == frame_width_ && height == frame_height_ &&
        frame_bgra_.size() == static_cast<size_t>(bytes)) return;

    frame_width_ = width;
    frame_height_ = height;
    frame_bgra_.assign(static_cast<size_t>(bytes), 0);
    frame_dirty_ = true;
}

void tTVPBasicDrawDevice::ClearFrame()
{
    std::fill(frame_bgra_.begin(), frame_bgra_.end(), static_cast<tjs_uint8>(0));
}

void TJS_INTF_METHOD tTVPBasicDrawDevice::StartBitmapCompletion(iTVPLayerManager *manager)
{
    (void)manager;
    EnsureFrameSize();
}

void TJS_INTF_METHOD tTVPBasicDrawDevice::NotifyBitmapCompleted(
    iTVPLayerManager *manager,
    tjs_int x,
    tjs_int y,
    const void *bits,
    const BitmapInfomation *bitmapinfo,
    const tTVPRect &cliprect,
    tTVPLayerType type,
    tjs_int opacity
) {
    (void)manager;
    (void)type;
    (void)opacity;
    if (bits == nullptr || bitmapinfo == nullptr) return;
    if (!bitmapinfo->Is32bit()) return; // LayerManager's completed composite is expected to be 32bpp.
    EnsureFrameSize();
    if (frame_width_ <= 0 || frame_height_ <= 0) return;

    const tjs_int src_width = bitmapinfo->GetWidth();
    const tjs_int src_height = bitmapinfo->GetHeight();
    const tjs_int src_pitch = bitmapinfo->GetPitchBytes();
    if (src_width <= 0 || src_height <= 0 || src_pitch < src_width * 4) return;

    const tjs_int left = std::max<tjs_int>(0, cliprect.left);
    const tjs_int top = std::max<tjs_int>(0, cliprect.top);
    const tjs_int right = std::min<tjs_int>(src_width, cliprect.right);
    const tjs_int bottom = std::min<tjs_int>(src_height, cliprect.bottom);
    if (right <= left || bottom <= top) return;

    const tjs_int dst_left = x + left;
    const tjs_int dst_top = y + top;
    const tjs_int copy_width = right - left;
    const tjs_int copy_height = bottom - top;
    if (dst_left < 0 || dst_top < 0 ||
        dst_left + copy_width > frame_width_ ||
        dst_top + copy_height > frame_height_) return;

    const auto *source = static_cast<const tjs_uint8 *>(bits);
    for (tjs_int row = 0; row < copy_height; ++row) {
        // TVP bitmap storage is bottom-up: GetBits() points at the physical
        // first row, while image-space y=0 is at the highest address.
        const tjs_int source_y = src_height - (top + row) - 1;
        const tjs_uint8 *src = source +
            static_cast<size_t>(source_y) * static_cast<size_t>(src_pitch) +
            static_cast<size_t>(left) * 4ULL;
        tjs_uint8 *dst = frame_bgra_.data() +
            (static_cast<size_t>(dst_top + row) * static_cast<size_t>(frame_width_) +
             static_cast<size_t>(dst_left)) * 4ULL;
        std::memcpy(dst, src, static_cast<size_t>(copy_width) * 4ULL);
    }
    frame_dirty_ = true;
}

void TJS_INTF_METHOD tTVPBasicDrawDevice::EndBitmapCompletion(iTVPLayerManager *manager)
{
    (void)manager;
    frame_dirty_ = true;
}

void TJS_INTF_METHOD tTVPBasicDrawDevice::Show()
{
    if (!target_ready_ || frame_width_ <= 0 || frame_height_ <= 0 || frame_bgra_.empty()) return;
    if (!frame_dirty_) return;
    const auto result = TVPAndroidPlatformCommand(
        "present-frame", 0, 0, frame_width_, frame_height_, 0, 0, 0,
        ttstr(), frame_bgra_.data(), frame_bgra_.size()
    );
    if (result != 0) frame_dirty_ = false;
}

bool TJS_INTF_METHOD tTVPBasicDrawDevice::WaitForVBlank(
    tjs_int *in_vblank, tjs_int *delayed
) {
    if (in_vblank) *in_vblank = 0;
    if (delayed) *delayed = 0;
    return false;
}

void TJS_INTF_METHOD tTVPBasicDrawDevice::SetShowUpdateRect(bool value)
{
    show_update_rect_ = value;
}

bool TJS_INTF_METHOD tTVPBasicDrawDevice::SwitchToFullScreen(
    HWND window, tjs_uint width, tjs_uint height, tjs_uint bpp,
    tjs_uint color, bool change_resolution
) {
    (void)window; (void)width; (void)height; (void)bpp;
    (void)color; (void)change_resolution;
    return false;
}

void TJS_INTF_METHOD tTVPBasicDrawDevice::RevertFromFullScreen(
    HWND window, tjs_uint width, tjs_uint height, tjs_uint bpp, tjs_uint color
) {
    (void)window; (void)width; (void)height; (void)bpp; (void)color;
}

tTJSNI_BasicDrawDevice::tTJSNI_BasicDrawDevice()
    : Device(new tTVPBasicDrawDevice())
{
}

tTJSNI_BasicDrawDevice::~tTJSNI_BasicDrawDevice()
{
    if (Device) {
        Device->Destruct();
        Device = nullptr;
    }
}

tjs_error TJS_INTF_METHOD tTJSNI_BasicDrawDevice::Construct(
    tjs_int numparams, tTJSVariant **param, iTJSDispatch2 *tjs_obj
) {
    (void)numparams; (void)param; (void)tjs_obj;
    return TJS_S_OK;
}

void TJS_INTF_METHOD tTJSNI_BasicDrawDevice::Invalidate()
{
    if (Device) {
        Device->Destruct();
        Device = nullptr;
    }
}

tjs_uint32 tTJSNC_BasicDrawDevice::ClassID = static_cast<tjs_uint32>(-1);

tTJSNC_BasicDrawDevice::tTJSNC_BasicDrawDevice()
    : tTJSNativeClass(TJS_W("BasicDrawDevice"))
{
    TJS_BEGIN_NATIVE_MEMBERS(BasicDrawDevice)
    TJS_DECL_EMPTY_FINALIZE_METHOD

    TJS_BEGIN_NATIVE_CONSTRUCTOR_DECL(_this, tTJSNI_BasicDrawDevice, BasicDrawDevice)
    {
        return TJS_S_OK;
    }
    TJS_END_NATIVE_CONSTRUCTOR_DECL(BasicDrawDevice)

    TJS_BEGIN_NATIVE_PROP_DECL(interface)
    {
        TJS_BEGIN_NATIVE_PROP_GETTER
        {
            TJS_GET_NATIVE_INSTANCE(_this, tTJSNI_BasicDrawDevice);
            if (!_this->GetDevice()) return TJS_E_NATIVECLASSCRASH;
            *result = static_cast<tjs_int64>(
                reinterpret_cast<tjs_intptr_t>(_this->GetDevice())
            );
            return TJS_S_OK;
        }
        TJS_END_NATIVE_PROP_GETTER
        TJS_DENY_NATIVE_PROP_SETTER
    }
    TJS_END_NATIVE_PROP_DECL(interface)

    TJS_END_NATIVE_MEMBERS
}

iTJSNativeInstance *tTJSNC_BasicDrawDevice::CreateNativeInstance()
{
    return new tTJSNI_BasicDrawDevice();
}

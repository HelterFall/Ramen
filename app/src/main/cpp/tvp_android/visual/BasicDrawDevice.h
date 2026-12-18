// SPDX-License-Identifier: BSD-3-Clause
// Surface-backed Android implementation of KiriKiriZ's BasicDrawDevice contract.

#ifndef RAMEN_TVP_ANDROID_BASIC_DRAW_DEVICE_H
#define RAMEN_TVP_ANDROID_BASIC_DRAW_DEVICE_H

#include "DrawDevice.h"

#include <cstdint>
#include <vector>

class tTVPBasicDrawDevice : public tTVPDrawDevice {
    using inherited = tTVPDrawDevice;

public:
    tTVPBasicDrawDevice();

    void TJS_INTF_METHOD SetTargetWindow(HWND wnd, bool is_main) override;
    void TJS_INTF_METHOD SetDestRectangle(const tTVPRect &rect) override;
    void TJS_INTF_METHOD NotifyLayerResize(iTVPLayerManager *manager) override;

    void TJS_INTF_METHOD Show() override;
    bool TJS_INTF_METHOD WaitForVBlank(tjs_int *in_vblank, tjs_int *delayed) override;

    void TJS_INTF_METHOD StartBitmapCompletion(iTVPLayerManager *manager) override;
    void TJS_INTF_METHOD NotifyBitmapCompleted(
        iTVPLayerManager *manager, tjs_int x, tjs_int y, const void *bits,
        const BitmapInfomation *bitmapinfo, const tTVPRect &cliprect,
        tTVPLayerType type, tjs_int opacity
    ) override;
    void TJS_INTF_METHOD EndBitmapCompletion(iTVPLayerManager *manager) override;

    void TJS_INTF_METHOD SetShowUpdateRect(bool value) override;
    bool TJS_INTF_METHOD SwitchToFullScreen(
        HWND window, tjs_uint width, tjs_uint height, tjs_uint bpp,
        tjs_uint color, bool change_resolution
    ) override;
    void TJS_INTF_METHOD RevertFromFullScreen(
        HWND window, tjs_uint width, tjs_uint height, tjs_uint bpp, tjs_uint color
    ) override;

private:
    ~tTVPBasicDrawDevice() override;
    void EnsureFrameSize();
    void ClearFrame();

    bool target_ready_;
    bool frame_dirty_;
    bool show_update_rect_;
    tjs_int frame_width_;
    tjs_int frame_height_;
    std::vector<tjs_uint8> frame_bgra_;
};

class tTJSNI_BasicDrawDevice : public tTJSNativeInstance {
    using inherited = tTJSNativeInstance;
    tTVPBasicDrawDevice *Device;

public:
    tTJSNI_BasicDrawDevice();
    ~tTJSNI_BasicDrawDevice() override;
    tjs_error TJS_INTF_METHOD Construct(
        tjs_int numparams, tTJSVariant **param, iTJSDispatch2 *tjs_obj
    ) override;
    void TJS_INTF_METHOD Invalidate() override;
    tTVPBasicDrawDevice *GetDevice() const { return Device; }
};

class tTJSNC_BasicDrawDevice : public tTJSNativeClass {
public:
    tTJSNC_BasicDrawDevice();
    static tjs_uint32 ClassID;
private:
    iTJSNativeInstance *CreateNativeInstance() override;
};

#endif

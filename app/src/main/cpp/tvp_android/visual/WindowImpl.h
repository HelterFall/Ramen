// SPDX-License-Identifier: BSD-3-Clause
// Minimal Android implementation contract for the common KiriKiriZ WindowIntf.

#ifndef RAMEN_TVP_ANDROID_WINDOW_IMPL_H
#define RAMEN_TVP_ANDROID_WINDOW_IMPL_H

#include <algorithm>
#include "WindowIntf.h"

class tTJSNI_Window : public tTJSNI_BaseWindow {
public:
    tTJSNI_Window();
    ~tTJSNI_Window() override;

    tjs_error TJS_INTF_METHOD Construct(
        tjs_int numparams, tTJSVariant **param, iTJSDispatch2 *tjs_obj
    ) override;
    void TJS_INTF_METHOD Invalidate() override;

    bool GetWindowActive() override { return active_; }
    void ResetDrawDevice() override;
    void PostInputEvent(const ttstr &name, iTJSDispatch2 *params);
    bool CanDeliverEvents() const override { return active_ && Owner != nullptr; }
    tTVPImeMode GetDefaultImeMode() const override { return default_ime_mode_; }
    void UpdateVSyncThread() override {}

    void SetDefaultMouseCursor() override;
    void SetMouseCursor(tjs_int cursor) override;
    void GetCursorPos(tjs_int &x, tjs_int &y) override;
    void SetCursorPos(tjs_int x, tjs_int y) override;
    void WindowReleaseCapture() override;
    void SetHintText(iTJSDispatch2 *sender, const ttstr &text) override;
    void SetAttentionPoint(tTJSNI_BaseLayer *layer, tjs_int x, tjs_int y) override;
    void DisableAttentionPoint() override;
    void SetImeMode(tTVPImeMode mode) override;
    void ResetImeMode() override;

    void StartBitmapCompletion(iTVPLayerManager *manager) override;
    void NotifyBitmapCompleted(
        iTVPLayerManager *manager, tjs_int x, tjs_int y, const void *bits,
        const BitmapInfomation *bitmapinfo, const tTVPRect &cliprect,
        tTVPLayerType type, tjs_int opacity
    ) override;
    void EndBitmapCompletion(iTVPLayerManager *manager) override;

    void SetMouseCursor(iTVPLayerManager *manager, tjs_int cursor) override;
    void GetCursorPos(iTVPLayerManager *manager, tjs_int &x, tjs_int &y) override;
    void SetCursorPos(iTVPLayerManager *manager, tjs_int x, tjs_int y) override;
    void ReleaseMouseCapture(iTVPLayerManager *manager) override;
    void SetHint(iTVPLayerManager *manager, iTJSDispatch2 *sender, const ttstr &hint) override;
    void NotifyLayerResize(iTVPLayerManager *manager) override;
    void NotifyLayerImageChange(iTVPLayerManager *manager) override;
    void SetAttentionPoint(
        iTVPLayerManager *manager, tTJSNI_BaseLayer *layer, tjs_int x, tjs_int y
    ) override;
    void DisableAttentionPoint(iTVPLayerManager *manager) override;
    void SetImeMode(iTVPLayerManager *manager, tjs_int mode) override;
    void ResetImeMode(iTVPLayerManager *manager) override;

    void Close();
    void BringToFront() {}
    void Update(tTVPUpdateType type);
    void ShowModal() { SetVisible(true); }
    void SetMaskRegion(tjs_int) {}
    void RemoveMaskRegion() {}
    void HideMouseCursor() { SetMouseCursorState(mcsHidden); }
    void OnCloseQueryCalled(bool allow);

    bool GetVisible() const { return visible_; }
    void SetVisible(bool value) { visible_ = value; if (value) Update(utEntire); }
    void GetCaption(ttstr &value) const { value = caption_; }
    void SetCaption(const ttstr &value) { caption_ = value; }

    void SetWidth(tjs_int value) { SetSize(value, height_); }
    tjs_int GetWidth() const { return width_; }
    void SetHeight(tjs_int value) { SetSize(width_, value); }
    tjs_int GetHeight() const { return height_; }
    void SetSize(tjs_int width, tjs_int height);
    void SetMinWidth(int value) { min_width_ = std::max(1, value); }
    int GetMinWidth() const { return min_width_; }
    void SetMinHeight(int value) { min_height_ = std::max(1, value); }
    int GetMinHeight() const { return min_height_; }
    void SetMinSize(int width, int height) { SetMinWidth(width); SetMinHeight(height); }
    void SetMaxWidth(int value) { max_width_ = std::max(1, value); }
    int GetMaxWidth() const { return max_width_; }
    void SetMaxHeight(int value) { max_height_ = std::max(1, value); }
    int GetMaxHeight() const { return max_height_; }
    void SetMaxSize(int width, int height) { SetMaxWidth(width); SetMaxHeight(height); }

    void SetLeft(tjs_int value) { left_ = value; }
    tjs_int GetLeft() const { return left_; }
    void SetTop(tjs_int value) { top_ = value; }
    tjs_int GetTop() const { return top_; }
    void SetPosition(tjs_int left, tjs_int top) { left_ = left; top_ = top; }

    void SetInnerWidth(tjs_int value) { SetWidth(value); }
    tjs_int GetInnerWidth() const { return width_; }
    void SetInnerHeight(tjs_int value) { SetHeight(value); }
    tjs_int GetInnerHeight() const { return height_; }
    void SetInnerSize(tjs_int width, tjs_int height) { SetSize(width, height); }

    void SetBorderStyle(tTVPBorderStyle value) { border_style_ = value; }
    tTVPBorderStyle GetBorderStyle() const { return border_style_; }
    void SetStayOnTop(bool value) { stay_on_top_ = value; }
    bool GetStayOnTop() const { return stay_on_top_; }
    void SetFullScreen(bool value) { full_screen_ = value; Update(utEntire); }
    bool GetFullScreen() const { return full_screen_; }
    void SetUseMouseKey(bool value) { use_mouse_key_ = value; }
    bool GetUseMouseKey() const { return use_mouse_key_; }
    void SetTrapKey(bool value) { trap_key_ = value; }
    bool GetTrapKey() const { return trap_key_; }
    void SetFocusable(bool value) { focusable_ = value; }
    bool GetFocusable() const { return focusable_; }
    void SetZoom(tjs_int numerator, tjs_int denominator) {
        SetZoomNumer(numerator); SetZoomDenom(denominator);
    }
    void SetZoomNumer(tjs_int value) { zoom_numer_ = std::max(1, value); }
    tjs_int GetZoomNumer() const { return zoom_numer_; }
    void SetZoomDenom(tjs_int value) { zoom_denom_ = std::max(1, value); }
    tjs_int GetZoomDenom() const { return zoom_denom_; }
    void SetDefaultImeMode(tTVPImeMode value) { default_ime_mode_ = value; }
    tTVPImeMode GetDefaultImeModeValue() const { return default_ime_mode_; }
    tTVPMouseCursorState GetMouseCursorState() const { return mouse_cursor_state_; }
    void SetMouseCursorState(tTVPMouseCursorState state) { mouse_cursor_state_ = state; }
    bool WaitForVBlank(tjs_int *in_vblank, tjs_int *delayed);

private:
    bool active_;
    bool visible_;
    bool stay_on_top_;
    bool full_screen_;
    bool use_mouse_key_;
    bool trap_key_;
    bool focusable_;
    tjs_int width_;
    tjs_int height_;
    tjs_int min_width_;
    tjs_int min_height_;
    tjs_int max_width_;
    tjs_int max_height_;
    tjs_int left_;
    tjs_int top_;
    tjs_int zoom_numer_;
    tjs_int zoom_denom_;
    tTVPBorderStyle border_style_;
    tTVPMouseCursorState mouse_cursor_state_;
    tTVPImeMode default_ime_mode_;
    ttstr caption_;
};

tTJSNativeClass *TVPCreateNativeClass_Window();
void TVPAndroidDispatchTouch(tjs_int action, tjs_real x, tjs_real y, tjs_uint32 pointerId);

#endif

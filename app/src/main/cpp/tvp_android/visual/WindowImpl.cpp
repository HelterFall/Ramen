// SPDX-License-Identifier: BSD-3-Clause
// Android platform adapter for the common KiriKiriZ WindowIntf/LTO contracts.

#include "tjsCommHead.h"
#include "WindowIntf.h"
#include "WindowImpl.h"
#include "LayerIntf.h"
#include "BasicDrawDevice.h"
#include "EventIntf.h"
#include "MsgIntf.h"
#include "AndroidTvpStubs.h"

#include <algorithm>

tTJSNI_Window::tTJSNI_Window()
    : active_(true),
      visible_(false),
      stay_on_top_(false),
      full_screen_(false),
      use_mouse_key_(true),
      trap_key_(false),
      focusable_(true),
      width_(1280),
      height_(720),
      min_width_(1),
      min_height_(1),
      max_width_(8192),
      max_height_(8192),
      left_(0),
      top_(0),
      zoom_numer_(1),
      zoom_denom_(1),
      border_style_(bsNone),
      mouse_cursor_state_(mcsVisible),
      default_ime_mode_(imDontCare)
{
}

tTJSNI_Window::~tTJSNI_Window()
{
    active_ = false;
}

tjs_error TJS_INTF_METHOD tTJSNI_Window::Construct(
    tjs_int numparams, tTJSVariant **param, iTJSDispatch2 *tjs_obj
) {
    const tjs_error status = tTJSNI_BaseWindow::Construct(numparams, param, tjs_obj);
    if (TJS_FAILED(status)) return status;

    if (numparams > 0)
        width_ = std::max<tjs_int>(1, std::min<tjs_int>(8192, static_cast<tjs_int>(*param[0])));
    if (numparams > 1)
        height_ = std::max<tjs_int>(1, std::min<tjs_int>(8192, static_cast<tjs_int>(*param[1])));

    ResetDrawDevice();
    return TJS_S_OK;
}

void TJS_INTF_METHOD tTJSNI_Window::Invalidate()
{
    if (IsMainWindow()) {
        TVPAndroidPlatformCommand(
            "destroy-native-window", 0, 0, 0, 0, 0, 0, 0, ttstr(), nullptr, 0
        );
    }
    active_ = false;
    visible_ = false;
    tTJSNI_BaseWindow::Invalidate();
}

void tTJSNI_Window::ResetDrawDevice()
{
    if (DrawDevice == nullptr) return;
    const bool isMainWindow = IsMainWindow();
    DrawDevice->SetTargetWindow(reinterpret_cast<HWND>(this), isMainWindow);
    tTVPRect destination;
    destination.left = 0;
    destination.top = 0;
    destination.right = width_;
    destination.bottom = height_;
    DrawDevice->SetDestRectangle(destination);
    if (isMainWindow) {
        TVPAndroidPlatformCommand(
            "configure-native-window", 0, 0, width_, height_, 0, 0, 0, ttstr(), nullptr, 0
        );
    }
}

void tTJSNI_Window::PostInputEvent(const ttstr &name, iTJSDispatch2 *params)
{
    if (!CanDeliverEvents()) return;

    static ttstr key_name(TJS_W("key"));
    static ttstr shift_name(TJS_W("shift"));

    enum tEventType { etUnknown, etOnKeyDown, etOnKeyUp, etOnKeyPress } type = etUnknown;
    if (name == TJS_W("onKeyDown")) {
        type = etOnKeyDown;
    } else if (name == TJS_W("onKeyUp")) {
        type = etOnKeyUp;
    } else if (name == TJS_W("onKeyPress")) {
        type = etOnKeyPress;
    }

    if (type == etUnknown)
        TVPThrowExceptionMessage(TVPSpecifiedEventNameIsUnknown, name);

    if (type == etOnKeyDown || type == etOnKeyUp) {
        if (params == nullptr)
            TVPThrowExceptionMessage(TVPSpecifiedEventNeedsParameter, name);

        tjs_uint key;
        tjs_uint32 shift = 0;
        tTJSVariant value;
        if (TJS_SUCCEEDED(params->PropGet(
                0, key_name.c_str(), key_name.GetHint(), &value, params))) {
            key = static_cast<tjs_uint>(static_cast<tjs_int>(value));
        } else {
            TVPThrowExceptionMessage(
                TVPSpecifiedEventNeedsParameter2, name, TJS_W("key"));
        }

        if (TJS_SUCCEEDED(params->PropGet(
                0, shift_name.c_str(), shift_name.GetHint(), &value, params))) {
            shift = static_cast<tjs_uint32>(static_cast<tjs_int>(value));
        }

        if (type == etOnKeyDown) {
            OnKeyDown(key, shift);
        } else {
            OnKeyUp(key, shift);
        }
        return;
    }

    if (params == nullptr)
        TVPThrowExceptionMessage(TVPSpecifiedEventNeedsParameter, name);

    tjs_uint key;
    tTJSVariant value;
    if (TJS_SUCCEEDED(params->PropGet(
            0, key_name.c_str(), key_name.GetHint(), &value, params))) {
        key = static_cast<tjs_uint>(static_cast<tjs_int>(value));
    } else {
        TVPThrowExceptionMessage(
            TVPSpecifiedEventNeedsParameter2, name, TJS_W("key"));
    }

    // Match the desktop backend's byte-sized keypress conversion.
    OnKeyPress(static_cast<tjs_char>(static_cast<char>(key)));
}

// Android counterpart of the desktop focus/window adapter.
void tTJSNI_Window::SetDefaultMouseCursor()
{
    // SurfaceView has no desktop pointer cursor.
}

void tTJSNI_Window::SetMouseCursor(tjs_int cursor)
{
    (void)cursor;
}

void tTJSNI_Window::GetCursorPos(tjs_int &x, tjs_int &y)
{
    x = 0;
    y = 0;
}

void tTJSNI_Window::SetCursorPos(tjs_int x, tjs_int y)
{
    (void)x;
    (void)y;
}

void tTJSNI_Window::WindowReleaseCapture()
{
    // Pointer capture is owned by Android View dispatch.
}

void tTJSNI_Window::SetHintText(iTJSDispatch2 *sender, const ttstr &text)
{
    (void)sender;
    OnHintChange(text, 0, 0, !text.IsEmpty());
}

void tTJSNI_Window::SetAttentionPoint(tTJSNI_BaseLayer *layer, tjs_int x, tjs_int y)
{
    if (DrawDevice) DrawDevice->SetAttentionPoint(nullptr, layer, x, y);
}

void tTJSNI_Window::DisableAttentionPoint()
{
    if (DrawDevice) DrawDevice->DisableAttentionPoint(nullptr);
}

void tTJSNI_Window::SetImeMode(tTVPImeMode mode)
{
    if (DrawDevice) DrawDevice->SetImeMode(nullptr, mode);
}

void tTJSNI_Window::ResetImeMode()
{
    if (DrawDevice) DrawDevice->ResetImeMode(nullptr);
}

// iTVPLayerTreeOwner: common LayerManager sends completed bitmap regions here.
void tTJSNI_Window::StartBitmapCompletion(iTVPLayerManager *manager)
{
    if (DrawDevice) DrawDevice->StartBitmapCompletion(manager);
}

void tTJSNI_Window::NotifyBitmapCompleted(
    iTVPLayerManager *manager,
    tjs_int x,
    tjs_int y,
    const void *bits,
    const BitmapInfomation *bitmapinfo,
    const tTVPRect &cliprect,
    tTVPLayerType type,
    tjs_int opacity
) {
    if (DrawDevice) {
        DrawDevice->NotifyBitmapCompleted(manager, x, y, bits, bitmapinfo, cliprect, type, opacity);
    }
}

void tTJSNI_Window::EndBitmapCompletion(iTVPLayerManager *manager)
{
    if (DrawDevice) DrawDevice->EndBitmapCompletion(manager);
}

void tTJSNI_Window::SetMouseCursor(iTVPLayerManager *manager, tjs_int cursor)
{
    if (DrawDevice) DrawDevice->SetMouseCursor(manager, cursor);
}

void tTJSNI_Window::GetCursorPos(iTVPLayerManager *manager, tjs_int &x, tjs_int &y)
{
    if (DrawDevice) DrawDevice->GetCursorPos(manager, x, y);
    else { x = 0; y = 0; }
}

void tTJSNI_Window::SetCursorPos(iTVPLayerManager *manager, tjs_int x, tjs_int y)
{
    if (DrawDevice) DrawDevice->SetCursorPos(manager, x, y);
}

void tTJSNI_Window::ReleaseMouseCapture(iTVPLayerManager *manager)
{
    if (DrawDevice) DrawDevice->WindowReleaseCapture(manager);
}

void tTJSNI_Window::SetHint(iTVPLayerManager *manager, iTJSDispatch2 *sender, const ttstr &hint)
{
    (void)manager;
    SetHintText(sender, hint);
}

void tTJSNI_Window::NotifyLayerResize(iTVPLayerManager *manager)
{
    if (DrawDevice) DrawDevice->NotifyLayerResize(manager);
}

void tTJSNI_Window::NotifyLayerImageChange(iTVPLayerManager *manager)
{
    if (DrawDevice) DrawDevice->NotifyLayerImageChange(manager);
}

void tTJSNI_Window::SetAttentionPoint(
    iTVPLayerManager *manager, tTJSNI_BaseLayer *layer, tjs_int x, tjs_int y
) {
    if (DrawDevice) DrawDevice->SetAttentionPoint(manager, layer, x, y);
}

void tTJSNI_Window::DisableAttentionPoint(iTVPLayerManager *manager)
{
    if (DrawDevice) DrawDevice->DisableAttentionPoint(manager);
}

void tTJSNI_Window::SetImeMode(iTVPLayerManager *manager, tjs_int mode)
{
    if (DrawDevice) DrawDevice->SetImeMode(manager, static_cast<tTVPImeMode>(mode));
}

void tTJSNI_Window::ResetImeMode(iTVPLayerManager *manager)
{
    if (DrawDevice) DrawDevice->ResetImeMode(manager);
}

void tTJSNI_Window::Close()
{
    if (!active_) return;
    OnClose();
    active_ = false;
    visible_ = false;
}

void tTJSNI_Window::Update(tTVPUpdateType type)
{
    (void)type;
    if (active_) UpdateContent();
}

void tTJSNI_Window::SetSize(tjs_int width, tjs_int height)
{
    width_ = std::max(min_width_, std::min(max_width_, width));
    height_ = std::max(min_height_, std::min(max_height_, height));
    width_ = std::min<tjs_int>(8192, width_);
    height_ = std::min<tjs_int>(8192, height_);
    ResetDrawDevice();
    NotifySrcResize();
    OnResize();
}

void tTJSNI_Window::OnCloseQueryCalled(bool allow)
{
    if (allow) Close();
}

bool tTJSNI_Window::WaitForVBlank(tjs_int *in_vblank, tjs_int *delayed)
{
    if (DrawDevice) return DrawDevice->WaitForVBlank(in_vblank, delayed);
    if (in_vblank) *in_vblank = 0;
    if (delayed) *delayed = 0;
    return false;
}

tTJSNativeInstance *tTJSNC_Window::CreateNativeInstance()
{
    return new tTJSNI_Window();
}

tTJSNativeClass *TVPCreateNativeClass_Window()
{
    return new tTJSNC_Window();
}

void TVPAndroidDispatchTouch(tjs_int action, tjs_real x, tjs_real y, tjs_uint32 pointerId)
{
    tTJSNI_Window *window = TVPMainWindow;
    if (window == nullptr || !window->CanDeliverEvents()) return;

    switch (action) {
        case 0: // ACTION_DOWN
        case 5: // ACTION_POINTER_DOWN
            window->OnTouchDown(x, y, 1.0, 1.0, pointerId);
            break;
        case 1: // ACTION_UP
        case 3: // ACTION_CANCEL
        case 6: // ACTION_POINTER_UP
            window->OnTouchUp(x, y, 1.0, 1.0, pointerId);
            break;
        case 2: // ACTION_MOVE
            window->OnTouchMove(x, y, 1.0, 1.0, pointerId);
            break;
        default:
            break;
    }
    TVPDeliverAllEvents();
}

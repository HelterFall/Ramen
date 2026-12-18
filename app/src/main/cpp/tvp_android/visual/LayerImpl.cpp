// SPDX-License-Identifier: BSD-3-Clause
// Android platform leaf for the shared KiriKiriZ LayerIntf implementation.

#include "tjsCommHead.h"
#include "LayerIntf.h"
#include "LayerImpl.h"
#include "MsgIntf.h"

tTJSNI_Layer::tTJSNI_Layer() = default;
tTJSNI_Layer::~tTJSNI_Layer() = default;

tjs_error TJS_INTF_METHOD tTJSNI_Layer::Construct(
    tjs_int numparams, tTJSVariant **param, iTJSDispatch2 *tjs_obj
) {
    return tTJSNI_BaseLayer::Construct(numparams, param, tjs_obj);
}

void TJS_INTF_METHOD tTJSNI_Layer::Invalidate()
{
    tTJSNI_BaseLayer::Invalidate();
}

tTJSNativeInstance *tTJSNC_Layer::CreateNativeInstance()
{
    return new tTJSNI_Layer();
}

tTJSNativeClass *TVPCreateNativeClass_Layer()
{
    return new tTJSNC_Layer();
}

tjs_uint32 TVPFromActualColor(tjs_uint32 color)
{
    return color & 0x00FFFFFFU;
}

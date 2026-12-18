// SPDX-License-Identifier: BSD-3-Clause
// Android platform leaf implementing the common KiriKiriZ LayerIntf contract.

#ifndef RAMEN_TVP_ANDROID_LAYER_IMPL_H
#define RAMEN_TVP_ANDROID_LAYER_IMPL_H

class tTJSNI_Layer : public tTJSNI_BaseLayer {
public:
    tTJSNI_Layer();
    ~tTJSNI_Layer() override;
    tjs_error TJS_INTF_METHOD Construct(
        tjs_int numparams, tTJSVariant **param, iTJSDispatch2 *tjs_obj
    ) override;
    void TJS_INTF_METHOD Invalidate() override;
};

#endif

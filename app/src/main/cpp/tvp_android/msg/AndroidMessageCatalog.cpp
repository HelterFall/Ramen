// SPDX-License-Identifier: BSD-3-Clause
// Android definitions for the common KiriKiriZ message catalogue.
#include "tjsCommHead.h"
#include "tjsMessage.h"

#define TVP_MSG_DECL(name, msg) TJS::tTJSMessageHolder name(TJS_W(#name), msg);
#define TVP_MSG_DECL_CONST(name, msg) TJS::tTJSMessageHolder name(TJS_W(#name), msg, false);
#define TVP_MSG_DECL_NULL(name) TJS::tTJSMessageHolder name(TJS_W(#name), TJS_W(#name), false);

#include "MsgIntfInc.h"
#include "MsgImpl.h"

#undef TVP_MSG_DECL_NULL
#undef TVP_MSG_DECL_CONST
#undef TVP_MSG_DECL

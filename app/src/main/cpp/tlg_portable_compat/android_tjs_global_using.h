#pragma once

// The legacy TVP graphics interfaces use TJS typedefs without namespace
// qualification. The Win32 project supplied this context through its PCH;
// reproduce only that compile context for the upstream TLG C++ translation units.
#include "tjsCommHead.h"
using namespace TJS;

// Legacy TVP utility headers use MAX_PATH for fixed-size diagnostic buffers.
// Android does not define the Win32 constant.
#ifndef MAX_PATH
#define MAX_PATH 4096
#endif

#pragma once

// The legacy TVP graphics interfaces use TJS typedefs without namespace
// qualification. The Win32 project supplied this context through its PCH;
// reproduce only that compile context for the upstream TLG C++ translation units.
#include "tjsCommHead.h"
using namespace TJS;

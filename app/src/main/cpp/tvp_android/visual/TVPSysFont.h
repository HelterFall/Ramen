// SPDX-License-Identifier: BSD-3-Clause
// Android declarations replacing the Win32 GDI system-font header.

#ifndef __TVP_SYS_FONT_H__
#define __TVP_SYS_FONT_H__

#include <string>
#include <vector>

extern void TVPGetAllFontList(std::vector<std::wstring> &list);
extern void TVPGetFontList(std::vector<std::wstring> &list, tjs_uint32 flags, const tTVPFont &font);
extern tjs_uint8 TVPGetCharSetFromFaceName(const tjs_char *face);

#endif

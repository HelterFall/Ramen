cmake_minimum_required(VERSION 3.22.1)
project(ramen_kirikiri_native LANGUAGES C CXX)

include(FetchContent)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(FETCHCONTENT_UPDATES_DISCONNECTED ON CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)

# Fetch the upstream engine at an immutable revision. Empty GIT_SUBMODULES is
# deliberate: no optional platform backend or third-party submodule is pulled in.
FetchContent_Declare(
    kirikiri_upstream
    GIT_REPOSITORY https://github.com/krkrz/krkrz.git
    GIT_TAG fd5c4baa6a2ef5978db1bd043634351f48667daf
    GIT_SHALLOW FALSE
    GIT_SUBMODULES ""
    GIT_SUBMODULES_RECURSE FALSE
)
FetchContent_GetProperties(kirikiri_upstream)
if(NOT kirikiri_upstream_POPULATED)
    FetchContent_Populate(kirikiri_upstream)
endif()


# The pinned legacy TJS2 sources predate C++17/libc++ on Android. Apply a small,
# deterministic source-compatibility patch to the fetched build tree only. This
# does not fork or reimplement VM logic; it repairs dependent-base lookup and
# two source-level defects in the upstream snapshot.
function(ramen_patch_upstream_file relative_path old_text new_text description)
    set(file_path "${kirikiri_upstream_SOURCE_DIR}/${relative_path}")
    file(READ "${file_path}" file_content)
    # Some pinned upstream headers are stored with CRLF line endings. Normalize
    # before exact compatibility patches so the same patch applies on Linux CI.
    string(REPLACE "\r\n" "\n" file_content "${file_content}")
    string(FIND "${file_content}" "${old_text}" found_at)
    if(found_at EQUAL -1)
        string(FIND "${file_content}" "${new_text}" already_patched_at)
        if(already_patched_at EQUAL -1)
            message(FATAL_ERROR "KiriKiriZ compatibility patch did not match ${relative_path}: ${description}")
        endif()
        return()
    endif()
    string(REPLACE "${old_text}" "${new_text}" file_content "${file_content}")
    file(WRITE "${file_path}" "${file_content}")
endfunction()

ramen_patch_upstream_file(
    "tjs2/tjsArray.cpp"
    "dsp->EnumMembers(TJS_IGNOREPROP, &tTJSVariantClosure(&callback, NULL), dsp);"
    "tTJSVariantClosure closure(&callback, NULL);\n\t\tdsp->EnumMembers(TJS_IGNOREPROP, &closure, dsp);"
    "avoid taking the address of a temporary callback closure"
)
ramen_patch_upstream_file(
    "tjs2/tjsArray.cpp"
    "stream>Write(TJS_W(\"(const) [\\n\"));"
    "stream.Write(TJS_W(\"(const) [\\n\"));"
    "correct the legacy stream member-access typo"
)
ramen_patch_upstream_file(
    "tjs2/tjsHashSearch.h"
    "if(GetCount() > MaxCount)"
    "if(this->GetCount() > MaxCount)"
    "qualify dependent-base GetCount in template methods"
)
ramen_patch_upstream_file(
    "tjs2/tjsHashSearch.h"
    "ChopLast(GetCount() - MaxCount);"
    "this->ChopLast(this->GetCount() - MaxCount);"
    "qualify dependent-base GetCount and ChopLast in template methods"
)

# The legacy dictionary code takes addresses of temporary callback closures.
# Keep each closure alive for the synchronous EnumMembers call under Clang.
ramen_patch_upstream_file(
    "tjs2/tjsDictionary.cpp"
    "dsp->EnumMembers(TJS_IGNOREPROP, &tTJSVariantClosure(&countCallback, NULL), dsp);"
    "tTJSVariantClosure countClosure(&countCallback, NULL);\n\t\tdsp->EnumMembers(TJS_IGNOREPROP, &countClosure, dsp);"
    "store the member-count callback closure in a local variable"
)
ramen_patch_upstream_file(
    "tjs2/tjsDictionary.cpp"
    "dsp->EnumMembers(TJS_IGNOREPROP, &tTJSVariantClosure(&callback, NULL), dsp);"
    "tTJSVariantClosure callbackClosure(&callback, NULL);\n\t\tdsp->EnumMembers(TJS_IGNOREPROP, &callbackClosure, dsp);"
    "store the dictionary assignment callback closure in a local variable"
)
ramen_patch_upstream_file(
    "tjs2/tjsDictionary.cpp"
    "Owner->EnumMembers(TJS_IGNOREPROP, &tTJSVariantClosure(&callback, NULL), Owner);"
    "tTJSVariantClosure callbackClosure(&callback, NULL);\n\t\tOwner->EnumMembers(TJS_IGNOREPROP, &callbackClosure, Owner);"
    "store the structured data callback closure in a local variable"
)
ramen_patch_upstream_file(
    "tjs2/tjsDictionary.cpp"
    "Owner->EnumMembers(TJS_IGNOREPROP, &tTJSVariantClosure(&countCallback, NULL), Owner);"
    "tTJSVariantClosure countClosure(&countCallback, NULL);\n\t\tOwner->EnumMembers(TJS_IGNOREPROP, &countClosure, Owner);"
    "store the structured count callback closure in a local variable"
)
ramen_patch_upstream_file(
    "tjs2/tjsDictionary.cpp"
    "dsp->EnumMembers(TJS_IGNOREPROP, &tTJSVariantClosure(&countCallback, NULL), dsp);"
    "tTJSVariantClosure countClosure(&countCallback, NULL);\n\t\tdsp->EnumMembers(TJS_IGNOREPROP, &countClosure, dsp);"
    "store the dictionary structure count callback closure in a local variable"
)
ramen_patch_upstream_file(
    "tjs2/tjsDictionary.cpp"
    "dsp->EnumMembers(TJS_IGNOREPROP, &tTJSVariantClosure(&callback, NULL), dsp);"
    "tTJSVariantClosure callbackClosure(&callback, NULL);\n\t\tdsp->EnumMembers(TJS_IGNOREPROP, &callbackClosure, dsp);"
    "store the dictionary structure callback closure in a local variable"
)

# Two more TJS2 helpers also pass temporary callback closures by address.
ramen_patch_upstream_file(
    "tjs2/tjsInterCodeExec.cpp"
    "EnumMembers(TJS_IGNOREPROP,\n\t\t&tTJSVariantClosure(&callback, (iTJSDispatch2*)NULL), this);"
    "tTJSVariantClosure callbackClosure(&callback, (iTJSDispatch2*)NULL);\n\tEnumMembers(TJS_IGNOREPROP,\n\t\t&callbackClosure, this);"
    "keep the inter-code member-enumeration callback closure alive"
)
ramen_patch_upstream_file(
    "tjs2/tjsNative.cpp"
    "EnumMembers(TJS_IGNOREPROP,\n\t\t&tTJSVariantClosure(&callback, (iTJSDispatch2*)NULL), this);"
    "tTJSVariantClosure callbackClosure(&callback, (iTJSDispatch2*)NULL);\n\tEnumMembers(TJS_IGNOREPROP,\n\t\t&callbackClosure, this);"
    "keep the native property member-enumeration callback closure alive"
)

ramen_patch_upstream_file(
    "tjs2/tjsConfig.cpp"
    "void TJSRestoreFPUE()\n{\n\tif(!TJSFPUInit) return;\n#if defined(__WIN32__) && !defined(__GNUC__)"
    "void TJSRestoreFPUE()\n{\n#if defined(__WIN32__) && !defined(__GNUC__)\n\tif(!TJSFPUInit) return;"
    "keep the Win32-only FPU state guard inside its platform conditional"
)


# The upstream TVP pixel-kernel header only defines its function declaration
# macros for Win32. Android uses the same C ABI without __cdecl.
# GraphicsLoaderIntf.h uses an invalid qualified forward declaration.
# Declare the stream class inside its owning namespace for standard C++.
ramen_patch_upstream_file(
    "visual/GraphicsLoaderIntf.h"
    "class TJS::tTJSBinaryStream;"
    "namespace TJS { class tTJSBinaryStream; }"
    "declare TJS binary stream inside its namespace"
)

# Clang requires dependent-base members in this legacy pixel template to be
# introduced into the derived scope before they are used unqualified.
ramen_patch_upstream_file(
    "visual/argb.h"
    "struct tTVPARGB_AA : public tTVPARGB<base_type>
{"
    "struct tTVPARGB_AA : public tTVPARGB<base_type>
{
	using tTVPARGB<base_type>::a;
	using tTVPARGB<base_type>::b;
	using tTVPARGB<base_type>::g;
	using tTVPARGB<base_type>::r;"
    "make inherited ARGB channels visible in the dependent derived template"
)

# The upstream additive-alpha assignment mixes comma operators with a
# declaration, which is not valid C++. Preserve the intended channel math.
ramen_patch_upstream_file(
    "visual/argb.h"
    "	void operator = (tjs_uint32 v)
	{
		a = v >> 24,
		tjs_int aadj = a + (a >> 7); // adjusted alpha
		r = ((v >> 16) & 0xff) * aadj >> 8,
		g = ((v >> 8) & 0xff) * aadj >> 8,
		b = (v & 0xff) * aadj >> 8;"
    "	void operator = (tjs_uint32 v)
	{
		a = v >> 24;
		tjs_int aadj = a + (a >> 7); // adjusted alpha
		r = ((v >> 16) & 0xff) * aadj >> 8;
		g = ((v >> 8) & 0xff) * aadj >> 8;
		b = (v & 0xff) * aadj >> 8;"
    "separate the additive-alpha channel assignments from the local declaration"
)


# The six explicit specializations in argb.h are defined in a header and are
# included by multiple translation units. Mark each definition inline to obey
# the one-definition rule and allow the shared visual code to link.
ramen_patch_upstream_file(
    "visual/argb.h"
    "template <>\nvoid tTVPARGB<tjs_uint8>::Zero()"
    "template <>\ninline void tTVPARGB<tjs_uint8>::Zero()"
    "make the uint8 ARGB zero specialization ODR-safe"
)
ramen_patch_upstream_file(
    "visual/argb.h"
    "template <>\nvoid tTVPARGB<tjs_uint8>::operator = (tjs_uint32 v)"
    "template <>\ninline void tTVPARGB<tjs_uint8>::operator = (tjs_uint32 v)"
    "make the uint8 ARGB assignment specialization ODR-safe"
)
ramen_patch_upstream_file(
    "visual/argb.h"
    "template <>\ntTVPARGB<tjs_uint8>::operator tjs_uint32() const"
    "template <>\ninline tTVPARGB<tjs_uint8>::operator tjs_uint32() const"
    "make the uint8 ARGB conversion specialization ODR-safe"
)
ramen_patch_upstream_file(
    "visual/argb.h"
    "template <>\nvoid tTVPARGB<tjs_uint8>::average(tjs_int n)"
    "template <>\ninline void tTVPARGB<tjs_uint8>::average(tjs_int n)"
    "make the uint8 ARGB average specialization ODR-safe"
)
ramen_patch_upstream_file(
    "visual/argb.h"
    "template <>\nvoid tTVPARGB<tjs_uint16>::average(tjs_int n)"
    "template <>\ninline void tTVPARGB<tjs_uint16>::average(tjs_int n)"
    "make the uint16 ARGB average specialization ODR-safe"
)
ramen_patch_upstream_file(
    "visual/argb.h"
    "template <>\nvoid tTVPARGB<tjs_uint32>::average(tjs_int n)"
    "template <>\ninline void tTVPARGB<tjs_uint32>::average(tjs_int n)"
    "make the uint32 ARGB average specialization ODR-safe"
)

ramen_patch_upstream_file(
    "visual/LayerBitmapIntf.cpp"
    "typedef tARGB::base_int_type base_type;"
    "typedef typename tARGB::base_int_type base_type;"
    "qualify the dependent bitmap component type"
)

# TVPColor.h in the upstream tree is Win32-only. The Android layer already
# uses TVPToActualColor/TVPFromActualColor supplied by its platform adapter.
ramen_patch_upstream_file(
    "visual/LayerIntf.cpp"
    "#include \"TVPColor.h\""
    ""
    "remove the Win32 GDI colour helper from the shared layer interface"
)

# The common LayerIntf declares the platform-independent TVP_clNone colour-key
# constant. The bare clNone alias came from the Win32-only TVPColor.h header.
ramen_patch_upstream_file(
    "visual/LayerIntf.cpp"
    "tjs_uint32 key = clNone;"
    "tjs_uint32 key = TVP_clNone;"
    "use the common platform-independent no-colour-key constant"
)

# Shared LayerIntf focus navigation uses Win32 virtual-key values. Preserve
# those script-facing values on Android without importing windows.h.
ramen_patch_upstream_file(
    "visual/LayerIntf.cpp"
    "#include \"tjsCommHead.h\"\n\n#include <math.h>"
    "#include \"tjsCommHead.h\"\n\n#if !defined(_WIN32)\n#ifndef VK_TAB\n#define VK_TAB 0x09\n#endif\n#ifndef VK_LEFT\n#define VK_LEFT 0x25\n#endif\n#ifndef VK_UP\n#define VK_UP 0x26\n#endif\n#ifndef VK_RIGHT\n#define VK_RIGHT 0x27\n#endif\n#ifndef VK_DOWN\n#define VK_DOWN 0x28\n#endif\n#ifndef VK_RETURN\n#define VK_RETURN 0x0D\n#endif\n#ifndef VK_ESCAPE\n#define VK_ESCAPE 0x1B\n#endif\n#endif\n\n#include <math.h>"
    "provide the portable Win32 key values used by common focus navigation"
)

# 'or' is a C++ alternative token, not a portable identifier.
ramen_patch_upstream_file(
    "visual/LayerIntf.cpp"
    "tTVPComplexRect or; // operation region"
    "tTVPComplexRect operationRegion; // operation region"
    "avoid the alternative-token identifier in the operation region"
)
ramen_patch_upstream_file(
    "visual/LayerIntf.cpp"
    "or.Or(destrect);"
    "operationRegion.Or(destrect);"
    "rename the operation region accumulator"
)
ramen_patch_upstream_file(
    "visual/LayerIntf.cpp"
    "or.Sub(nr);"
    "operationRegion.Sub(nr);"
    "rename the operation region accumulator"
)
ramen_patch_upstream_file(
    "visual/LayerIntf.cpp"
    "tTVPComplexRect::tIterator it = or.GetIterator();"
    "tTVPComplexRect::tIterator it = operationRegion.GetIterator();"
    "iterate the renamed operation region accumulator"
)

# The interlace/split drawing path also used the reserved alternative-token
# identifier "or" for a rectangle. Rename all of its coordinate/Draw uses.
ramen_patch_upstream_file(
    "visual/LayerIntf.cpp"
    "tTVPRect or;"
    "tTVPRect operationRect;"
    "rename the split drawing rectangle away from the alternative token"
)
ramen_patch_upstream_file(
    "visual/LayerIntf.cpp"
    "or.left = r.left;"
    "operationRect.left = r.left;"
    "rename the split drawing rectangle left coordinate"
)
ramen_patch_upstream_file(
    "visual/LayerIntf.cpp"
    "or.right = r.right;"
    "operationRect.right = r.right;"
    "rename the split drawing rectangle right coordinate"
)
ramen_patch_upstream_file(
    "visual/LayerIntf.cpp"
    "or.top = y;"
    "operationRect.top = y;"
    "rename the split drawing rectangle top coordinate"
)
ramen_patch_upstream_file(
    "visual/LayerIntf.cpp"
    "or.bottom = (y+oh < r.bottom) ? y+oh: r.bottom;"
    "operationRect.bottom = (y+oh < r.bottom) ? y+oh: r.bottom;"
    "rename the split drawing rectangle bottom coordinate"
)
ramen_patch_upstream_file(
    "visual/LayerIntf.cpp"
    "Draw(drawable, or, false);"
    "Draw(drawable, operationRect, false);"
    "draw using the renamed split rectangle"
)
ramen_patch_upstream_file(
    "visual/LayerIntf.cpp"
    "or.top = (y < r.top ? r.top : y);"
    "operationRect.top = (y < r.top ? r.top : y);"
    "rename the reverse split drawing rectangle top coordinate"
)
ramen_patch_upstream_file(
    "visual/LayerIntf.cpp"
    "if(or.bottom <= r.top) break;"
    "if(operationRect.bottom <= r.top) break;"
    "test the renamed reverse split drawing rectangle bottom"
)

# Keep the rectangle's backing-array address intact on 64-bit Android.
ramen_patch_upstream_file(
    "visual/RectItf.cpp"
    "*result = (tTVInteger)(tjs_uint)_this->Get().array;"
    "*result = static_cast<tTVInteger>(reinterpret_cast<tjs_uintptr_t>(_this->Get().array));"
    "avoid truncating the native array pointer to 32 bits"
)



# MsgIntf only uses this Win32 helper for simple version-string substitution.
# Keep that operation local so the message core has no desktop path dependency.
ramen_patch_upstream_file(
    "msg/MsgIntf.cpp"
    [[#include "ApplicationSpecialPath.h"]]
    [[]]
    "remove the Win32-only special-path helper from the message core"
)
ramen_patch_upstream_file(
    "msg/MsgIntf.cpp"
    [[	std::wstring str = ApplicationSpecialPath::ReplaceStringAll( version.AsStdString(), std::wstring(L"%DATE%"), std::wstring(TVPCompileDate) );
	str = ApplicationSpecialPath::ReplaceStringAll( str, std::wstring(L"%TIME%"), std::wstring(TVPCompileTime) );]]
    [[	std::wstring str = version.AsStdString();
	auto replaceAll = [](std::wstring &value, const std::wstring &needle, const std::wstring &replacement) {
		std::wstring::size_type position = 0;
		while((position = value.find(needle, position)) != std::wstring::npos) {
			value.replace(position, needle.length(), replacement);
			position += replacement.length();
		}
	};
	replaceAll(str, L"%DATE%", L"Android");
	replaceAll(str, L"%TIME%", L"");]]
    "preserve version metadata substitution without the desktop path helper"
)
ramen_patch_upstream_file(
    "visual/gl/ResampleImage.cpp"
    [[TParam::weight_t* output]]
    [[typename TParam::weight_t* output]]
    "qualify the dependent weight type in the portable resampler"
)
ramen_patch_upstream_file(
    "visual/gl/ResampleImage.cpp"
    [[			}
		}
	} catch(...) {]]
    [[			}
#if !defined(__ANDROID__)
		}
#endif
	} catch(...) {]]
    "close the x86-only resampler dispatch branch only on desktop builds"
)

# The upstream resampler has x86-only dispatch and headers. Android uses
# its portable scalar implementation until an ARM-specific kernel is provided.
ramen_patch_upstream_file(
    "visual/gl/ResampleImage.cpp"
    [[#include "tvpgl_ia32_intf.h"
#include "DetectCPU.h"]]
    [[#if !defined(__ANDROID__)
#include "tvpgl_ia32_intf.h"
#include "DetectCPU.h"
#endif]]
    "guard x86-only resampler headers on Android"
)
ramen_patch_upstream_file(
    "visual/gl/ResampleImage.cpp"
    [[extern void TVPResampleImageAVX2( const tTVPResampleClipping &clip, const tTVPImageCopyFuncBase* blendfunc,
	tTVPBaseBitmap *dest, const tTVPRect &destrect, const tTVPBaseBitmap *src, const tTVPRect &srcrect,
	tTVPBBStretchType type, tjs_real typeopt );

extern void TVPResampleImageSSE2( const tTVPResampleClipping &clip, const tTVPImageCopyFuncBase* blendfunc,
	tTVPBaseBitmap *dest, const tTVPRect &destrect, const tTVPBaseBitmap *src, const tTVPRect &srcrect,
	tTVPBBStretchType type, tjs_real typeopt );]]
    [[#if !defined(__ANDROID__)
extern void TVPResampleImageAVX2( const tTVPResampleClipping &clip, const tTVPImageCopyFuncBase* blendfunc,
	tTVPBaseBitmap *dest, const tTVPRect &destrect, const tTVPBaseBitmap *src, const tTVPRect &srcrect,
	tTVPBBStretchType type, tjs_real typeopt );

extern void TVPResampleImageSSE2( const tTVPResampleClipping &clip, const tTVPImageCopyFuncBase* blendfunc,
	tTVPBaseBitmap *dest, const tTVPRect &destrect, const tTVPBaseBitmap *src, const tTVPRect &srcrect,
	tTVPBBStretchType type, tjs_real typeopt );
#endif]]
    "guard x86 SIMD resampler declarations on Android"
)
ramen_patch_upstream_file(
    "visual/gl/ResampleImage.cpp"
    [[	tjs_uint32 CpuFeature = TVPGetCPUType();
	try {
		if( (CpuFeature & TVP_CPU_HAS_AVX2) ) {
			TVPResampleImageAVX2( clip, func, dest, destrect, src, srcrect, type, typeopt );
		} else if( (CpuFeature & TVP_CPU_HAS_SSE2) ) {
			TVPResampleImageSSE2( clip, func, dest, destrect, src, srcrect, type, typeopt );
		} else {]]
    [[	#if defined(__ANDROID__)
	try {
	#else
	tjs_uint32 CpuFeature = TVPGetCPUType();
	try {
		if( (CpuFeature & TVP_CPU_HAS_AVX2) ) {
			TVPResampleImageAVX2( clip, func, dest, destrect, src, srcrect, type, typeopt );
		} else if( (CpuFeature & TVP_CPU_HAS_SSE2) ) {
			TVPResampleImageSSE2( clip, func, dest, destrect, src, srcrect, type, typeopt );
		} else {
	#endif]]
    "use the portable resampler instead of x86 CPU dispatch on Android"
)

# VideoOverlay remains an explicitly unsupported Android platform service.
# Keep Window's overlay list bookkeeping but omit the desktop implementation
# and disconnect callback that depends on its Win32-only leaf class.
ramen_patch_upstream_file(
    "visual/WindowIntf.cpp"
    "#include \"VideoOvlIntf.h\""
    ""
    "do not include the desktop VideoOverlay platform implementation"
)
ramen_patch_upstream_file(
    "visual/WindowIntf.cpp"
    "	// disconnect all VideoOverlay objects
	{
		tObjectListSafeLockHolder<tTJSNI_BaseVideoOverlay> holder(VideoOverlay);
		tjs_int count = VideoOverlay.GetSafeLockedObjectCount();
		for(tjs_int i = 0; i < count; i++)
		{
			tTJSNI_BaseVideoOverlay * item = VideoOverlay.GetSafeLockedObjectAt(i);
			if(!item) continue;
			
			item->Disconnect();
		}
	}"
    "	// The Android host does not provide the desktop VideoOverlay backend."
    "omit the unavailable Win32 VideoOverlay disconnect path"
)

ramen_patch_upstream_file(
    "visual/tvpgl.h"
    "#ifdef _WIN32\n#define TVP_GL_FUNC_DECL(rettype, funcname, arg)  rettype __cdecl funcname arg\n#define TVP_GL_FUNC_EXTERN_DECL(rettype, funcname, arg)  extern rettype __cdecl funcname arg\n#define TVP_GL_FUNC_PTR_DECL(rettype, funcname, arg) rettype (__cdecl * funcname) arg\n#define TVP_GL_FUNC_PTR_EXTERN_DECL_(rettype, funcname, arg) extern rettype (__cdecl * funcname) arg\n#define TVP_GL_FUNC_PTR_EXTERN_DECL TVP_GL_FUNC_PTR_EXTERN_DECL_\n#endif"
    "#ifdef _WIN32\n#define TVP_GL_FUNC_DECL(rettype, funcname, arg)  rettype __cdecl funcname arg\n#define TVP_GL_FUNC_EXTERN_DECL(rettype, funcname, arg)  extern rettype __cdecl funcname arg\n#define TVP_GL_FUNC_PTR_DECL(rettype, funcname, arg) rettype (__cdecl * funcname) arg\n#define TVP_GL_FUNC_PTR_EXTERN_DECL_(rettype, funcname, arg) extern rettype (__cdecl * funcname) arg\n#define TVP_GL_FUNC_PTR_EXTERN_DECL TVP_GL_FUNC_PTR_EXTERN_DECL_\n#else\n#define TVP_GL_FUNC_DECL(rettype, funcname, arg) rettype funcname arg\n#define TVP_GL_FUNC_EXTERN_DECL(rettype, funcname, arg) extern rettype funcname arg\n#define TVP_GL_FUNC_PTR_DECL(rettype, funcname, arg) rettype (*funcname) arg\n#define TVP_GL_FUNC_PTR_EXTERN_DECL_(rettype, funcname, arg) extern rettype (*funcname) arg\n#define TVP_GL_FUNC_PTR_EXTERN_DECL TVP_GL_FUNC_PTR_EXTERN_DECL_\n#endif"
    "provide the plain C ABI declarations for non-Win32 pixel-kernel builds"
)

# TJS2's GNU configuration calls wsnprintf, which is not part of Android's
# bionic libc. Android provides the equivalent wide-character swprintf API.
set(TJS_CONFIG_HEADER "${kirikiri_upstream_SOURCE_DIR}/tjs2/tjsConfig.h")
file(READ "${TJS_CONFIG_HEADER}" TJS_CONFIG_CONTENT)
string(REPLACE
    "#define TJS_snprintf wsnprintf"
    "#define TJS_snprintf swprintf"
    TJS_CONFIG_CONTENT
    "${TJS_CONFIG_CONTENT}"
)
file(WRITE "${TJS_CONFIG_HEADER}" "${TJS_CONFIG_CONTENT}")

# TJS2 uses Oniguruma for its built-in RegExp class. This exact KiriKiriZ
# submodule revision carries its own BSD-2-Clause COPYING file.
# Expose the common StorageIntf archive cache clear for safe Android provider
# unmount; the actual cache remains owned by upstream StorageIntf.cpp.
ramen_patch_upstream_file(
    "base/StorageIntf.cpp"
    "static void TVPClearArchiveCache() { TVPArchiveCache.Clear(); }"
    "void TVPAndroidClearUpstreamArchiveCache() { TVPArchiveCache.Clear(); }\nstatic void TVPClearArchiveCache() { TVPAndroidClearUpstreamArchiveCache(); }"
    "expose archive cache flush to the Android XP3 provider lifecycle"
)

# SystemIntf only needs the platform color conversion function from the layer
# interface. Avoid pulling the Win32-era argb.h drawing declarations into this
# Android translation unit; the Android implementation supplies the function.
ramen_patch_upstream_file(
    "base/SystemIntf.cpp"
    "#include \"LayerIntf.h\"\n#include \"LayerBitmapIntf.h\""
    "#include \"SystemImpl.h\"\nextern tjs_uint32 TVPToActualColor(tjs_uint32 color);"
    "remove drawing-only headers from the shared SystemIntf Android build"
)

ramen_patch_upstream_file(
    "base/SystemIntf.cpp"
    "int code = numparams > 0 ? *param[0] : 0;"
    "tjs_int code = numparams > 0 ? static_cast<tjs_int>(*param[0]) : 0;"
    "disambiguate the optional terminate argument for Android Clang"
)
ramen_patch_upstream_file(
    "base/SystemIntf.cpp"
    "int code = numparams > 0 ? *param[0] : 0;"
    "tjs_int code = numparams > 0 ? static_cast<tjs_int>(*param[0]) : 0;"
    "disambiguate the optional exit argument for Android Clang"
)


# MsgIntf.h includes the generated message declaration header from the
# platform directory. The declarations themselves are platform-neutral.
ramen_patch_upstream_file(
    "visual/ComplexRect.cpp"
    [[#include <algorithm>]]
    [[#include <algorithm>
#if defined(__ANDROID__)
#include <android/log.h>
#endif]]
    "use Android logging for the complex-rectangle debug dump"
)
ramen_patch_upstream_file(
    "visual/ComplexRect.cpp"
    [[	OutputDebugString(str.c_str());]]
    [[#if defined(_WIN32)
	OutputDebugString(str.c_str());
#elif defined(__ANDROID__)
	__android_log_print(ANDROID_LOG_DEBUG, "KiriKiri", "%ls", str.c_str());
#endif]]
    "replace the Win32-only complex-rectangle debug output on Android"
)
ramen_patch_upstream_file(
    "visual/gl/aligned_allocator.h"
    [[#include <intrin.h>
#include <malloc.h>		// _aligned_malloc and _aligned_free
#include <memory>		// std::allocator]]
    [[#include <memory>		// std::allocator
#if defined(_M_IX86) || defined(_M_X64)
#include <intrin.h>
#include <malloc.h>		// _aligned_malloc and _aligned_free
#endif]]
    "avoid including MSVC intrinsic headers on Android"
)
ramen_patch_upstream_file(
    "visual/gl/aligned_allocator.h"
    [[};
#endif

#endif // __ALIGNED_ALLOCATOR_H__]]
    [[};
#else
template< class T, int TAlign=16 >
using aligned_allocator = std::allocator<T>;
#endif

#endif // __ALIGNED_ALLOCATOR_H__]]
    "provide a standard allocator for non-x86 portable resampling"
)

# Supply useful default strings for the Android host's common TVP errors.
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPInternalError)"
    "TVP_MSG_DECL(TVPInternalError, TJS_W(\"KiriKiri internal error\"))"
    "provide the Android fallback text for TVPInternalError"
)
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPCannotCreateInstance)"
    "TVP_MSG_DECL(TVPCannotCreateInstance, TJS_W(\"This TVP class cannot be instantiated\"))"
    "provide the Android fallback text for TVPCannotCreateInstance"
)
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPErrorInRetrievingSystemOnActivateOnDeactivate)"
    "TVP_MSG_DECL(TVPErrorInRetrievingSystemOnActivateOnDeactivate, TJS_W(\"Could not retrieve System activation handler\"))"
    "provide the Android fallback text for TVPErrorInRetrievingSystemOnActivateOnDeactivate"
)
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPCannotFindStorage)"
    "TVP_MSG_DECL(TVPCannotFindStorage, TJS_W(\"Storage was not found\"))"
    "provide the Android fallback text for TVPCannotFindStorage"
)
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPCannotGetLocalName)"
    "TVP_MSG_DECL(TVPCannotGetLocalName, TJS_W(\"Storage has no local filesystem path\"))"
    "provide the Android fallback text for TVPCannotGetLocalName"
)
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPCannotOpenStorage)"
    "TVP_MSG_DECL(TVPCannotOpenStorage, TJS_W(\"Storage could not be opened\"))"
    "provide the Android fallback text for TVPCannotOpenStorage"
)
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPCannotWriteToArchive)"
    "TVP_MSG_DECL(TVPCannotWriteToArchive, TJS_W(\"Cannot write into a read-only archive\"))"
    "provide the Android fallback text for TVPCannotWriteToArchive"
)
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPFilenameContainsSharpWarn)"
    "TVP_MSG_DECL(TVPFilenameContainsSharpWarn, TJS_W(\"Storage name contains a legacy archive delimiter\"))"
    "provide the Android fallback text for TVPFilenameContainsSharpWarn"
)
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPInfoRebuildingAutoPath)"
    "TVP_MSG_DECL(TVPInfoRebuildingAutoPath, TJS_W(\"Rebuilding storage search paths\"))"
    "provide the Android fallback text for TVPInfoRebuildingAutoPath"
)
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPInvalidPathName)"
    "TVP_MSG_DECL(TVPInvalidPathName, TJS_W(\"Invalid storage path\"))"
    "provide the Android fallback text for TVPInvalidPathName"
)
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPMediaNameHadAlreadyBeenRegistered)"
    "TVP_MSG_DECL(TVPMediaNameHadAlreadyBeenRegistered, TJS_W(\"Storage media name is already registered\"))"
    "provide the Android fallback text for TVPMediaNameHadAlreadyBeenRegistered"
)
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPMediaNameIsNotRegistered)"
    "TVP_MSG_DECL(TVPMediaNameIsNotRegistered, TJS_W(\"Storage media name is not registered\"))"
    "provide the Android fallback text for TVPMediaNameIsNotRegistered"
)
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPMissingPathDelimiterAtLast)"
    "TVP_MSG_DECL(TVPMissingPathDelimiterAtLast, TJS_W(\"Storage directory path must end with a delimiter\"))"
    "provide the Android fallback text for TVPMissingPathDelimiterAtLast"
)
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPStorageInArchiveNotFound)"
    "TVP_MSG_DECL(TVPStorageInArchiveNotFound, TJS_W(\"Storage entry was not found in the archive\"))"
    "provide the Android fallback text for TVPStorageInArchiveNotFound"
)
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPTjsCharMustBeTwoOrFour)"
    "TVP_MSG_DECL(TVPTjsCharMustBeTwoOrFour, TJS_W(\"Unsupported TJS character width\"))"
    "provide the Android fallback text for TVPTjsCharMustBeTwoOrFour"
)
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPUnsupportedMediaName)"
    "TVP_MSG_DECL(TVPUnsupportedMediaName, TJS_W(\"Unsupported storage media\"))"
    "provide the Android fallback text for TVPUnsupportedMediaName"
)

# Supply default strings for TLG decoder errors now defined by the common catalogue.
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPTLGLoadError)"
    "TVP_MSG_DECL(TVPTLGLoadError, TJS_W(\"TLG decoding failed\"))"
    "provide the Android fallback text for TVPTLGLoadError"
)
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPTlgUnsupportedUniversalTransitionRule)"
    "TVP_MSG_DECL(TVPTlgUnsupportedUniversalTransitionRule, TJS_W(\"Unsupported TLG transition mode\"))"
    "provide the Android fallback text for TVPTlgUnsupportedUniversalTransitionRule"
)
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPUnsupportedColorCount)"
    "TVP_MSG_DECL(TVPUnsupportedColorCount, TJS_W(\"Unsupported TLG color count\"))"
    "provide the Android fallback text for TVPUnsupportedColorCount"
)
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPDataFlagMustBeZero)"
    "TVP_MSG_DECL(TVPDataFlagMustBeZero, TJS_W(\"Invalid TLG data flags\"))"
    "provide the Android fallback text for TVPDataFlagMustBeZero"
)
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPUnsupportedColorType)"
    "TVP_MSG_DECL(TVPUnsupportedColorType, TJS_W(\"Unsupported TLG color type\"))"
    "provide the Android fallback text for TVPUnsupportedColorType"
)
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPUnsupportedColorTypeColon)"
    "TVP_MSG_DECL(TVPUnsupportedColorTypeColon, TJS_W(\"Unsupported TLG color type\"))"
    "provide the Android fallback text for TVPUnsupportedColorTypeColon"
)
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPUnsupportedExternalGolombBitLengthTable)"
    "TVP_MSG_DECL(TVPUnsupportedExternalGolombBitLengthTable, TJS_W(\"External TLG Golomb tables are unsupported\"))"
    "provide the Android fallback text for TVPUnsupportedExternalGolombBitLengthTable"
)
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPUnsupportedEntropyCodingMethod)"
    "TVP_MSG_DECL(TVPUnsupportedEntropyCodingMethod, TJS_W(\"Unsupported TLG entropy coding method\"))"
    "provide the Android fallback text for TVPUnsupportedEntropyCodingMethod"
)
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPInvalidTlgHeaderOrVersion)"
    "TVP_MSG_DECL(TVPInvalidTlgHeaderOrVersion, TJS_W(\"Invalid TLG header or version\"))"
    "provide the Android fallback text for TVPInvalidTlgHeaderOrVersion"
)
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPTlgMalformedTagMissionColonAfterNameLength)"
    "TVP_MSG_DECL(TVPTlgMalformedTagMissionColonAfterNameLength, TJS_W(\"Malformed TLG metadata\"))"
    "provide the Android fallback text for TVPTlgMalformedTagMissionColonAfterNameLength"
)
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPTlgMalformedTagMissionEqualsAfterName)"
    "TVP_MSG_DECL(TVPTlgMalformedTagMissionEqualsAfterName, TJS_W(\"Malformed TLG metadata\"))"
    "provide the Android fallback text for TVPTlgMalformedTagMissionEqualsAfterName"
)
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPTlgMalformedTagMissionColonAfterVaueLength)"
    "TVP_MSG_DECL(TVPTlgMalformedTagMissionColonAfterVaueLength, TJS_W(\"Malformed TLG metadata\"))"
    "provide the Android fallback text for TVPTlgMalformedTagMissionColonAfterVaueLength"
)
ramen_patch_upstream_file(
    "msg/MsgIntfInc.h"
    "TVP_MSG_DECL_NULL(TVPTlgMalformedTagMissionCommaAfterTag)"
    "TVP_MSG_DECL(TVPTlgMalformedTagMissionCommaAfterTag, TJS_W(\"Malformed TLG metadata\"))"
    "provide the Android fallback text for TVPTlgMalformedTagMissionCommaAfterTag"
)

FetchContent_Declare(
    kirikiri_oniguruma
    GIT_REPOSITORY https://github.com/krkrz/oniguruma.git
    GIT_TAG cf93dc215068860343dc49b104806d50f967fada
    GIT_SHALLOW FALSE
    GIT_SUBMODULES ""
    GIT_SUBMODULES_RECURSE FALSE
)
FetchContent_MakeAvailable(kirikiri_oniguruma)


# Build only stb_vorbis.c from the pinned stb repository. Other stb single-file
# modules are not fetched into a target and are not linked.
FetchContent_Declare(
    ramen_stb
    GIT_REPOSITORY https://github.com/nothings/stb.git
    GIT_TAG 033efa1bcb750136ac98e997d53833b758e0089b
    GIT_SHALLOW FALSE
    GIT_SUBMODULES ""
    GIT_SUBMODULES_RECURSE FALSE
)
FetchContent_GetProperties(ramen_stb)
if(NOT ramen_stb_POPULATED)
    FetchContent_Populate(ramen_stb)
endif()

add_library(ramen_stb_vorbis STATIC "${ramen_stb_SOURCE_DIR}/stb_vorbis.c")
target_compile_definitions(ramen_stb_vorbis PRIVATE
    STB_VORBIS_NO_STDIO
    STB_VORBIS_NO_COMMENTS
    STB_VORBIS_MAX_CHANNELS=2
)
set_target_properties(ramen_stb_vorbis PROPERTIES
    C_STANDARD 99
    C_STANDARD_REQUIRED YES
)

file(GLOB TJS2_SOURCES CONFIGURE_DEPENDS
    "${kirikiri_upstream_SOURCE_DIR}/tjs2/*.cpp"
    "${kirikiri_upstream_SOURCE_DIR}/tjs2/*.cc"
)
# tjsDateWordMap.cc is generated parser source included from tjsDateParser.cpp;
# compiling it independently puts its switch statement at file scope.
list(FILTER TJS2_SOURCES EXCLUDE REGEX "/tjsDateWordMap\\.cc$")
if(NOT TJS2_SOURCES)
    message(FATAL_ERROR "Pinned KiriKiriZ checkout did not contain TJS2 sources")
endif()

add_library(kirikiri_tjs2 STATIC ${TJS2_SOURCES})
target_include_directories(kirikiri_tjs2
    PUBLIC
        "${kirikiri_upstream_SOURCE_DIR}/tjs2"
        "${kirikiri_upstream_SOURCE_DIR}/utils"
        "${kirikiri_oniguruma_SOURCE_DIR}/src"
)
target_sources(kirikiri_tjs2 PRIVATE
    "${kirikiri_upstream_SOURCE_DIR}/utils/cp932_uni.cpp"
    "${kirikiri_upstream_SOURCE_DIR}/utils/uni_cp932.cpp"
)
target_link_libraries(kirikiri_tjs2 PUBLIC onig)
target_compile_features(kirikiri_tjs2 PUBLIC cxx_std_17)
target_compile_definitions(kirikiri_tjs2
    PUBLIC UNICODE _UNICODE
    PRIVATE _LIBCPP_ENABLE_CXX17_REMOVED_UNARY_BINARY_FUNCTION
)
target_compile_options(kirikiri_tjs2 PRIVATE
    -Wno-deprecated-declarations
    -Wno-register
)

# Reuse the upstream TLG5/6 decoder and its portable pixel primitives. A tiny
# compatibility MsgIntf header supplies only the error hooks needed by LoadTLG;
# no Windows UI, plugins, FreeType, JPEG, PNG, JXR, SDL or FAudio are compiled.
add_library(kirikiri_tlg STATIC
    "${kirikiri_upstream_SOURCE_DIR}/visual/LoadTLG.cpp"
    "${kirikiri_upstream_SOURCE_DIR}/visual/tvpgl.c"
)
target_include_directories(kirikiri_tlg
    BEFORE PRIVATE
        "${CMAKE_CURRENT_SOURCE_DIR}/tlg_portable_compat"
)
target_include_directories(kirikiri_tlg
    PUBLIC
        "${kirikiri_upstream_SOURCE_DIR}/tjs2"
        "${kirikiri_upstream_SOURCE_DIR}/visual"
        "${kirikiri_upstream_SOURCE_DIR}/msg"
)
target_link_libraries(kirikiri_tlg PUBLIC kirikiri_tjs2)
target_compile_features(kirikiri_tlg PUBLIC cxx_std_17)
target_compile_options(kirikiri_tlg PRIVATE
    $<$<COMPILE_LANGUAGE:CXX>:-include>
    $<$<COMPILE_LANGUAGE:CXX>:${CMAKE_CURRENT_SOURCE_DIR}/tlg_portable_compat/android_tjs_global_using.h>
)
set_target_properties(kirikiri_tlg PROPERTIES
    C_STANDARD 99
    C_STANDARD_REQUIRED YES
    CXX_STANDARD 17
    CXX_STANDARD_REQUIRED YES
)

# Compile the shared KiriKiriZ Window/Layer interfaces, LayerManager, bitmap
# operations and event queue. Android-owned bitmap, Window, Layer and DrawDevice
# implementations satisfy their platform seams; no Win32 application or D3D
# backend is compiled. DrawDeviceBase.cpp is the generic upstream base with its
# desktop fullscreen calls replaced by Android-safe no-ops.

ramen_patch_upstream_file(
    "visual/BitmapIntf.cpp"
    [[#include "TVPColor.h"]]
    [[]]
    "remove the unused Win32-only color helper header"
)
ramen_patch_upstream_file(
    "visual/GraphicsLoaderIntf.cpp"
    [[#include "DetectCPU.h"]]
    [[]]
    "remove the unused Win32-only CPU detection header"
)
ramen_patch_upstream_file(
    "base/ScriptMgnIntf.cpp"
    [[tTJS * TVPGetScriptEngine()
{
	return TVPScriptEngine;
}]]
    [[// TVPGetScriptEngine is provided by the Android host in SystemServices.cpp.]]
    "use the Android-owned TJS engine accessor instead of the desktop global"
)
ramen_patch_upstream_file(
    "base/ScriptMgnIntf.cpp"
    [[#include "Application.h"]]
    [[]]
    "remove the unused Win32 Application singleton header"
)
ramen_patch_upstream_file(
    "base/ScriptMgnIntf.cpp"
    [[#include "ApplicationSpecialPath.h"]]
    [[]]
    "remove the Win32-only special path helper; its uses are Win32-only"
)
ramen_patch_upstream_file(
    "base/ScriptMgnIntf.cpp"
    [[void TVPShowScriptException(eTJS &e)
{
	TVPSetSystemEventDisabledState(true);
	TVPOnError();

	if(!TVPSystemUninitCalled)
	{
		ttstr errstr = (ttstr(TVPScriptExceptionRaised) + TJS_W("\n") + e.GetMessage());
		TVPAddLog(ttstr(TVPScriptExceptionRaised) + TJS_W("\n") + e.GetMessage());
		Application->MessageDlg( errstr.AsStdString(), std::wstring(), mtError, mbOK );
		TVPTerminateSync(1);
	}
}]]
    [[void TVPShowScriptException(eTJS &e)
{
	TVPSetSystemEventDisabledState(true);
	TVPOnError();

	if(!TVPSystemUninitCalled)
	{
		ttstr errstr = (ttstr(TVPScriptExceptionRaised) + TJS_W("\n") + e.GetMessage());
		TVPAddLog(errstr);
		TVPTerminateSync(1);
	}
}]]
    "log unhandled Android TJS exceptions without a Win32 modal dialog"
)
ramen_patch_upstream_file(
    "base/ScriptMgnIntf.cpp"
    [[Application->MessageDlg( errstr.AsStdString(), Application->GetTitle(), mtStop, mbOK );]]
    [[TVPAddLog(errstr);]]
    "log Android script exceptions instead of invoking the Win32 modal dialog"
)
ramen_patch_upstream_file(
    "base/ScriptMgnIntf.cpp"
    [[	if(TVPTerminateOnNoWindowStartup && TVPGetWindowCount() == 0 ) {
		// no window is created and main window is invisible
		Application->Terminate();
	}]]
    [[	if(TVPTerminateOnNoWindowStartup && TVPGetWindowCount() == 0 ) {
		// Android host owns process termination.
		TVPTerminateAsync(0);
	}]]
    "avoid the Win32 Application singleton during Android script startup"
)

ramen_patch_upstream_file(
    "msg/MsgIntf.cpp"
    [[#define TVP_MSG_DECL(name, msg) tTJSMessageHolder name(TJS_W(#name), msg);
#define TVP_MSG_DECL_CONST(name, msg) tTJSMessageHolder name(TJS_W(#name), msg, false);
#define TVP_MSG_DECL_NULL(name) tTJSMessageHolder name(TJS_W(#name), NULL, false);]]
    [[#define TVP_MSG_DECL(name, msg) extern tTJSMessageHolder name;
#define TVP_MSG_DECL_CONST(name, msg) extern tTJSMessageHolder name;
#define TVP_MSG_DECL_NULL(name) extern tTJSMessageHolder name;]]
    "use AndroidMessageCatalog holders while compiling the shared message utilities"
)


ramen_patch_upstream_file(
    "sound/SoundBufferBaseIntf.h"
    [[#include "SoundBufferBaseImpl.h"]]
    [[#if !defined(__ANDROID__)
#include "SoundBufferBaseImpl.h"
#endif]]
    "keep the Win32 sound-buffer implementation out of the Android shared interface"
)
ramen_patch_upstream_file(
    "visual/BitmapIntf.cpp"
    [[#include "Application.h"]]
    [[]]
    "remove the unused desktop Application singleton from the Android bitmap interface"
)
ramen_patch_upstream_file(
    "visual/BitmapIntf.cpp"
    [[clNone]]
    [[0x1fffffffU]]
    "preserve the no-color-key sentinel without the Win32 color header"
)
ramen_patch_upstream_file(
    "visual/BitmapIntf.cpp"
    [[void tTJSNI_Bitmap::LoadAsync( const ttstr &name) {
	if( Loading ) TVPThrowExceptionMessage(TVPCurrentlyAsyncLoadBitmap);
	Loading = true;
	Application->LoadImageRequest( Owner, this, name );
}]]
    [[void tTJSNI_Bitmap::LoadAsync( const ttstr &name) {
	if( Loading ) TVPThrowExceptionMessage(TVPCurrentlyAsyncLoadBitmap);
	Loading = true;
	try {
		if( !Bitmap ) Bitmap = new tTVPBaseBitmap( TVPGetInitialBitmap() );
		iTJSDispatch2* metainfo = NULL;
		TVPLoadGraphic( Bitmap, name, 0x1fffffffU, 0, 0, glmNormal, NULL, &metainfo );
		if( metainfo ) metainfo->Release();
		Loading = false;
	} catch(...) {
		Loading = false;
		throw;
	}
}]]
    "use the portable synchronous graphics loader for Android Bitmap.loadAsync"
)

ramen_patch_upstream_file(
    "base/ScriptMgnIntf.cpp"
    [[iTJSDispatch2 * TVPGetScriptDispatch()
{
	if(TVPScriptEngine) return TVPScriptEngine->GetGlobal(); else return NULL;
}
]]
    [[// Provided by tvp_android/base/ScriptMgnImpl.cpp.]]
    "use the Android script manager implementation instead of the desktop version"
)
ramen_patch_upstream_file(
    "base/ScriptMgnIntf.cpp"
    [[void TVPExecuteScript(const ttstr& content, tTJSVariant *result)
{
	if(TVPScriptEngine)
		TVPScriptEngine->ExecScript(content, result);
	else
		TVPThrowInternalError;
}
]]
    [[// Provided by tvp_android/base/ScriptMgnImpl.cpp.]]
    "use the Android script manager implementation instead of the desktop version"
)
ramen_patch_upstream_file(
    "base/ScriptMgnIntf.cpp"
    [[void TVPExecuteScript(const ttstr& content, const ttstr &name, tjs_int lineofs, tTJSVariant *result)
{
	if(TVPScriptEngine)
		TVPScriptEngine->ExecScript(content, result, NULL, &name, lineofs);
	else
		TVPThrowInternalError;
}
]]
    [[// Provided by tvp_android/base/ScriptMgnImpl.cpp.]]
    "use the Android script manager implementation instead of the desktop version"
)
ramen_patch_upstream_file(
    "base/ScriptMgnIntf.cpp"
    [[void TVPExecuteScript(const ttstr& content, iTJSDispatch2 *context, tTJSVariant *result)
{
	if(TVPScriptEngine)
		TVPScriptEngine->ExecScript(content, result, context);
	else
		TVPThrowInternalError;
}
]]
    [[// Provided by tvp_android/base/ScriptMgnImpl.cpp.]]
    "use the Android script manager implementation instead of the desktop version"
)
ramen_patch_upstream_file(
    "base/ScriptMgnIntf.cpp"
    [[void TVPExecuteScript(const ttstr& content, const ttstr &name, tjs_int lineofs, iTJSDispatch2 *context, tTJSVariant *result)
{
	if(TVPScriptEngine)
		TVPScriptEngine->ExecScript(content, result, context, &name, lineofs);
	else
		TVPThrowInternalError;
}
]]
    [[// Provided by tvp_android/base/ScriptMgnImpl.cpp.]]
    "use the Android script manager implementation instead of the desktop version"
)
ramen_patch_upstream_file(
    "base/ScriptMgnIntf.cpp"
    [[void TVPExecuteExpression(const ttstr& content, tTJSVariant *result)
{
	TVPExecuteExpression(content, NULL, result);
}
]]
    [[// Provided by tvp_android/base/ScriptMgnImpl.cpp.]]
    "use the Android script manager implementation instead of the desktop version"
)
ramen_patch_upstream_file(
    "base/ScriptMgnIntf.cpp"
    [[void TVPExecuteExpression(const ttstr& content, const ttstr &name, tjs_int lineofs, tTJSVariant *result)
{
	TVPExecuteExpression(content, name, lineofs, NULL, result);
}
]]
    [[// Provided by tvp_android/base/ScriptMgnImpl.cpp.]]
    "use the Android script manager implementation instead of the desktop version"
)
ramen_patch_upstream_file(
    "base/ScriptMgnIntf.cpp"
    [[void TVPExecuteExpression(const ttstr& content, iTJSDispatch2 *context, tTJSVariant *result)
{
	if(TVPScriptEngine)
	{
		iTJSConsoleOutput *output = TVPScriptEngine->GetConsoleOutput();
		TVPScriptEngine->SetConsoleOutput(NULL); // once set TJS console to null
		try
		{
			TVPScriptEngine->EvalExpression(content, result, context);
		}
		catch(...)
		{
			TVPScriptEngine->SetConsoleOutput(output);
			throw;
		}
		TVPScriptEngine->SetConsoleOutput(output);
	}
	else
	{
		TVPThrowInternalError;
	}
}
]]
    [[// Provided by tvp_android/base/ScriptMgnImpl.cpp.]]
    "use the Android script manager implementation instead of the desktop version"
)
ramen_patch_upstream_file(
    "base/ScriptMgnIntf.cpp"
    [[void TVPExecuteExpression(const ttstr& content, const ttstr &name, tjs_int lineofs, iTJSDispatch2 *context, tTJSVariant *result)
{
	if(TVPScriptEngine)
	{
		iTJSConsoleOutput *output = TVPScriptEngine->GetConsoleOutput();
		TVPScriptEngine->SetConsoleOutput(NULL); // once set TJS console to null
		try
		{
			TVPScriptEngine->EvalExpression(content, result, context, &name, lineofs);
		}
		catch(...)
		{
			TVPScriptEngine->SetConsoleOutput(output);
			throw;
		}
		TVPScriptEngine->SetConsoleOutput(output);
	}
	else
	{
		TVPThrowInternalError;
	}
}
]]
    [[// Provided by tvp_android/base/ScriptMgnImpl.cpp.]]
    "use the Android script manager implementation instead of the desktop version"
)
ramen_patch_upstream_file(
    "base/ScriptMgnIntf.cpp"
    [[void TVPExecuteStorage(const ttstr &name, tTJSVariant *result, bool isexpression,
	const tjs_char * modestr)
{
	TVPExecuteStorage(name, NULL, result, isexpression, modestr);
}
]]
    [[// Provided by tvp_android/base/ScriptMgnImpl.cpp.]]
    "use the Android script manager implementation instead of the desktop version"
)
ramen_patch_upstream_file(
    "base/ScriptMgnIntf.cpp"
    [[void TVPExecuteStorage(const ttstr &name, iTJSDispatch2 *context, tTJSVariant *result, bool isexpression,
	const tjs_char * modestr)
{
	// execute storage which contains script
	if(!TVPScriptEngine) TVPThrowInternalError;
	
	{ // for bytecode
		ttstr place(TVPSearchPlacedPath(name));
		ttstr shortname(TVPExtractStorageName(place));
		tTJSBinaryStream* stream = TVPCreateBinaryStreamForRead(place, modestr);
		if( stream ) {
			bool isbytecode = false;
			try {
				isbytecode = TVPScriptEngine->LoadByteCode( stream, result, context, shortname.c_str() );
			} catch(...) {
				delete stream;
				throw;
			}
			delete stream;
			if( isbytecode ) return;
		}
	}

	ttstr place(TVPSearchPlacedPath(name));
	ttstr shortname(TVPExtractStorageName(place));

	iTJSTextReadStream * stream = TVPCreateTextStreamForReadByEncoding(place, modestr,TVPScriptTextEncoding);
	ttstr buffer;
	try
	{
		stream->Read(buffer, 0);
	}
	catch(...)
	{
		stream->Destruct();
		throw;
	}
	stream->Destruct();

	if(TVPScriptEngine)
	{
		if(!isexpression)
			TVPScriptEngine->ExecScript(buffer, result, context,
				&shortname);
		else
			TVPScriptEngine->EvalExpression(buffer, result, context,
				&shortname);
	}
}
]]
    [[// Provided by tvp_android/base/ScriptMgnImpl.cpp.]]
    "use the Android script manager implementation instead of the desktop version"
)
ramen_patch_upstream_file(
    "base/ScriptMgnIntf.cpp"
    [[tTJSNativeClass * TVPCreateNativeClass_Scripts()
{
	tTJSNC_Scripts *cls = new tTJSNC_Scripts();

	// setup some platform-specific members

//----------------------------------------------------------------------

// currently none

//----------------------------------------------------------------------
	return cls;
}
]]
    [[// Provided by tvp_android/base/ScriptMgnImpl.cpp.]]
    "use the Android script manager implementation instead of the desktop version"
)
add_library(kirikiri_tvp_system STATIC
    "${kirikiri_upstream_SOURCE_DIR}/base/SystemIntf.cpp"
    "${kirikiri_upstream_SOURCE_DIR}/base/StorageIntf.cpp"
    "${kirikiri_upstream_SOURCE_DIR}/base/EventIntf.cpp"
    "${kirikiri_upstream_SOURCE_DIR}/msg/MsgIntf.cpp"
    "${kirikiri_upstream_SOURCE_DIR}/base/ScriptMgnIntf.cpp"
    "${kirikiri_upstream_SOURCE_DIR}/visual/BitmapIntf.cpp"
    "${kirikiri_upstream_SOURCE_DIR}/visual/GraphicsLoaderIntf.cpp"
    "${kirikiri_upstream_SOURCE_DIR}/visual/TransIntf.cpp"
    "${kirikiri_upstream_SOURCE_DIR}/visual/ComplexRect.cpp"
    "${kirikiri_upstream_SOURCE_DIR}/visual/gl/ResampleImage.cpp"
    "${kirikiri_upstream_SOURCE_DIR}/visual/gl/WeightFunctor.cpp"
    "${kirikiri_upstream_SOURCE_DIR}/visual/WindowIntf.cpp"
    "${kirikiri_upstream_SOURCE_DIR}/visual/LayerIntf.cpp"
    "${kirikiri_upstream_SOURCE_DIR}/visual/LayerManager.cpp"
    "${kirikiri_upstream_SOURCE_DIR}/visual/LayerBitmapIntf.cpp"
    "${kirikiri_upstream_SOURCE_DIR}/visual/RectItf.cpp"
    "${kirikiri_upstream_SOURCE_DIR}/visual/FontSystem.cpp"
    tvp_android/base/SystemImpl.cpp
    tvp_android/base/SystemServices.cpp
    tvp_android/msg/AndroidMessageCatalog.cpp
    tvp_android/base/StorageImpl.cpp
    tvp_android/base/ScriptMgnImpl.cpp
    tvp_android/base/AndroidTvpStubs.cpp
    tvp_android/visual/BitmapInfomation.cpp
    tvp_android/visual/AndroidBitmap.cpp
    tvp_android/utils/AndroidThreadImpl.cpp
    tvp_android/visual/GraphicsLoaderImpl.cpp
    tvp_android/visual/AndroidFontSystem.cpp
    tvp_android/visual/DrawDeviceBase.cpp
    tvp_android/visual/BasicDrawDevice.cpp
    tvp_android/visual/WindowImpl.cpp
    tvp_android/visual/LayerImpl.cpp
)
target_include_directories(kirikiri_tvp_system
    BEFORE PRIVATE
        "${CMAKE_CURRENT_SOURCE_DIR}/tvp_android/base"
        "${CMAKE_CURRENT_SOURCE_DIR}/tvp_android/visual"
        "${CMAKE_CURRENT_SOURCE_DIR}/tvp_android/utils"
)
target_include_directories(kirikiri_tvp_system
    PUBLIC
        "${kirikiri_upstream_SOURCE_DIR}/tjs2"
        "${kirikiri_upstream_SOURCE_DIR}/base"
        "${kirikiri_upstream_SOURCE_DIR}/visual"
        "${kirikiri_upstream_SOURCE_DIR}/visual/gl"
        "${kirikiri_upstream_SOURCE_DIR}/sound"
        "${kirikiri_upstream_SOURCE_DIR}/msg"
        "${kirikiri_upstream_SOURCE_DIR}/msg/win32"
        "${kirikiri_upstream_SOURCE_DIR}/utils"
)
target_include_directories(kirikiri_tvp_system PRIVATE "${ramen_stb_SOURCE_DIR}")
target_link_libraries(kirikiri_tvp_system PUBLIC kirikiri_tjs2 kirikiri_tlg)
target_compile_features(kirikiri_tvp_system PUBLIC cxx_std_17)
target_compile_definitions(kirikiri_tvp_system PUBLIC UNICODE _UNICODE)
target_compile_options(kirikiri_tvp_system PRIVATE
    -Wno-deprecated-declarations
    -Wno-register
    -Wno-unused-parameter
    $<$<COMPILE_LANGUAGE:CXX>:-include>
    $<$<COMPILE_LANGUAGE:CXX>:${CMAKE_CURRENT_SOURCE_DIR}/tlg_portable_compat/android_tjs_global_using.h>
)

add_library(ramen_kirikiri SHARED ramen_kirikiri_jni.cpp)
target_include_directories(ramen_kirikiri PRIVATE
    "${kirikiri_upstream_SOURCE_DIR}/tjs2"
    "${kirikiri_upstream_SOURCE_DIR}/visual"
    "${CMAKE_CURRENT_SOURCE_DIR}/tvp_android/base"
    "${ramen_stb_SOURCE_DIR}"
)
target_compile_features(ramen_kirikiri PRIVATE cxx_std_17)
target_compile_definitions(ramen_kirikiri PRIVATE
    STB_VORBIS_NO_STDIO
    STB_VORBIS_NO_COMMENTS
    STB_VORBIS_MAX_CHANNELS=2
)
target_compile_options(ramen_kirikiri PRIVATE
    -Wall -Wextra -Wno-unused-parameter
    -Wno-register
    $<$<COMPILE_LANGUAGE:CXX>:-include>
    $<$<COMPILE_LANGUAGE:CXX>:${CMAKE_CURRENT_SOURCE_DIR}/tlg_portable_compat/android_tjs_global_using.h>
)
target_link_libraries(ramen_kirikiri PRIVATE
    kirikiri_tjs2
    kirikiri_tlg
    kirikiri_tvp_system
    ramen_stb_vorbis
    android
    log
    aaudio
)

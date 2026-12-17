# KiriKiriZ Android NDK runtime: source and licence audit

## Pinned upstream sources

The Android native build fetches immutable upstream revisions with CMake FetchContent:

| Component | Revision | Included source | Licence |
|---|---|---|---|
| KiriKiriZ core | `krkrz/krkrz@fd5c4baa6a2ef5978db1bd043634351f48667daf` | `tjs2/*.cpp` and standalone `tjs2/*.cc` translation units (the generated include-only `tjsDateWordMap.cc` is excluded as a separate unit and remains included by `tjsDateParser.cpp`), `visual/LoadTLG.cpp`, `visual/tvpgl.c` | Upstream project licence; officially described as equivalent to BSD-3-Clause |
| Oniguruma | `krkrz/oniguruma@cf93dc215068860343dc49b104806d50f967fada` | Upstream C regexp library used by TJS2 | BSD-2-Clause |
| stb_vorbis | `nothings/stb@033efa1bcb750136ac98e997d53833b758e0089b` | Only `stb_vorbis.c`, for Ogg Vorbis decode | Public Domain; MIT alternative also supplied by upstream |

The upstream KiriKiriZ root `LICENSE`, the exact Oniguruma `COPYING` text, and the pinned stb `LICENSE` are packaged under `app/src/main/assets/licenses/`. Preserve these notices with source and binary distributions. KiriKiriZ's licence also prohibits using contributor or organisation names to endorse derived products without prior written permission.

## Explicitly excluded

The CMake checkout sets `GIT_SUBMODULES ""` and `GIT_SUBMODULES_RECURSE FALSE`. It does not initialize optional upstream submodules. In particular this build does **not** compile or link:

- FreeType (upstream bundle lists FTL/GPLv2 dual licensing; excluded under the repository's BSD/Zlib-only policy).
- Plugins or plugin SDKs.
- All stb modules other than `stb_vorbis.c`; the dependency is not linked as a general stb bundle.
- Win32 application, UI, DirectShow, DirectSound or platform backend sources.
- libjpeg-turbo, libpng, jxrlib, baseclasses, SDL, FAudio, miniaudio, or other separately licensed integrations.
- KiriKiri-specific game ciphers, codecs or proprietary extensions.

No GPL code is included in this native target. Android output uses NDK/system APIs rather than copying a third-party desktop/mobile backend.

## Android host components

- **TJS2 VM:** built from the upstream `tjs2` implementation, including its generated parser and Oniguruma-backed RegExp support.
- **Image loading:** PNG/JPEG byte streams read through TVP `Storage` are passed over JNI to Android `BitmapFactory`; TLG-prefixed inputs use the pinned upstream `TVPLoadTLG` implementation from `visual/LoadTLG.cpp` and pixel primitives from `visual/tvpgl.c`. Decoded images are drawn into the Android Layer bitmap. This is not the upstream `TVPLoadGraphic` registry and does not support every upstream graphic format or province-image metadata.
- **Graphics output:** decoded BGRA pixels are copied to an Android `ANativeWindow` using `WINDOW_FORMAT_RGBA_8888`. The TJS Android `Window`/`Layer` compatibility bridge allocates per-window/per-layer Android `Bitmap` buffers, composites visible layers in z-order to a `Canvas`, and presents on `Window.update()`/`show()`.
- **Audio:** the pinned upstream `stb_vorbis.c` decodes mono/stereo Ogg Vorbis to bounded PCM; NDK `AAudio` plays the decoded stream. Other game audio codecs are not included.
- **Fonts:** text is rasterized with Android's platform `Typeface`, `TextPaint`, `StaticLayout` and `Canvas`; no FreeType or bundled GPL font engine is used.
- **Native TVP services:** the build compiles the original upstream `base/SystemIntf.cpp` and `base/StorageIntf.cpp`. The Android host registers `System`, `Storages` and `Scripts` in TJS2. Android `TVPAddAtExitHandler` stores priority-ordered cleanup callbacks and drains them at process exit. `System` uses Android platform properties; `Storages` uses the upstream name/search/archive manager plus Android media. `Scripts` is an Android subset built against the original `ScriptMgnIntf.h` API; the full upstream script-manager bootstrap is not linked because it initializes unavailable Font/Window/Layer/Plugin/Video classes.
- **XP3/SAF I/O:** Kotlin retains ownership of archive parsing and storage permissions. `KirikiriXp3ContentSource.openSaf` reads a SAF document to a bounded cache file, parses it with `Xp3ArchiveReader`, and exposes `listEntryNames`, `readEntryBytes` and `readEntryText`. The native `xp3:` media indexes entries from Kotlin and opens each stream through JNI callbacks into the Kotlin parser; native code does not parse/decompress XP3 or open Android `content://` URIs.
- **Direct game folders:** `StorageImpl.cpp` also registers a read-only `game://active/` media through JNI. `KirikiriNativeRuntime.mountGame(context, record)` resolves the library record via `GameStorage.resolveGameDirectory` before mounting the existing directory. The native VFS rejects path traversal and symlink components and does not write below game roots.

## Native TVP/KAG3 backend boundary

The pinned upstream separates portable TVP interfaces from platform implementations. The current Android CMake target compiles the original `SystemIntf.cpp` and `StorageIntf.cpp`, with Android-specific service/media implementations. The remaining platform boundaries are:

| TJS global | Portable upstream implementation | Platform factory/backend in the pinned tree | Android work still required |
|---|---|---|---|
| `Window` | `visual/WindowIntf.cpp`, `visual/WindowIntf.h` | `visual/win32/WindowImpl.cpp`, `visual/win32/WindowImpl.h` | Provide the platform `tTJSNI_Window` and draw-device integration against Android Surface/Canvas, including window events and lifecycle. |
| `Layer` | `visual/LayerIntf.cpp`, `visual/LayerIntf.h` | `visual/win32/LayerImpl.cpp`, `visual/win32/LayerImpl.h` | Provide the Android `tTJSNI_Layer` and a bitmap/draw backend compatible with the upstream layer manager. |
| `Storages` | `base/StorageIntf.cpp`, `base/StorageIntf.h` | `base/win32/StorageImpl.cpp`, `base/win32/StorageImpl.h` | The Android backend supplies `xp3:` via the Kotlin parser/JNI callback and read-only `game://active/` via the validated direct game folder. Writes, generic SAF tree streams and network media are not implemented. |
| `WaveSoundBuffer` | `sound/WaveIntf.cpp`, `sound/WaveIntf.h` | `sound/win32/WaveImpl.cpp`, `sound/win32/WaveImpl.h` | Implement the upstream sound-buffer instance contract on top of the Android Ogg/AAudio path; the current Kotlin facade is not that native instance. |
| `System` | `base/SystemIntf.cpp`, `base/SystemIntf.h` | `base/win32/SystemImpl.cpp` | Android `SystemImpl.cpp`/`SystemServices.cpp` are linked and the native class is registered; several lifecycle, logging and graphics-cache services remain partial/no-op. |
| `Scripts` | `base/ScriptMgnIntf.cpp`, `base/ScriptMgnIntf.h` | `tTJSNC_Scripts` is normally defined by the generic script manager. | Android `ScriptMgnImpl.cpp` implements the `Scripts` `exec`/`eval`/`execStorage`/`evalStorage` subset against the original header and VM; the full upstream `ScriptMgnIntf.cpp` bootstrap and its other TVP class dependencies remain excluded. |

The upstream headers include platform-specific implementation headers (for example `WindowIntf.h` includes `WindowImpl.h`, `LayerIntf.h` includes `LayerImpl.h`, and `WaveIntf.h` includes `WaveImpl.h`). The corresponding Win32 sources depend on Windows UI, DirectSound, COM, and the desktop draw-device stack. They cannot be linked unchanged into the Android NDK target or made Android-compatible merely by adding the Kotlin adapters to the source list.

The next native-port stage must add Android implementations for `Window`, `Layer` and `WaveSoundBuffer`, then complete event/input and KAG3 startup/lifecycle integration. The Android `Window`/`Layer` globals now expose a limited TJS bridge: create/present/resize/close a Surface window; create bitmap layers; clear, draw text, fill rectangles, load PNG/JPEG/TLG, move, resize, toggle visibility, set opacity and z-order. Android touch events are forwarded to `onTouchDown`/`onTouchMove`/`onTouchUp` properties on the active TJS Window. This bridge is not the upstream native `tTJSNI_Window`/`tTJSNI_BaseLayer`, does not instantiate `tTVPLayerManager`, and does not provide layer hit-testing, focus/capture, transitions or the full event loop. The upstream common `visual/WindowIntf.cpp` and `visual/LayerIntf.cpp` are still not compiled; a separate Android platform `WindowImpl`/`LayerImpl`/DrawDevice and bitmap backend remain required for a true native TVP implementation. A successful `.tjs` read from an XP3 archive or direct game directory does not prove representative `.ks` scenario compatibility.

## Runtime scope and limitations

This is a partial host foundation, not yet the complete TVP/KAG runtime. It can execute plain TJS2 source, register native `System`/`Storages`/`Scripts` objects, execute scripts from the Kotlin-backed XP3 VFS and a directly mounted read-only game folder, decode TLG5/6 and Ogg Vorbis, render text through Android system fonts, and present pixels to a Surface. Native TVP `Window`/`Layer` from upstream `WindowIntf.cpp`/`LayerIntf.cpp`, `WaveSoundBuffer`, full upstream `ScriptMgnIntf.cpp` initialization, KAG3 startup and scenario lifecycle are not yet wired into the TJS global object. PNG/JPEG use Android `BitmapFactory` through the bridge; JXR and other unsupported formats, game-specific encryption, video playback, additional game-audio codecs, saves and full TVP input/focus/capture handling remain incomplete. Existing game compatibility must not be inferred from the current adapter layer alone.

## Reproducible build

Gradle pins Android NDK `28.2.13676358` and CMake `3.22.1`; supported APK ABIs are `arm64-v8a` and `x86_64`. CMake fetches the three immutable Git commits above and deliberately leaves every KiriKiriZ optional submodule disabled. Only the single stb decoder translation unit is compiled from the stb checkout.

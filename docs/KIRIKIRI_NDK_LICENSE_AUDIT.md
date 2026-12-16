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
- **TLG:** calls the original upstream `TVPLoadTLG` implementation from `visual/LoadTLG.cpp` and pixel primitives from `visual/tvpgl.c`. A tiny Android-only message shim replaces the desktop TVP message catalogue; it does not reimplement TLG algorithms.
- **Graphics output:** decoded BGRA pixels are copied to an Android `ANativeWindow` using `WINDOW_FORMAT_RGBA_8888`.
- **Audio:** the pinned upstream `stb_vorbis.c` decodes mono/stereo Ogg Vorbis to bounded PCM; NDK `AAudio` plays the decoded stream. Other game audio codecs are not included.
- **Fonts:** text is rasterized with Android's platform `Typeface`, `TextPaint`, `StaticLayout` and `Canvas`; no FreeType or bundled GPL font engine is used.
- **TVP-shaped Android services:** `KirikiriTvpPlatformAdapters.kt` provides Surface-backed Window/Layer, XP3 Storages and Ogg-backed WaveSoundBuffer adapters. These are app-side Android adapters, not the upstream C++ `tTJSNC_Window`/`tTJSNC_Layer` and Win32 `WindowImpl`/`LayerImpl` classes. Full native TVP object registration and KAG3 bootstrap compatibility remain unfinished.
- **XP3/SAF I/O:** Kotlin retains ownership of archive parsing and storage permissions. `KirikiriXp3ContentSource.openSaf` reads a SAF document to a bounded cache file, parses it with `Xp3ArchiveReader`, and exposes `readEntryBytes`/`readEntryText`. JNI requests script text via `readEntryText(String)`; native code does not open Android `content://` URIs.

## Native TVP/KAG3 backend boundary

The pinned upstream separates portable TVP interfaces from platform implementations. The current Android CMake target intentionally does not include these TVP implementation files:

| TJS global | Portable upstream implementation | Platform factory/backend in the pinned tree | Android work still required |
|---|---|---|---|
| `Window` | `visual/WindowIntf.cpp`, `visual/WindowIntf.h` | `visual/win32/WindowImpl.cpp`, `visual/win32/WindowImpl.h` | Provide the platform `tTJSNI_Window` and draw-device integration against Android Surface/Canvas, including window events and lifecycle. |
| `Layer` | `visual/LayerIntf.cpp`, `visual/LayerIntf.h` | `visual/win32/LayerImpl.cpp`, `visual/win32/LayerImpl.h` | Provide the Android `tTJSNI_Layer` and a bitmap/draw backend compatible with the upstream layer manager. |
| `Storages` | `base/StorageIntf.cpp`, `base/StorageIntf.h` | `base/win32/StorageImpl.cpp`, `base/win32/StorageImpl.h` | Bind upstream storage streams and path/media lookup to the Kotlin XP3/SAF content provider rather than Win32 local-file and COM stream services. |
| `WaveSoundBuffer` | `sound/WaveIntf.cpp`, `sound/WaveIntf.h` | `sound/win32/WaveImpl.cpp`, `sound/win32/WaveImpl.h` | Implement the upstream sound-buffer instance contract on top of the Android Ogg/AAudio path; the current Kotlin facade is not that native instance. |
| `System` | `base/SystemIntf.cpp`, `base/SystemIntf.h` | `base/win32/SystemImpl.cpp` | Supply Android platform properties and the system services expected by the portable class. |
| `Scripts` | `base/ScriptMgnIntf.cpp`, `base/ScriptMgnIntf.h` | The class is defined in the generic script manager; the manager's global initialization registers additional TVP classes and services. | Integrate the script-manager lifecycle with the Android VM and satisfy its registration dependencies; registering this class alone does not provide the KAG3 environment. |

The upstream headers include platform-specific implementation headers (for example `WindowIntf.h` includes `WindowImpl.h`, `LayerIntf.h` includes `LayerImpl.h`, and `WaveIntf.h` includes `WaveImpl.h`). The corresponding Win32 sources depend on Windows UI, DirectSound, COM, and the desktop draw-device stack. They cannot be linked unchanged into the Android NDK target or made Android-compatible merely by adding the Kotlin adapters to the source list.

The next native-port stage must add Android implementations of these upstream platform contracts, wire their factories into the TJS global registration/lifecycle, and validate a real KAG3 bootstrap plus representative `.ks` execution. Until those steps pass, the six globals and general KAG3 playability must remain marked as incomplete. The Kotlin adapter classes remain useful Android primitives, but they are not substitutes for upstream `tTJSNC_*`/`tTJSNI_*` registration.

## Runtime scope and limitations

This is a partial host foundation, not yet the complete TVP/KAG runtime. It can execute plain TJS2 source, retrieve XP3 entries through the Kotlin/JNI callback, decode TLG5/6 and Ogg Vorbis, render text through Android system fonts, and present pixels to a Surface. App-side Window/Layer/Storages/WaveSoundBuffer adapters exist, but the upstream native TVP Window/Layer class registration, complete storage media manager, KAG3 startup script and scenario lifecycle are not yet wired into the TJS global object. JPEG/PNG/JXR decoders, game-specific encryption, video playback, additional game-audio codecs, saves and full input/events remain incomplete. Existing game compatibility must not be inferred from the current adapter layer alone.

## Reproducible build

Gradle pins Android NDK `28.2.13676358` and CMake `3.22.1`; supported APK ABIs are `arm64-v8a` and `x86_64`. CMake fetches the three immutable Git commits above and deliberately leaves every KiriKiriZ optional submodule disabled. Only the single stb decoder translation unit is compiled from the stb checkout.

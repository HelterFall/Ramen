# KiriKiriZ Android NDK runtime: source and licence audit

## Pinned upstream sources

The Android native build fetches immutable upstream revisions with CMake FetchContent:

| Component | Revision | Included source | Licence |
|---|---|---|---|
| KiriKiriZ core | `krkrz/krkrz@fd5c4baa6a2ef5978db1bd043634351f48667daf` | `tjs2/*.cpp`, `tjs2/*.cc`, `visual/LoadTLG.cpp`, `visual/tvpgl.c` | Upstream project licence; officially described as equivalent to BSD-3-Clause |
| Oniguruma | `krkrz/oniguruma@cf93dc215068860343dc49b104806d50f967fada` | Upstream C regexp library used by TJS2 | BSD-2-Clause |

The upstream KiriKiriZ root `LICENSE` and the exact Oniguruma `COPYING` text are packaged under `app/src/main/assets/licenses/`. Preserve these notices with source and binary distributions. KiriKiriZ's licence also prohibits using contributor or organisation names to endorse derived products without prior written permission.

## Explicitly excluded

The CMake checkout sets `GIT_SUBMODULES ""` and `GIT_SUBMODULES_RECURSE FALSE`. It does not initialize optional upstream submodules. In particular this build does **not** compile or link:

- FreeType (upstream bundle lists FTL/GPLv2 dual licensing; excluded under the repository's BSD/Zlib-only policy).
- Plugins or plugin SDKs.
- Win32 application, UI, DirectShow, DirectSound or platform backend sources.
- libjpeg-turbo, libpng, jxrlib, baseclasses, SDL, FAudio, miniaudio, or other separately licensed integrations.
- KiriKiri-specific game ciphers, codecs or proprietary extensions.

No GPL code is included in this native target. Android output uses NDK/system APIs rather than copying a third-party desktop/mobile backend.

## Android host components

- **TJS2 VM:** built from the upstream `tjs2` implementation, including its generated parser and Oniguruma-backed RegExp support.
- **TLG:** calls the original upstream `TVPLoadTLG` implementation from `visual/LoadTLG.cpp` and pixel primitives from `visual/tvpgl.c`. A tiny Android-only message shim replaces the desktop TVP message catalogue; it does not reimplement TLG algorithms.
- **Graphics output:** decoded BGRA pixels are copied to an Android `ANativeWindow` using `WINDOW_FORMAT_RGBA_8888`.
- **Audio output:** a small PCM tone/output path uses NDK `AAudio`. It is a host audio smoke/output API, not a decoder for game audio formats.
- **XP3/SAF I/O:** Kotlin retains ownership of archive parsing and storage permissions. `KirikiriXp3ContentSource.openSaf` reads a SAF document to a bounded cache file, parses it with `Xp3ArchiveReader`, and exposes `readEntryBytes`/`readEntryText`. JNI requests script text via `readEntryText(String)`; native code does not open Android `content://` URIs.

## Runtime scope and limitations

This is a minimal native foundation, not yet the complete TVP/KAG runtime. It can execute plain TJS2 source, retrieve XP3 entries through the Kotlin/JNI callback, decode TLG5/6, present pixels to a Surface, and emit a short PCM tone. It does not yet register the full TVP object model, KAG scenario engine, font rendering, JPEG/PNG/JXR decoders, game-specific encryption, video playback, or game-audio decoders. Existing game compatibility must not be inferred from TJS2 VM availability alone.

## Reproducible build

Gradle pins Android NDK `28.2.13676358` and CMake `3.22.1`; supported APK ABIs are `arm64-v8a` and `x86_64`. CMake fetches the two immutable Git commits above and deliberately leaves every other upstream submodule disabled.

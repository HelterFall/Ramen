# Engine Compatibility

This document is a research matrix, not a list of fully supported engines.

## Status meanings

- **MVP candidate:** first implementation target; still requires a working prototype.
- **Research:** investigate feasibility, maintenance, and licensing.
- **Parser available:** a bounded format parser exists; this does not imply a playable runtime.
- **Later:** deliberately outside the first implementation.
- **Supported:** only after repeatable tests pass on declared Android versions and devices.

At project start, **no engine is supported yet**.

## Candidate matrix

| Engine / format | Status | Reason / next validation |
|---|---|---|
| Self-contained HTML5 projects | MVP candidate | Test local assets, relative URLs, audio, orientation, and navigation inside a hardened WebView. |
| TyranoScript HTML5 exports | MVP candidate | TyranoScript is HTML5-based; validate representative exported projects and their dependencies rather than assuming every export works. |
| Ren'Py | Research | Official Android workflow is packaging-oriented and produces an APK/AAB for each game. Investigate whether a reusable embedded runtime is practical before promising folder-based playback. |
| KiriKiri / KAG | **XP3 parser + partial Android host adapters** | Ramen parses/extracts standard XP3, bridges SAF-backed XP3 to JNI, and builds upstream TJS2/TLG5/6 plus pinned stb_vorbis. Android Typeface/Canvas and Surface-backed Window/Layer/Storages/WaveSoundBuffer adapters are available. Native upstream TVP class registration, complete KAG3 boot/scenario support, encryption, additional codecs, input/events, saves and lifecycle remain incomplete. See [XP3 support](KIRIKIRI_XP3_SUPPORT.md) and the [NDK licence audit](KIRIKIRI_NDK_LICENSE_AUDIT.md). |
| ONScripter | Later / research | Consider after the first runtime and compatibility test system exist. |
| Native/proprietary Windows VN engines | Research | Start with PE architecture/import metadata and byte-level container identification. Each engine family requires independent format evidence and a feasibility report; no Windows executable is launched by the inspector. |
| Unity-based visual novels | Later | Unity is a general-purpose engine; version and build variations make this a separate, substantial compatibility project. |

## Native / proprietary engine research

The first tooling step is read-only inspection, not emulation. Ramen currently reports common executable and container signatures and bounded PE header fields. It does not execute Windows binaries or claim compatibility with any engine based on filenames. See [Engine Research](ENGINE_RESEARCH.md), [Format Registry](FORMAT_REGISTRY.md), and [Development Log](DEVELOPMENT_LOG.md) for the evidence record and next steps.

## Important distinctions

- A ZIP file is a container, not a game engine.
- A folder containing HTML files is not automatically a supported HTML5 game.
- A game can be recognized without being launchable.
- A runtime may support only some versions or features of an engine.
- A title-specific patch must be recorded as such; it must not be presented as general engine support.

## HTML5 / TyranoScript validation checklist

Use original, small test projects. Record:

- entry point detection (for example, `index.html`);
- relative asset paths and nested directories;
- JavaScript execution and browser API requirements;
- audio playback and user-gesture requirements;
- screen orientation and viewport scaling;
- save/load behavior (for example, local storage or IndexedDB);
- browser dialogs, external links, and downloads;
- network dependencies;
- performance and memory behavior;
- behavior after app pause, resume, and process recreation.

TyranoScript describes itself as an HTML5-based engine and lists browser and mobile distribution targets. That makes it a sensible candidate for validation, not a guarantee of compatibility with every exported project.

Reference: https://tyranoscript.com/usage/tutorial/about

## Ren'Py validation questions

Ren'Py's official Android documentation describes a packaging workflow using its Android Packaging Tool, producing an installable Android package for a game. Before integration, answer:

1. Is there a supported reusable runtime API for a host app?
2. Can a game folder be loaded without rebuilding its APK?
3. Which native libraries and Android components are required?
4. What are the consequences for app size, ABI coverage, updates, and save storage?
5. Which licence notices and source-distribution obligations apply?

Official reference: https://www.renpy.org/doc/html/android.html

## KiriKiri validation questions

The XP3 parser and a partial KiriKiriZ native foundation are now present. Remaining validation includes:

- KiriKiri2, KiriKiri Z and vendor-fork compatibility;
- native upstream TVP Window/Layer/Storages/WaveSoundBuffer registration and complete KAG3 bootstrap/scenario execution;
- title-specific XP3 encryption, index obfuscation and EXE-embedded archives;
- script encodings beyond UTF-8 / BOM-marked UTF-16 unless a caller supplies a charset;
- game image formats beyond upstream TLG5/6, including licensed JPEG/PNG/JXR components;
- game audio codecs, movie playback, font rendering and input mapping;
- save data, orientation, pause/resume, lifecycle and device/ABI testing;
- title-by-title runtime compatibility with legally obtained sample projects.

The native host builds upstream TJS2 and original TLG5/6, with a pinned stb_vorbis Ogg decoder. Android Typeface/Canvas provides text rasterization; NDK `ANativeWindow` / `AAudio` provide output. Kotlin adapters model the basic TVP Window/Layer/Storages/WaveSoundBuffer responsibilities, but they are not yet the upstream C++ TVP classes and are not injected as the complete KAG3 TJS global object model. Plain TJS2 execution is not equivalent to KAG support.

Only the audited BSD-style KiriKiriZ core, BSD-2-Clause Oniguruma and the single stb_vorbis file (Public Domain/MIT) are included in the native target. FreeType and plugin modules remain excluded. See [KiriKiri XP3 support](KIRIKIRI_XP3_SUPPORT.md) and the [NDK licence audit](KIRIKIRI_NDK_LICENSE_AUDIT.md).

## Compatibility record template

For every tested title, record:

- game title and version;
- engine and engine version, if known;
- source format and archive layout;
- Ramen build / commit;
- Android version and device / ABI;
- launch result;
- tested features (audio, saves, orientation, pause/resume);
- known issues;
- whether a workaround or game-specific patch is required.

Never upload copyrighted game files or private user game data as test fixtures. Use original or appropriately licensed samples.

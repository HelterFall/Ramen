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
| KiriKiri / KAG | **XP3 parser available; runtime research** | Ramen validates standard XP3 headers, raw/zlib index blocks, continuation pointers, File/info/segm/adlr/time metadata, v3 hnfn filename aliases and raw/zlib file segments. Game-specific encryption is detected but not decrypted. TJS2/KAG execution, rendering, audio, saves and Android lifecycle remain unimplemented. See [KiriKiri XP3 support](KIRIKIRI_XP3_SUPPORT.md). |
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

The XP3 parser is the first KiriKiri-specific layer. Remaining runtime research includes:

- KiriKiri2, KiriKiri Z and vendor-fork compatibility;
- TJS2 and KAG parsing/execution semantics;
- title-specific XP3 encryption and index obfuscation;
- XP3 embedded in EXE containers;
- image codecs (including TLG), audio/codecs, movies and font handling;
- rendering, input, orientation, save data and Android lifecycle;
- existing mobile runtimes, native library requirements, Android ABI/API coverage and licence obligations.

A mobile runtime project such as PocketKrKr remains a research lead; no external runtime has been copied into this repository or linked into the app. Review licence obligations before integrating any existing engine implementation.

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

# NScripter / ONScripter Runtime Decision

**Ramen status:** engine can be detected; playback is not supported.  
**Decision:** use the existing native ONScripter implementation. Do not build a second script VM, renderer, archive decoder, or audio engine in Kotlin.

## Upstream implementation

The preferred Android-capable upstream is [OnscripterYuri](https://github.com/YuriSizuku/OnscripterYuri), currently inspected at commit `c8d053c1af1e80900974ee184d645b1bdf03bc74` (2026-11-21). It is a C++ ONScripter fork built on SDL2. Its README documents Android support, Shift-JIS/GBK/UTF-8 script encodings, and Android scoped-storage / Storage Access Framework support. Its Android project is already present at `src/onsyuri_android`; it builds the native engine through CMake and provides an SDL activity plus JNI callbacks for storage and video.

The Android project is not a Maven/Gradle library that can be added with one dependency. Ramen would need to embed/adapt its SDL activity and native CMake build, then pass the selected game's root and engine options to the upstream runtime. The engine should continue to own script parsing, command execution, archive compression, image decoding, audio, and save semantics.

## Entry-file behavior verified in upstream source

The current upstream `ScriptHandler::readScript()` checks root-level entry files in this order:

1. `0.txt`, then `00.txt`;
2. `nscr_sec.dat`, `nscript.___`, or `nscript.dat`;
3. `onscript.nt2` or `onscript.nt3`.

For plain-text scripts it also reads numbered `.txt` segments. In particular:

- `arc.nsa` / `arc.sar` by themselves are resource archives, not an entry script.
- `1.txt` by itself is a segment, not a game entry point.
- `0.utf` is not one of the entry names selected by this upstream `ScriptHandler`; UTF-8 is selected with the engine's `--enc:utf8` option for its supported script files.
- Legacy `nscript.dat` decoding with XOR `0x84` is present in the upstream script reader. Protected variants have their own distinct handling; they are not all the same XOR format.
- The upstream archive reader handles more than stored and SPB entries; it has NBZ and LZSS paths as well.

Ramen's detector now treats the known root-level script filenames as **detection evidence only** and returns `DETECTED_UNSUPPORTED`. It does not infer a runnable game from an archive filename or a numbered segment.

## Why PR #33 is not an engine integration

[PR #33](https://github.com/HelterFall/Ramen/pull/33) adds a Kotlin VM, Compose player, audio/save code, and custom archive/script decoders rather than integrating the upstream engine. The VM is a partial command implementation; the archive reader explicitly leaves LZSS and NBZ unsupported. Most tests use synthetic fixtures, not a compatibility suite run against real NScripter projects and the upstream runtime. The detector in that PR also labels archive-only, numbered-segment-only, and `.utf`-only folders as `PARSER_AVAILABLE` and exposes the custom player as launchable. That status is not justified by the upstream engine contract.

Keep PR #33 as a draft; do not merge it as NScripter playback support.

## Integration blockers and work required

1. **Resolve licensing first.** The upstream OnscripterYuri repository is GPL-2.0. Ramen currently has no root `LICENSE` file and GitHub reports no repository licence. Linking or distributing the upstream engine with Ramen requires an explicit licensing/distribution decision and compliance with the upstream licence. Do not copy upstream sources or ship a combined binary until this is settled.
2. Pin the selected upstream commit and build its existing Android CMake/native target for the ABIs Ramen intends to support. Keep the upstream notices and the complete corresponding source.
3. Add a thin Android adapter only: launch lifecycle, game-root handoff, SAF/JNI file access, engine options (including script encoding), orientation, pause/resume, and audio focus. Do not reimplement engine behavior in Kotlin.
4. Add repeatable compatibility tests against upstream using original or appropriately licensed small fixtures: a plain `0.txt` game, `00.txt`, legacy `nscript.dat`, protected script variants where supported, SAR/NSA archives using each supported codec, and representative commands. Verify at least one full scene render on Android before changing the status from `DETECTED_UNSUPPORTED` to launchable.

## References

- [OnscripterYuri source and Android project](https://github.com/YuriSizuku/OnscripterYuri)
- [Original ONScripter source](https://github.com/ogapee/onscripter)
- [ONScripter documentation](https://ogapee.github.io/www/onscripter_en.html)
- [NScripter maintainer documentation](https://nscripter.com/nscripter/)
- Upstream source paths used for this audit: `src/onsyuri/ScriptHandler.cpp`, `src/onsyuri/SarReader.cpp`, `src/onsyuri/NsaReader.cpp`, and `src/onsyuri/onscripter_main.cpp`.

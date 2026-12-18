# KiriKiri XP3 support

## Scope and compatibility status

This branch adds a read-only XP3 archive parser/extractor, a Kotlin SAF-aware content provider, and a partial KiriKiriZ native runtime foundation. It still does **not** make arbitrary KiriKiri/KAG games playable.

Current state:

- XP3 signature validation.
- Original pointer header and extended `0x80` index-pointer header used by XP3 v2/v3.
- Raw and zlib-compressed index payloads.
- Continued index blocks.
- Top-level `File` chunks and `info`, `segm`, `adlr`, and `time` subchunks.
- v3-style `hnfn` filename-hash aliases.
- Multiple raw/zlib data segments per file.
- Bounded sizes, checked offsets, malformed-index rejection and a configurable parser limit set.
- Encrypted files remain visible in the index, but extraction fails explicitly until a title-specific cipher is implemented.

The parser itself does not handle EXE-embedded XP3 discovery, game-specific index or file encryption, LZ4/custom codecs, or script compilation/decompilation. The Android native host now builds upstream TJS2 and the original TLG5/6 decoder; JNI retrieves XP3 script text and resource bytes from the Kotlin provider. Full TVP/KAG services, game-specific ciphers, audio/video decoders, fonts, saves and lifecycle integration remain incomplete. A valid XP3 archive therefore yields `PARSER_AVAILABLE`, not `SUPPORTED_RUNTIME`.

## Native runtime foundation

The Android NDK/CMake target fetches pinned upstream KiriKiriZ and BSD-2-Clause Oniguruma sources. It builds the TJS2 VM and reuses the upstream TLG5/6 decoder; it does not reimplement either algorithm. JNI requests script text through `KirikiriXp3ContentSource.readEntryText` and arbitrary entry bytes through the Kotlin XP3 provider. SAF-selected XP3 files are copied to a bounded app-cache file before the same positional XP3 parser reads them.

The host can execute plain TJS2 scripts, decode TLG5/6 images and Ogg Vorbis, render text with Android system fonts, and present pixels through `ANativeWindow`. `KirikiriTvpPlatformAdapters.kt` adds app-side Surface-backed Window/Layer, XP3 Storages and Ogg-backed WaveSoundBuffer adapters. It is not yet the full upstream native TVP object model: `WindowIntf.cpp` and `LayerIntf.cpp` depend on platform-specific Win32 implementations and D3D draw devices, so those source files have not been linked into Android. Native TVP registration, KAG3 bootstrap/scenario lifecycle, image codecs beyond TLG, non-Ogg audio, input/events, save data and title-specific features remain incomplete. It cannot be considered game-compatible without title-specific tests. Exact source revisions, included files, exclusions and licence notices are recorded in [KiriKiri NDK licence audit](KIRIKIRI_NDK_LICENSE_AUDIT.md).

## Format notes

The standard 11-byte magic is:

```text
58 50 33 0D 0A 20 0A 1A 8B 67 01
```

The original header stores a little-endian 64-bit offset at byte 11. The extended header starts at the initial offset, has the 32-bit marker `0x80`, reserves the following eight bytes, then stores the index offset in the next 64-bit field. This is the extended pointer form emitted by GARbro for its XP3 version 2 and 3 writer paths.

An index block starts with a flag byte. Method bits `0x07` select raw (`0`) or zlib (`1`) encoding; bit `0x80` means that another 64-bit index pointer follows the current packed payload. A zlib index block stores packed and unpacked 64-bit lengths before the compressed bytes.

The decoded index is a sequence of little-endian chunk records: a four-byte tag, a 64-bit payload length and the payload. A `File` record contains:

- `info`: flags, uncompressed size, packed size, UTF-16LE name length and name;
- `segm`: zero or more 28-byte records with compression flags, archive-relative offset, uncompressed size and packed size;
- `adlr`: optional 32-bit hash/check value;
- `time`: optional 64-bit opaque timestamp value.

The v3 writer path in GARbro adds `hnfn` chunks mapping an `adlr` value to the original filename while storing a hash-derived name in `info`. The parser resolves this alias when the record is present. The time value is retained as raw data rather than assigned an epoch that the parser cannot prove.

## Safety and parser limits

The archive is treated as untrusted input. Declared sizes are checked before allocation or decompression. Index buffers, entry counts, block counts, segment counts, filenames and extracted file sizes have explicit upper limits. Segment offsets are checked against the source length. Extraction writes to a caller-provided stream and does not create filesystem paths from untrusted archive names.

The caller owns the `ReadOnlyRandomAccessSource`; the parser and extractor do not close it. Encrypted entries are not returned as plaintext. Unsupported compression methods fail explicitly rather than being guessed.

## Open-source references consulted

The implementation was independently written against the format behavior described by these public references; it does not copy their parser source into Ramen:

- [KiriKiri Z documentation: XP3 archive tool](https://wamsoft.github.io/krkrz_dev/en/guide/Xp3Tool/) — the official tool documentation for creating, listing, extracting and verifying XP3 archives.
- [KiriKiriZ source: XP3Archive.cpp](https://github.com/krkrz/krkrz/blob/master/base/XP3Archive.cpp) and [XP3Archive.h](https://github.com/krkrz/krkrz/blob/master/base/XP3Archive.h) — core archive/index/segment handling and encoding flags.
- [GARbro: ArcXP3.cs](https://github.com/kyororay/GARbro/blob/master/ArcFormats/KiriKiri/ArcXP3.cs) — index header variants, chunk records, segment structure and v3 filename-hash metadata.
- [KirikiriTools: Xp3IndexBuilder.cs](https://github.com/arcusmaximus/KirikiriTools/blob/master/Xp3Pack/Xp3IndexBuilder.cs) — a compact writer showing the standard `File/info/segm/adlr` chunk structure.

GARbro and KirikiriTools are useful interoperability references, not a blanket grant to copy their source or dependencies. If source code or a runtime is later incorporated, review and preserve the applicable license and notices before merging it.

## Tests

`Xp3ArchiveReaderTest` builds tiny original test archives in memory. It does not contain game data or copyrighted assets. The tests cover header/index variants, zlib/raw indices, continuation pointers, multiple segments, metadata, filename aliases, encrypted-file refusal and out-of-range data.

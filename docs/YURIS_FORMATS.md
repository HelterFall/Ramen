# YU-RIS format support — stage 1

This note records the public format facts used by the first Ramen implementation. It is not a claim of full engine compatibility.

## Integration points

- Folder and ZIP imports both call `VisualNovelDetector` after copying files into the app-private game directory. The YU-RIS detector therefore applies to both SAF folder imports and ZIP imports without a separate import path.
- The YPF reader uses the existing `ReadOnlyRandomAccessSource` abstraction. Reads are positional and bounded; extraction streams entry data instead of allocating buffers based on archive metadata.
- YU-RIS detection is separate from the System-NNN detector and runtime. A valid YPF or YSTB header reports parser availability, not a claim that scripts can be executed.

## YPF archive

The parser validates the 32-byte fixed header and each directory entry.

- Magic: `YPF\0`; public layouts start at version 200.
- Header fields: version, entry count, header size, followed by 16 reserved bytes.
- Entries contain a name hash, encrypted one-byte name length, encrypted CP932 name, file type, compression marker, uncompressed size, stored size, data offset and data hash.
- The name-size byte is XORed with `0xFF` and then mapped through a version-specific swap table.
- Name bytes use byte-wise XOR. The public default is `0xFF`; public version 290 uses `0xBF`, and version 500 uses `0xC9`. A caller can override the key for a title-specific variant.
- Versions below 300 store a directory length that excludes the fixed 32-byte header. Versions 300 and later store the absolute end offset of the directory.
- Versions below 477 use 32-bit data offsets; version 477 and later uses 64-bit offsets.
- Compression 0 is stored data; compression 1 is zlib-wrapped DEFLATE.

The implementation checks entry counts, directory boundaries, path depth, data ranges, expanded lengths and duplicate extraction paths. Extraction rejects absolute paths, drive-prefixed paths and parent traversal. File data is streamed and checked against the declared uncompressed length.

The parser preserves raw file type and hash values. It does not verify version-specific name/data hash algorithms, decode YCG graphics, resolve title-specific encryption variants beyond the explicit XOR override, or decrypt YSTB script sections.

## YSTB script header

YU-RIS compiled scripts are commonly stored as `.ybn` files named `ystXXXXX.ybn`; the four-byte content signature is `YSTB`.

- The fixed header is 32 bytes.
- Versions below 300 have one command byte stream followed by an expression section. The header provides command size, expression size and the absolute expression offset; three padding DWORDs must be zero.
- Versions 300 and later have command, argument, expression and line-number sections. Commands are 4 bytes each, arguments are 12 bytes each, and the line-number table contains one 4-byte value per command. The final padding DWORD must be zero.
- Script sections use a repeated four-byte XOR key, applied independently to each section. Public version 200 and 290 use different keys; custom titles can override them.

Stage 1 validates the header layout and all section boundaries only. It does not infer a custom key, decrypt script sections, parse command records, or interpret opcodes.

## Detection markers

Recognized YU-RIS binary markers are `YSCM`, `YSCF`, `YSER`, `YSTD`, `YSLB`, `YSVR`, `YSTL` and `YSTB`. Of these, only YPF archives and YSTB fixed headers have structural parsers in this stage. Other YBN marker files cause the engine to be detected without claiming parser availability.

## Deferred work

The next stages still need YSCM/YSCF/YSER/YSTD/YSLB/YSVR/YSTL parsers, YCG graphics decoding, YSTB section decryption and command decoding, script/resource resolution, runtime integration, and real-game fixtures/device validation. Standard image, audio and video payloads remain ordinary files after extraction.

## Format references and provenance

- [YU-RIS format notes](https://github.com/shimamura-sakura/yuri/blob/main/yuri.md) — public format analysis used to cross-check YPF and YSTB layouts and version-specific differences.
- [GARbro YPF reader](https://github.com/morkt/GARbro/blob/master/ArcFormats/YuRis/ArcYPF.cs) — MIT-licensed implementation consulted for the YPF directory and legacy filename length handling.
- [GARbro license](https://github.com/morkt/GARbro/blob/master/LICENSE) — MIT.

The Ramen implementation in this change is independently authored Kotlin. No GARbro source files or GPL-licensed code were copied into the repository. No game binaries or assets are included.

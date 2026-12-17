# YU-RIS format support — stages 1 and 2

This note records the public format facts used by Ramen's YU-RIS readers. Parsing and image decoding do not imply that a complete game can already be played.

## Integration points

- ZIP and SAF folder imports both call `VisualNovelDetector` after copying files into app-private storage. YU-RIS detection therefore works through both existing import routes.
- YPF uses the existing `ReadOnlyRandomAccessSource` abstraction and streams data to disk with path traversal protection.
- Parsed commands are data objects, not executed bytecode. The detector reports parser availability, not runtime compatibility.

## YPF archive

The parser validates the 32-byte fixed header and directory entries.

- Magic: `YPF\0`; public versions begin at 200.
- Header fields: version, entry count, header size and 16 reserved bytes.
- Entries contain a name hash, encrypted one-byte name length, encrypted CP932 name, file type, compression marker, uncompressed size, stored size, data offset and data hash.
- Name-size is XORed with `0xFF`, then transformed through the version-specific swap table.
- Name bytes use byte-wise XOR. The public default is `0xFF`; public version 290 uses `0xBF`, and version 500 uses `0xC9`. A caller can override the key for title-specific variants.
- Versions below 300 store a directory length excluding the fixed header. Versions 300 and later store the absolute directory end offset.
- Versions below 477 use 32-bit offsets; version 477 and later use 64-bit offsets.
- Compression 0 is stored data; compression 1 is zlib-wrapped DEFLATE.

The parser validates directory/data ranges and streams extraction. It rejects absolute paths, drive-prefixed paths, parent traversal and duplicate paths. It does not currently validate version-specific name/data hashes.

## YSCF project configuration

`YurisYscfgParser` validates the YSCF signature, two reserved DWORDs, the compile/display flags, image/sound slot arrays, thread/debug/audio/window/file-priority values, and the length-prefixed CP932 caption. Screen dimensions and caption size are bounded before use.

This stage parses settings but does not apply them to an Android player window or audio mixer.

## YSCM command definitions

`YurisYscmParser` reads the little-endian header, command list, named parameter metadata, 37 fixed error strings and 256 reserved bytes. Command-table order is the opcode index; a YSTB operand's parameter id indexes that command's parameter definition.

The command list is supplied to the YSTB decoder. Vendor-specific commands not present in the table remain labelled `UNKNOWN_n` rather than being silently assigned another meaning.

## YSTB command/operand bytecode

`YurisYstbHeaderParser` validates the 32-byte header and both public layouts. `YurisYstbBytecodeParser` supports:

- Legacy versions below 300: variable-length command records with inline operand descriptors and line numbers.
- Versions 300 and later: 4-byte command records, 12-byte operand descriptors, expression bytes and a 4-byte line-number table.
- Public section XOR keys: `0x07B4024A` for early scripts and `0xD36FAC96` from version 290; a title-specific key can be supplied explicitly.
- Expression VM framing: one opcode byte, a little-endian 16-bit operand length and that many payload bytes.
- Semantic command grouping for `WORD`, `CG`, `SOUND`, conditional/loop flow control, `GO`, `GOSUB` and `RETURN`.

`WORD` payloads are decoded as CP932 text. Other argument expressions are retained as parsed expression instructions with their raw operand bytes. The parser does not evaluate expressions or dispatch control flow.

## YCG and standard archive assets

`YurisYcgDecoder` supports YCG compression method 1: the 0x38-byte header is followed by two independent zlib streams. Their uncompressed byte ranges are concatenated into a row-major BGRA32 image buffer. The Android adapter converts the pixels to an ARGB bitmap.

Compression method 2 (`YSSnp`) is explicitly unsupported; it is also marked as unimplemented by the consulted GARbro reference.

The YPF asset router recognizes:
- PNG: validates the PNG signature and IHDR dimensions, then hands encoded bytes to Android `BitmapFactory`.
- BMP: validates a BITMAPINFOHEADER and dimensions, then hands encoded bytes to Android `BitmapFactory`.
- OGG/OGA: validates the `OggS` capture pattern and retains the encoded audio bytes for the Android media layer; `AndroidYurisAudioDataSource` exposes them to `MediaPlayer` through `MediaDataSource`.

These are resource decode/dispatch paths. No YU-RIS scene renderer or audio playback controller is added by this parser stage.

## Deferred runtime work

Still required for broad compatibility: expression evaluation, complete command/control-flow semantics, YSCM-version negotiation, YSCF runtime setting application, game-specific key discovery, YCG YSSnp decoding, title-specific extensions, full resource resolution, save/load and backlog services, end-to-end game fixtures, and device validation.

## Format references and provenance

- [YU-RIS format notes and bytecode analysis](https://github.com/shimamura-sakura/yuri/blob/main/yuri.md) — open reference for YPF, YSCF, YSCM, YSTB and expression VM layouts.
- [YU-RIS parser source: YSTB](https://github.com/shimamura-sakura/yuri/blob/main/yuri/fileformat/ystb.py) and [YSCM](https://github.com/shimamura-sakura/yuri/blob/main/yuri/fileformat/yscm.py) — consulted as factual format references, not copied into Ramen.
- [GARbro YPF reference](https://github.com/morkt/GARbro/blob/master/ArcFormats/YuRis/ArcYPF.cs) and [GARbro YCG reference](https://github.com/morkt/GARbro/blob/master/ArcFormats/YuRis/ImageYCG.cs) — MIT-licensed reference implementations.
- [GARbro license](https://github.com/morkt/GARbro/blob/master/LICENSE) — MIT.

The Ramen implementation in this branch is independently authored Kotlin. No GARbro source files, GPL code, game executables or game assets are included.


## Experimental stage 3 runtime

- YSVR declarations are parsed with scope, script id, variable id, type, dimensions and initial values. Numeric INT/FLT and string slots are held in an in-memory typed store with bounds-checked array access. Basic LET/typed assignment operands are applied when a compiled operand exposes a variable reference followed by its expression.
- The expression evaluator supports documented integer/float/string pushes, variable reads, arithmetic, comparison, boolean and bitwise operations, and basic conversions. Unknown opcodes and malformed stack states stop the scenario.
- IF/ELSE/IFEND, counted LOOP/LOOPEND, loop/if break/continue, and GO/GOSUB/RETURN are handled. Labels come from YSLB. The player currently loads one YSTB at a time; cross-script routing is not implemented.
- The Android player prefers a system_start-named YSTB, otherwise a deterministic first candidate; extracts YPF into app cache; supports WORD/dialogue text, PNG/BMP/YCG layers, layer clearing, OGG/OGA BGM/SFX and WAIT click/frame/time pauses.
- Quick save/load stores program counter, variable values, call stack and active control frames under GameStorage.dataDirectory. Imported game folders remain read-only.

This is an experimental baseline, not complete YU-RIS/E-ris compatibility. Macro expansion, the full command catalogue, cross-script routing, choices, transitions/effects, all audio formats, video, YSSnp/YCG method 2 and game-specific extensions remain unsupported. Many titles delegate presentation and save behavior to E-ris, so parsing a subset does not guarantee a playable title.


## Stage 4: project routing and interactive player

- The YSTL parser reads the public script index (YSTL): script index, CP932 source path, FILETIME, variable count, label count, and the version-4.77+ text count. Source paths are treated as metadata, not trusted file paths.
- The project VM loads indexed YSTB modules, resolves YSLB labels by script_id, supports cross-file GO/GOSUB/RETURN, and saves/restores the current script id and complete caller frames.
- The YSCD parser reads SDK system-variable names and indexes. Typed PINT/PSTR/PFLT arguments are mapped to _P... arrays; RINT/RSTR/RFLT values are returned through _R...; _MENUCODE receives menu results, and _LC receives the loop counter when declared.
- The player handles CG layer positions, dimensions, Z order, opacity, rotation, basic transition alpha and FLASH events. MENU/MENUACT produce interactive choice buttons. A bounded, in-session dialogue history is available.
- Global and system declarations are shared between modules. Folder/static scopes are not merged into the global store: correct folder visibility needs per-script path context. The documented public formats are YSVR, YSCD and YSTD; no standalone YSVF schema was found, so no speculative YSVF parser is included.

### YCG compression method 2

The public YU-RIS format breakdown does not document YCG compression method 2. The decoder supports the validated method-1 two-zlib-stream layout. Method 2 produces UnsupportedYurisYcgCompressionException with its numeric method id rather than guessing an unrelated codec. A reliable binary fixture or authoritative layout description is required to implement that method.


### YSTD global counts

`YSTD` (the public `yst.ybn` file) is a fixed 16-byte header: signature, version, project-wide variable count, and project-wide `RETURNCODE`/text count. `YurisYstdParser` validates both counts against configured limits and the player exposes the parsed totals as project metadata. The public format index names this file YSTD, not YSVF.

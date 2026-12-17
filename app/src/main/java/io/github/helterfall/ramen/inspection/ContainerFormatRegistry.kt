package io.github.helterfall.ramen.inspection

import java.util.Locale

enum class FormatEvidenceLevel {
    VERIFIED_SIGNATURE,
    OBSERVED_EXTENSION_ONLY,
    STRUCTURE_VALIDATED,
    PARSER_IMPLEMENTED,
    SUPPORTED_RUNTIME
}

data class ContainerFormatDefinition(
    val id: String,
    val label: String,
    val extensions: Set<String>,
    val signatureHex: String?,
    val evidenceLevel: FormatEvidenceLevel,
    val notes: String
)

/**
 * Central catalogue for container-format knowledge.
 *
 * An extension-only observation is never promoted to a verified format until a byte-level
 * signature or a documented parser establishes what the file actually contains.
 */
object ContainerFormatRegistry {
    val verified: List<ContainerFormatDefinition> = listOf(
        ContainerFormatDefinition(
            id = "zip",
            label = "ZIP archive",
            extensions = setOf("zip"),
            signatureHex = "50 4B 03 04 / 50 4B 05 06 / 50 4B 07 08",
            evidenceLevel = FormatEvidenceLevel.VERIFIED_SIGNATURE,
            notes = "Recognized by ZIP local-file, empty-archive, or spanning signatures."
        ),
        ContainerFormatDefinition(
            id = "ogg",
            label = "Ogg container",
            extensions = setOf("ogg", "oga", "ogv"),
            signatureHex = "4F 67 67 53",
            evidenceLevel = FormatEvidenceLevel.VERIFIED_SIGNATURE,
            notes = "Recognized by the OggS capture pattern."
        ),
        ContainerFormatDefinition(
            id = "riff",
            label = "RIFF container",
            extensions = setOf("wav", "avi", "webp"),
            signatureHex = "52 49 46 46",
            evidenceLevel = FormatEvidenceLevel.VERIFIED_SIGNATURE,
            notes = "Recognized by the RIFF marker; the subtype must be inspected separately."
        )
    )

    /**
     * These pairs were visible in a user-provided directory listing. Their semantics,
     * internal layout, compression, and relationship are not yet verified from file bytes.
     */
    val yuris: List<ContainerFormatDefinition> = listOf(
        ContainerFormatDefinition(
            id = "yu-ris-ypf",
            label = "YU-RIS YPF archive",
            extensions = setOf("ypf"),
            signatureHex = "59 50 46 00",
            evidenceLevel = FormatEvidenceLevel.PARSER_IMPLEMENTED,
            notes = "Bounded YPF directory parsing and safe extraction are implemented."
        ),
        ContainerFormatDefinition(
            id = "yu-ris-ystb",
            label = "YU-RIS YSTB script",
            extensions = setOf("ybn", "ystb"),
            signatureHex = "59 53 54 42",
            evidenceLevel = FormatEvidenceLevel.PARSER_IMPLEMENTED,
            notes = "YSTB command/operand tables are parsed; execution is provided by an experimental runtime."
        ),
        ContainerFormatDefinition(
            id = "yu-ris-yscm",
            label = "YU-RIS YSCM command metadata",
            extensions = setOf("ybn"),
            signatureHex = "59 53 43 4D",
            evidenceLevel = FormatEvidenceLevel.PARSER_IMPLEMENTED,
            notes = "Command and parameter metadata parser is implemented."
        ),
        ContainerFormatDefinition(
            id = "yu-ris-ysvr",
            label = "YU-RIS YSVR variable table",
            extensions = setOf("ybn"),
            signatureHex = "59 53 56 52",
            evidenceLevel = FormatEvidenceLevel.PARSER_IMPLEMENTED,
            notes = "Variable declarations and initial values are parsed."
        ),
        ContainerFormatDefinition(
            id = "yu-ris-ycg",
            label = "YU-RIS YCG image",
            extensions = setOf("ycg"),
            signatureHex = "59 43 47",
            evidenceLevel = FormatEvidenceLevel.PARSER_IMPLEMENTED,
            notes = "The public zlib-compressed BGRA32 image variant is decoded."
        )
    )

    val observedUnverified: List<ContainerFormatDefinition> = listOf(
        ContainerFormatDefinition(
            id = "observed-gpk-gtb",
            label = "Unverified .gpk / .gtb file family",
            extensions = setOf("gpk", "gtb"),
            signatureHex = null,
            evidenceLevel = FormatEvidenceLevel.OBSERVED_EXTENSION_ONLY,
            notes = "Paired extensions appeared in the same game-data directory listing. " +
                "No binary samples have been inspected; do not infer that one file indexes the other."
        ),
        ContainerFormatDefinition(
            id = "observed-vpk-vtb",
            label = "Unverified .vpk / .vtb file family",
            extensions = setOf("vpk", "vtb"),
            signatureHex = null,
            evidenceLevel = FormatEvidenceLevel.OBSERVED_EXTENSION_ONLY,
            notes = "Paired extensions appeared in the same game-data directory listing. " +
                "Container semantics and pairing behavior are unknown."
        ),
        ContainerFormatDefinition(
            id = "observed-xtx",
            label = "Unverified .xtx files",
            extensions = setOf("xtx"),
            signatureHex = null,
            evidenceLevel = FormatEvidenceLevel.OBSERVED_EXTENSION_ONLY,
            notes = "Several .xtx filenames appeared in an initialization directory. " +
                "Their role as scripts, configuration, indexes, or another format is unverified."
        )
    )

    fun findVerifiedByExtension(extension: String): List<ContainerFormatDefinition> {
        val normalized = extension.removePrefix(".").lowercase(Locale.ROOT)
        return (verified + yuris).filter { normalized in it.extensions }
    }

    fun findObservedByExtension(extension: String): List<ContainerFormatDefinition> {
        val normalized = extension.removePrefix(".").lowercase()
        return observedUnverified.filter { normalized in it.extensions }
    }
}

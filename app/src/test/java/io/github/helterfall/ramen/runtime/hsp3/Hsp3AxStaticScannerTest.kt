package io.github.helterfall.ramen.runtime.hsp3

import io.github.helterfall.ramen.parser.Hsp3BytecodeLoader
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Hsp3AxStaticScannerTest {
    @Test
    fun exportsOpcodeHistogramAndUnsupportedCommandsAsJson() {
        val directory = Files.createTempDirectory("ramen-hsp-scan").toFile()
        try {
            val ax = File(directory, "start.ax")
            ax.writeBytes(createAx())
            val report = Hsp3AxStaticScanner.scan(Hsp3BytecodeLoader().load(ax))
            val json = report.toJson()
            assertEquals(6, report.opcodeCount)
            assertEquals(5, report.unsupportedCommands.size)
            assertTrue(json.contains("\"format\": \"ramen-hsp3-scan-v1\""))
            assertTrue(json.contains("\"hspVersion\": 769"))
            assertTrue(json.contains("\"tokenType\": 15, \"id\": 16, \"count\": 1"))
            assertTrue(json.contains("\"tokenType\": 9, \"id\": 119, \"count\": 1"))
            assertTrue(json.contains("\"tokenType\": 8, \"id\": 102, \"count\": 1"))
            assertTrue(json.contains("\"tokenType\": 15, \"id\": 119, \"count\": 1"))
            assertTrue(json.contains("\"tokenType\": 12, \"id\": 68, \"count\": 1"))
            assertTrue(json.contains("\"tokenType\": 5, \"id\": 20, \"count\": 1"))
            assertTrue(report.unsupportedCommands.any {
                it.tokenType == Hsp3BytecodeDecoder.TYPE_MODCMD &&
                    it.opcodeId == 0x44 && it.codeOffset == 12
            })
            assertTrue(report.unsupportedCommands.any {
                it.tokenType == Hsp3BytecodeDecoder.TYPE_STRUCT &&
                    it.opcodeId == 0x14 && it.codeOffset == 20
            })
            assertTrue(json.contains("\"unsupportedCommands\""))
            assertTrue(json.contains("\"codeOffset\": 4"))
            assertTrue(json.contains("\"codeOffset\": 8"))
            assertTrue(json.contains("\"codeOffset\": 12"))
            assertTrue(json.contains("\"codeOffset\": 16"))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun unknownHpidatOpcodeIncludesRealDllAndFunctionNamesInStaticScanJson() {
        val directory = Files.createTempDirectory("ramen-hsp-scan-hpidat").toFile()
        try {
            val ax = File(directory, "start.ax")
            ax.writeBytes(createAxWithUnknownHpidat())
            val report = Hsp3AxStaticScanner.scan(Hsp3BytecodeLoader().load(ax))
            val command = report.unsupportedCommands.single {
                it.tokenType == Hsp3BytecodeDecoder.TYPE_USERDEF && it.opcodeId == 0x07
            }
            val json = report.toJson()

            assertTrue(command.detail.contains("<hpidat #7>"))
            assertTrue(command.detail.contains("wininet.dll"))
            assertTrue(command.detail.contains("InternetOpenA"))
            assertTrue(command.detail.contains("HPIDAT[7]"))
            assertTrue(json.contains("wininet.dll"))
            assertTrue(json.contains("InternetOpenA"))
            assertTrue(json.contains("DS offsets 0/12"))
        } finally {
            directory.deleteRecursively()
        }
    }
    @Test
    fun hpidatReferencesInsideExpressionsAreIncludedInStaticScanJson() {
        val directory = Files.createTempDirectory("ramen-hsp-scan-hpidat-expression").toFile()
        try {
            val ax = File(directory, "start.ax")
            ax.writeBytes(createAxWithUnknownHpidat(userDefAsCommand = false))
            val report = Hsp3AxStaticScanner.scan(Hsp3BytecodeLoader().load(ax))
            val command = report.unsupportedCommands.single {
                it.tokenType == Hsp3BytecodeDecoder.TYPE_USERDEF && it.opcodeId == 7
            }

            assertTrue(command.detail.contains("wininet.dll"))
            assertTrue(command.detail.contains("InternetOpenA"))
            assertTrue(command.detail.contains("HPIDAT[7]"))
        } finally {
            directory.deleteRecursively()
        }
    }
    @Test
    fun runtimeDiagnosticsAreIncludedInExistingScanJson() {
        val directory = Files.createTempDirectory("ramen-hsp-scan-runtime").toFile()
        try {
            val ax = File(directory, "start.ax")
            ax.writeBytes(createAx())
            val runtime = Hsp3AxRuntimeAnalysis(
                performed = true,
                completed = true,
                instructionsExecuted = 913L,
                instructionLimit = 250_000,
                status = "ENDED",
                notes = listOf("Unsupported HSP system variable ID 88; defaulted to 0."),
                diagnostics = listOf(
                    Hsp3VmRuntimeDiagnostic(
                        programCounter = 91,
                        codeOffset = 0x5E8,
                        instruction = "native",
                        commandType = Hsp3CommandIds.TYPE_EXTCMD,
                        commandId = Hsp3CommandIds.SCREEN,
                        exceptionType = "IllegalArgumentException",
                        message = "HSP screen requested 9000x120; axis limit is 8192.",
                        hostLocation = "Hsp3DiagnosticGraphics.createSurface(Hsp3RuntimeDiagnostics.kt:42)"
                    )
                ),
                instructionTrace = listOf(
                    Hsp3VmInstructionTrace(
                        programCounter = 92,
                        codeOffset = 0x5EC,
                        tokenType = 17,
                        id = 7L,
                        instruction = "NativeCommand",
                        arguments = listOf("1", "2", "3", "4")
                    )
                ),
                fileAccessAttempts = listOf(
                    Hsp3VmFileAccessAttempt(
                        programCounter = 93,
                        codeOffset = 0x5F0,
                        tokenType = 9,
                        id = Hsp3CommandIds.PICLOAD.toLong(),
                        operation = "picload",
                        path = "graphic\\bg.png",
                        result = "opened",
                        occurrences = 3L
                    )
                ),
                fileAccessAttemptsTotal = 3L
            )
            val json = Hsp3AxStaticScanner.scan(
                Hsp3BytecodeLoader().load(ax),
                runtime
            ).toJson()

            assertTrue(json.contains("\"runtimeAnalysis\""))
            assertTrue(json.contains("\"mode\": \"bounded_vm_diagnostic\""))
            assertTrue(json.contains("\"sideEffects\":"))
            assertTrue(json.contains("\"notes\""))
            assertTrue(json.contains("system variable ID 88"))
            assertTrue(json.contains("\"instructionsExecuted\": 913"))
            assertTrue(json.contains("\"pc\": 91"))
            assertTrue(json.contains("\"codeOffset\": 1512"))
            assertTrue(json.contains("\"commandId\": 42"))
            assertTrue(json.contains("Hsp3DiagnosticGraphics.createSurface"))
            assertTrue(json.contains("\"instructionTrace\""))
            assertTrue(json.contains("\"tokenType\": 17"))
            assertTrue(json.contains("\"id\": 7"))
            assertTrue(json.contains("\"arguments\": [\"1\", \"2\", \"3\", \"4\"]"))
            assertTrue(json.contains("\"fileAccessAttempts\""))
            assertTrue(json.contains("\"operation\": \"picload\""))
            assertTrue(json.contains("\"occurrences\": 3"))
            assertTrue(json.contains("\"fileAccessAttemptsTotal\": 3"))
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun createAxWithUnknownHpidat(userDefAsCommand: Boolean = true): ByteArray {
        val data = "wininet.dll\u0000InternetOpenA\u0000".toByteArray(Charsets.US_ASCII)
        val csOffset = 0x60
        val csSize = if (userDefAsCommand) 8 else 12
        val dsOffset = csOffset + csSize
        val otOffset = dsOffset + data.size
        val hpiOffset = otOffset + 4
        val hpiSize = 8 * 12
        val bytes = ByteArray(hpiOffset + hpiSize)
        "HSP3".toByteArray(Charsets.US_ASCII).copyInto(bytes)
        putU32(bytes, 4, 0x301)
        putU32(bytes, 8, 32)
        putU32(bytes, 12, bytes.size)
        putU32(bytes, 16, csOffset)
        putU32(bytes, 20, csSize)
        putU32(bytes, 24, dsOffset)
        putU32(bytes, 28, data.size)
        putU32(bytes, 32, otOffset)
        putU32(bytes, 36, 4)
        putU32(bytes, 80, hpiOffset)
        putU16(bytes, 84, hpiSize)
        putU16(bytes, 86, 0)

        if (userDefAsCommand) {
            // Unknown TYPE_USERDEF / HPIDAT #7 command, followed by END.
            putU16(bytes, csOffset, 0x2012)
            putU16(bytes, csOffset + 2, 7)
            putU16(bytes, csOffset + 4, 0x200F)
            putU16(bytes, csOffset + 6, 0x10)
        } else {
            // MES with a TYPE_USERDEF opaque expression argument, then END.
            putU16(bytes, csOffset, 0x2009)
            putU16(bytes, csOffset + 2, Hsp3CommandIds.MES)
            putU16(bytes, csOffset + 4, 0x0012)
            putU16(bytes, csOffset + 6, 7)
            putU16(bytes, csOffset + 8, 0x200F)
            putU16(bytes, csOffset + 10, 0x10)
        }
        data.copyInto(bytes, dsOffset)
        // 32-bit HPIDAT records: put the named import at the exact referenced index #7.
        repeat(8) { index ->
            val record = hpiOffset + index * 12
            putU16(bytes, record, 2)
            putU16(bytes, record + 2, 0)
            putU32(bytes, record + 4, 0)
            putU32(bytes, record + 8, 12)
        }
        return bytes
    }
    private fun createAx(): ByteArray {
        val bytes = ByteArray(0x78)
        "HSP3".toByteArray(Charsets.US_ASCII).copyInto(bytes)
        putU32(bytes, 4, 0x301)
        putU32(bytes, 8, 32)
        putU32(bytes, 12, bytes.size)
        putU32(bytes, 16, 0x60)
        putU32(bytes, 20, 24)
        // END, then unknown EXTCMD, INTCMD, MODCMD, PROGCMD and TYPE_STRUCT heads.
        putU16(bytes, 0x60, 0x200F)
        putU16(bytes, 0x62, 0x10)
        putU16(bytes, 0x64, 0x2009)
        putU16(bytes, 0x66, 0x77)
        putU16(bytes, 0x68, 0x2008)
        putU16(bytes, 0x6A, 0x66)
        putU16(bytes, 0x6C, 0x200C)
        putU16(bytes, 0x6E, 0x44)
        putU16(bytes, 0x70, 0x200F)
        putU16(bytes, 0x72, 0x77)
        // TYPE_STRUCT + EXFLG_1 shares the TYPE_VAR command handler in OpenHSP.
        putU16(bytes, 0x74, 0x2005)
        putU16(bytes, 0x76, 0x14)
        return bytes
    }

    private fun putU16(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = value.toByte()
        bytes[offset + 1] = (value ushr 8).toByte()
    }
    private fun putU32(bytes: ByteArray, offset: Int, value: Int) {
        repeat(4) { bytes[offset + it] = (value ushr (it * 8)).toByte() }
    }
}

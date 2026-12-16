package io.github.helterfall.ramen.nscripter

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Versioned, bounded save format. Do not use Java ObjectInputStream for save
 * files: saves live in user-visible RamenData and must be treated as untrusted.
 */
class FileNscripterSaveStore(directory: File) : NscripterSaveStore {
    private val saveDirectory: File = prepareDirectory(directory)

    override fun exists(slot: Int): Boolean =
        slot in MIN_SLOT..MAX_SLOT && saveFile(slot).let { it.isFile && it.length() in 1L..MAX_SAVE_BYTES }

    override fun save(slot: Int, savedGame: NscripterSavedGame) {
        require(slot in MIN_SLOT..MAX_SLOT) { "Save slot must be between $MIN_SLOT and $MAX_SLOT." }
        val target = saveFile(slot)
        if (Files.isSymbolicLink(target.toPath())) throw IOException("Save slot cannot be a symbolic link.")
        val temporary = File(saveDirectory, target.name + ".tmp")

        try {
            FileOutputStream(temporary, false).use { fileOutput ->
                val output = DataOutputStream(BufferedOutputStream(fileOutput))
                output.writeInt(MAGIC)
                output.writeInt(VERSION)
                output.writeInt(savedGame.programCounter)
                writeIntMap(output, savedGame.integerVariables)
                writeStringMap(output, savedGame.stringVariables)
                writeScene(output, savedGame.scene)
                output.writeLong(savedGame.savedAtEpochMillis)
                output.flush()
                fileOutput.fd.sync()
            }
            if (temporary.length() > MAX_SAVE_BYTES) throw IOException("Save data exceeds the size limit.")
            try {
                Files.move(
                    temporary.toPath(), target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (failure: Exception) {
            temporary.delete()
            if (failure is IOException) throw failure
            throw IOException("Could not save NScripter slot " + slot + ".", failure)
        }
    }

    override fun load(slot: Int): NscripterSavedGame? {
        if (slot !in MIN_SLOT..MAX_SLOT) return null
        val file = saveFile(slot)
        if (!file.isFile || Files.isSymbolicLink(file.toPath()) ||
            file.length() !in 1L..MAX_SAVE_BYTES
        ) return null

        return runCatching {
            DataInputStream(BufferedInputStream(FileInputStream(file))).use { input ->
                if (input.readInt() != MAGIC) throw IOException("Invalid NScripter save header.")
                if (input.readInt() != VERSION) throw IOException("Unsupported NScripter save version.")
                val programCounter = input.readInt()
                if (programCounter < 0) throw IOException("Invalid saved program counter.")
                val integers = readIntMap(input)
                val strings = readStringMap(input)
                val scene = readScene(input)
                val savedAt = input.readLong()
                if (input.read() != -1) throw IOException("Unexpected trailing bytes in NScripter save.")
                NscripterSavedGame(programCounter, integers, strings, scene, savedAt)
            }
        }.getOrNull()
    }

    private fun writeIntMap(output: DataOutputStream, values: Map<String, Int>) {
        if (values.size > MAX_MAP_ENTRIES) throw IOException("Too many integer variables in save.")
        output.writeInt(values.size)
        values.toSortedMap().forEach { (key, value) -> writeString(output, key); output.writeInt(value) }
    }

    private fun readIntMap(input: DataInputStream): HashMap<String, Int> {
        val count = readCount(input, MAX_MAP_ENTRIES, "integer variable")
        return HashMap<String, Int>(count).apply {
            repeat(count) { put(readString(input), input.readInt()) }
        }
    }

    private fun writeStringMap(output: DataOutputStream, values: Map<String, String>) {
        if (values.size > MAX_MAP_ENTRIES) throw IOException("Too many string variables in save.")
        output.writeInt(values.size)
        values.toSortedMap().forEach { (key, value) -> writeString(output, key); writeString(output, value) }
    }

    private fun readStringMap(input: DataInputStream): HashMap<String, String> {
        val count = readCount(input, MAX_MAP_ENTRIES, "string variable")
        return HashMap<String, String>(count).apply {
            repeat(count) { put(readString(input), readString(input)) }
        }
    }

    private fun writeScene(output: DataOutputStream, scene: NscripterSceneState) {
        writeNullableString(output, scene.background)
        writeNullableString(output, scene.backgroundColor)
        output.writeInt(scene.backgroundEffect)
        writeList(output, scene.sprites) { item ->
            output.writeInt(item.number); writeString(output, item.image)
            output.writeInt(item.x); output.writeInt(item.y); output.writeInt(item.opacity)
            output.writeBoolean(item.visible); writeString(output, item.transparency)
            writeNullableString(output, item.maskFile); writeNullableString(output, item.colorKey)
        }
        writeList(output, scene.buttons) { item ->
            output.writeInt(item.buttonNumber); output.writeInt(item.x); output.writeInt(item.y)
            output.writeInt(item.width); output.writeInt(item.height)
            writeNullableInt(output, item.spriteNumber); writeString(output, item.label)
            writeNullableString(output, item.buttonImage); output.writeInt(item.sourceX); output.writeInt(item.sourceY)
        }
        writeList(output, scene.choices) { item -> writeString(output, item.label); writeString(output, item.destination) }
        writeList(output, scene.menu) { item -> writeString(output, item.label); writeString(output, item.action) }
        writeString(output, scene.dialogue)
        writeList(output, scene.textButtons) { item ->
            output.writeInt(item.number); output.writeInt(item.start); output.writeInt(item.end)
        }
        output.writeBoolean(scene.buttonWaitActive)
        output.writeBoolean(scene.textButtonWaitActive)
        output.writeBoolean(scene.textButtonsEnabled)
        writeNullableInt(output, scene.pressedTextButtonNumber)
        writeString(output, scene.linkColor)
        writeString(output, scene.linkHoverColor)
        output.writeBoolean(scene.rightClickEnabled)
        writeNullableString(output, scene.speaker)
        writeString(output, scene.caption)
        writeTextWindow(output, scene.textWindow)
        output.writeBoolean(scene.textWindowVisible)
        output.writeBoolean(scene.windowBack)
        output.writeInt(scene.windowEffect)
        output.writeInt(scene.windowEffectMillis)
        writeNullableString(output, scene.buttonDefinition)
        output.writeBoolean(scene.eraseTextWindowDuringEffect)
        writeString(output, scene.selectMouseOverColor)
        writeString(output, scene.selectMouseOffColor)
        output.writeBoolean(scene.clickIndicatorVisible)
        output.writeInt(scene.clickIndicatorX)
        output.writeInt(scene.clickIndicatorY)
        output.writeBoolean(scene.isTyping)
        output.writeInt(scene.menuWindowStyle.fontSizeX)
        output.writeInt(scene.menuWindowStyle.fontSizeY)
        output.writeInt(scene.menuWindowStyle.pitchX)
        output.writeInt(scene.menuWindowStyle.pitchY)
        output.writeBoolean(scene.menuWindowStyle.bold)
        output.writeBoolean(scene.menuWindowStyle.shadow)
        writeString(output, scene.menuWindowStyle.color)
        output.writeBoolean(scene.useWheel)
    }

    private fun readScene(input: DataInputStream): NscripterSceneState {
        val background = readNullableString(input)
        val backgroundColor = readNullableString(input)
        val backgroundEffect = input.readInt()
        val sprites = readList(input) {
            NscripterSpriteState(
                number = input.readInt(), image = readString(input),
                x = input.readInt(), y = input.readInt(), opacity = input.readInt(),
                visible = input.readBoolean(), transparency = readString(input),
                maskFile = readNullableString(input), colorKey = readNullableString(input)
            )
        }
        val buttons = readList(input) {
            NscripterHotspot(
                buttonNumber = input.readInt(), x = input.readInt(), y = input.readInt(),
                width = input.readInt(), height = input.readInt(), spriteNumber = readNullableInt(input),
                label = readString(input), buttonImage = readNullableString(input),
                sourceX = input.readInt(), sourceY = input.readInt()
            )
        }
        val choices = readList(input) { NscripterChoice(readString(input), readString(input)) }
        val menu = readList(input) { NscripterMenuItem(readString(input), readString(input)) }
        val dialogue = readString(input)
        val textButtons = readList(input) { NscripterTextButton(input.readInt(), input.readInt(), input.readInt()) }
        val buttonWaitActive = input.readBoolean()
        val textButtonWaitActive = input.readBoolean()
        val textButtonsEnabled = input.readBoolean()
        val pressedTextButtonNumber = readNullableInt(input)
        val linkColor = readString(input)
        val linkHoverColor = readString(input)
        val rightClickEnabled = input.readBoolean()
        val speaker = readNullableString(input)
        val caption = readString(input)
        val textWindow = readTextWindow(input)
        val textWindowVisible = input.readBoolean()
        val windowBack = input.readBoolean()
        val windowEffect = input.readInt()
        val windowEffectMillis = input.readInt()
        val buttonDefinition = readNullableString(input)
        val eraseTextWindowDuringEffect = input.readBoolean()
        val selectMouseOverColor = readString(input)
        val selectMouseOffColor = readString(input)
        val clickIndicatorVisible = input.readBoolean()
        val clickIndicatorX = input.readInt()
        val clickIndicatorY = input.readInt()
        val isTyping = input.readBoolean()
        val menuWindowStyle = NscripterMenuWindowStyle(
            fontSizeX = input.readInt(), fontSizeY = input.readInt(),
            pitchX = input.readInt(), pitchY = input.readInt(),
            bold = input.readBoolean(), shadow = input.readBoolean(), color = readString(input)
        )
        val useWheel = input.readBoolean()
        return NscripterSceneState(
            background, backgroundColor, backgroundEffect, sprites, buttons, choices, menu,
            dialogue, textButtons, buttonWaitActive, textButtonWaitActive, textButtonsEnabled,
            pressedTextButtonNumber, linkColor, linkHoverColor, rightClickEnabled, speaker,
            caption, textWindow, textWindowVisible, windowBack, windowEffect, windowEffectMillis,
            buttonDefinition, eraseTextWindowDuringEffect, selectMouseOverColor, selectMouseOffColor,
            clickIndicatorVisible, clickIndicatorX, clickIndicatorY, isTyping, menuWindowStyle, useWheel
        )
    }

    private fun writeTextWindow(output: DataOutputStream, value: NscripterTextWindow) {
        output.writeInt(value.x); output.writeInt(value.y); output.writeInt(value.width); output.writeInt(value.height)
        output.writeInt(value.textX); output.writeInt(value.textY); output.writeInt(value.columns); output.writeInt(value.lines)
        output.writeInt(value.fontSizeX); output.writeInt(value.fontSizeY); output.writeInt(value.pitchX); output.writeInt(value.pitchY)
        output.writeInt(value.speed); output.writeBoolean(value.bold); output.writeBoolean(value.shadow)
        output.writeBoolean(value.isWindow); writeString(output, value.color)
        writeNullableString(output, value.backgroundImage); writeNullableInt(output, value.textAreaWidthPixels)
    }

    private fun readTextWindow(input: DataInputStream) = NscripterTextWindow(
        x = input.readInt(), y = input.readInt(), width = input.readInt(), height = input.readInt(),
        textX = input.readInt(), textY = input.readInt(), columns = input.readInt(), lines = input.readInt(),
        fontSizeX = input.readInt(), fontSizeY = input.readInt(), pitchX = input.readInt(), pitchY = input.readInt(),
        speed = input.readInt(), bold = input.readBoolean(), shadow = input.readBoolean(),
        isWindow = input.readBoolean(), color = readString(input),
        backgroundImage = readNullableString(input), textAreaWidthPixels = readNullableInt(input)
    )

    private fun <T> writeList(output: DataOutputStream, values: List<T>, writer: (T) -> Unit) {
        if (values.size > MAX_LIST_ITEMS) throw IOException("Too many scene items in save.")
        output.writeInt(values.size)
        values.forEach(writer)
    }

    private fun <T> readList(input: DataInputStream, reader: () -> T): List<T> {
        val count = readCount(input, MAX_LIST_ITEMS, "scene item")
        return buildList(count) { repeat(count) { add(reader()) } }
    }

    private fun readCount(input: DataInputStream, max: Int, label: String): Int {
        val count = input.readInt()
        if (count !in 0..max) throw IOException("Invalid " + label + " count in save.")
        return count
    }

    private fun writeString(output: DataOutputStream, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_STRING_BYTES) throw IOException("Save string exceeds the size limit.")
        output.writeInt(bytes.size)
        output.write(bytes)
    }

    private fun readString(input: DataInputStream): String {
        val length = input.readInt()
        if (length !in 0..MAX_STRING_BYTES) throw IOException("Invalid save string length.")
        val bytes = ByteArray(length)
        input.readFully(bytes)
        return bytes.toString(Charsets.UTF_8)
    }

    private fun writeNullableString(output: DataOutputStream, value: String?) {
        output.writeBoolean(value != null)
        if (value != null) writeString(output, value)
    }

    private fun readNullableString(input: DataInputStream): String? =
        if (input.readBoolean()) readString(input) else null

    private fun writeNullableInt(output: DataOutputStream, value: Int?) {
        output.writeBoolean(value != null)
        if (value != null) output.writeInt(value)
    }

    private fun readNullableInt(input: DataInputStream): Int? =
        if (input.readBoolean()) input.readInt() else null

    private fun saveFile(slot: Int) =
        File(saveDirectory, "slot-" + slot.toString().padStart(2, '0') + ".sav")

    companion object {
        private const val MIN_SLOT = 0
        private const val MAX_SLOT = 99
        private const val MAGIC = 0x524E5343 // RNSC
        private const val VERSION = 1
        private const val MAX_SAVE_BYTES = 16L * 1024L * 1024L
        private const val MAX_STRING_BYTES = 1 * 1024 * 1024
        private const val MAX_MAP_ENTRIES = 10_000
        private const val MAX_LIST_ITEMS = 10_000

        private fun prepareDirectory(directory: File): File {
            if (Files.isSymbolicLink(directory.toPath())) {
                throw IOException("NScripter save directory cannot be a symbolic link.")
            }
            if (!directory.exists() && !directory.mkdirs() && !directory.isDirectory) {
                throw IOException("Could not create NScripter save directory: " + directory.path)
            }
            if (!directory.isDirectory) throw IOException("NScripter save path is not a directory.")
            return directory.canonicalFile
        }
    }
}

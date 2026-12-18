package io.github.helterfall.ramen.nscripter

import java.io.IOException
import java.io.InterruptedIOException
import java.io.OutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Bounded asynchronous JSONL recorder for NScripter scene replay.
 *
 * Scene data is snapshotted by the caller and all disk I/O is serialized on
 * the dedicated RamenSceneTraceIO worker. A trace is opt-in and can be exported
 * independently of the game's save files.
 */
internal class NscripterSceneTraceIO(private val directory: java.io.File) {
    private val lock = Any()
    private val traceControlLock = Any()
    private val rejectedWrites = AtomicLong()
    private var sequence = 0L

    @Volatile
    private var recording = false

    val isTraceRecording: Boolean
        get() = recording

    private val traceFile = java.io.File(directory, TRACE_FILE_NAME)
    private val previousTraceFile = java.io.File(directory, PREVIOUS_TRACE_FILE_NAME)

    private val writer = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        ArrayBlockingQueue<Runnable>(MAX_PENDING_WRITES),
        { runnable -> Thread(runnable, "RamenSceneTraceIO").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy()
    )

    /**
     * Starts a new capture. Previous captures are not mixed with the new
     * session; the active file and its single rotated predecessor are cleared.
     */
    fun startTraceRecording(metadata: Map<String, Any?> = emptyMap()): Boolean =
        synchronized(traceControlLock) {
            if (recording) return false
            recording = true
            val queued = enqueueWrite("startTraceRecording") {
                traceFile.writeText("", Charsets.UTF_8)
                previousTraceFile.delete()
                sequence = 0L
                appendTraceLocked(
                    "trace_recording_started",
                    linkedMapOf("source" to "player_controls", "metadata" to metadata)
                )
            }
            if (!queued) recording = false
            queued
        }

    /** Stops capture after all previously accepted events have been queued. */
    fun stopTraceRecording(metadata: Map<String, Any?> = emptyMap()): Boolean =
        synchronized(traceControlLock) {
            if (!recording) return false
            val queued = enqueueWrite("stopTraceRecording") {
                appendTraceLocked(
                    "trace_recording_stopped",
                    linkedMapOf("source" to "player_controls", "metadata" to metadata)
                )
            }
            recording = false
            queued
        }

    /** Appends one structured event. The data map must already be an immutable snapshot. */
    fun recordTrace(
        event: String,
        data: Map<String, Any?>,
        summary: String? = null
    ) {
        synchronized(traceControlLock) {
            if (!recording) return
            val safeEvent = sanitize(event).take(MAX_EVENT_CHARS)
            val payload = LinkedHashMap(data)
            if (!summary.isNullOrBlank()) payload["summary"] = sanitize(summary).take(MAX_SUMMARY_CHARS)
            enqueueWrite("recordTrace:$safeEvent") {
                appendTraceLocked(safeEvent, payload)
            }
        }
    }

    fun recordException(event: String, failure: Throwable, details: Map<String, Any?> = emptyMap()) {
        val stack = StringWriter().also { failure.printStackTrace(PrintWriter(it)) }.toString()
        recordTrace(
            event,
            linkedMapOf(
                "exceptionClass" to failure.javaClass.name,
                "message" to failure.message,
                "details" to details,
                "stackTrace" to stack.take(MAX_STACK_TRACE_CHARS)
            )
        )
    }

    /** Flushes accepted events and copies the complete retained trace to a SAF stream. */
    @Throws(IOException::class)
    fun writeTraceTo(destination: OutputStream) {
        flush()
        synchronized(lock) {
            if (previousTraceFile.isFile) {
                previousTraceFile.inputStream().buffered().use { it.copyTo(destination) }
            }
            if (traceFile.isFile) {
                traceFile.inputStream().buffered().use { it.copyTo(destination) }
            }
            destination.flush()
        }
    }

    fun flush() {
        try {
            writer.submit(Runnable { }).get()
        } catch (failure: Exception) {
            throw IOException("Could not flush pending NScripter trace writes.", failure)
        }
    }

    /** Stops accepting new events and lets the daemon writer drain its queue. */
    fun shutdownAfterPendingWrites() {
        writer.shutdown()
    }

    private fun enqueueWrite(operation: String, action: () -> Unit): Boolean {
        return try {
            writer.execute {
                synchronized(lock) {
                    try {
                        if (!directory.exists() && !directory.mkdirs()) {
                            throw IOException("Could not create NScripter trace directory.")
                        }
                        action()
                    } catch (failure: Exception) {
                        reportFailure(operation, failure)
                    }
                }
            }
            true
        } catch (failure: RejectedExecutionException) {
            val count = rejectedWrites.incrementAndGet()
            reportFailure(
                operation,
                IOException("NScripter trace queue overflow; rejected writes=$count.", failure)
            )
            false
        } catch (failure: Exception) {
            reportFailure(operation, failure)
            false
        }
    }

    private fun appendTraceLocked(event: String, data: Map<String, Any?>) {
        val record = linkedMapOf<String, Any?>(
            "timestampUtc" to timestamp(),
            "sequence" to (sequence + 1L),
            "thread" to Thread.currentThread().name,
            "event" to event,
            "data" to data
        )
        sequence += 1L
        val encoded = NscripterTraceJson.encode(record)
        val line = if (encoded.length > MAX_TRACE_LINE_CHARS) {
            NscripterTraceJson.encode(
                linkedMapOf(
                    "timestampUtc" to timestamp(),
                    "sequence" to sequence,
                    "thread" to Thread.currentThread().name,
                    "event" to "trace_record_truncated",
                    "data" to mapOf(
                        "originalEvent" to event,
                        "originalChars" to encoded.length,
                        "prefix" to encoded.take(MAX_TRACE_LINE_CHARS / 2)
                    )
                )
            )
        } else encoded
        val bytes = (line + "\n").toByteArray(Charsets.UTF_8)
        if (traceFile.isFile && traceFile.length() + bytes.size > MAX_TRACE_BYTES) {
            previousTraceFile.delete()
            if (!traceFile.renameTo(previousTraceFile)) {
                traceFile.writeText("", Charsets.UTF_8)
            }
        }
        traceFile.appendBytes(bytes)
    }

    private fun reportFailure(operation: String, failure: Throwable) {
        System.err.println(
            "RamenSceneTrace recorder failure during $operation: " +
                failure.javaClass.name + ": " + (failure.message ?: "")
        )
    }

    private fun timestamp(): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date())

    private fun sanitize(value: String): String =
        value.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ')

    companion object {
        const val TRACE_FILE_NAME = "ramen_scene_trace.jsonl"
        private const val PREVIOUS_TRACE_FILE_NAME = "ramen_scene_trace.previous.jsonl"
        private const val MAX_TRACE_BYTES = 32L * 1024L * 1024L
        private const val MAX_TRACE_LINE_CHARS = 128_000
        private const val MAX_EVENT_CHARS = 80
        private const val MAX_SUMMARY_CHARS = 4_000
        private const val MAX_STACK_TRACE_CHARS = 32_000
        private const val MAX_PENDING_WRITES = 1_024
    }
}

/** A complete immutable scene snapshot suitable for JSONL trace records. */
internal fun NscripterSceneState.toTraceSnapshot(): Map<String, Any?> = linkedMapOf(
    "background" to background,
    "backgroundColor" to backgroundColor,
    "backgroundEffect" to backgroundEffect,
    "sprites" to sprites.map {
        linkedMapOf(
            "number" to it.number, "image" to it.image, "x" to it.x, "y" to it.y,
            "opacity" to it.opacity, "visible" to it.visible,
            "transparency" to it.transparency, "maskFile" to it.maskFile, "colorKey" to it.colorKey,
            "bitmapWidth" to it.bitmapWidth, "bitmapHeight" to it.bitmapHeight,
            "stringSprite" to it.stringSprite?.let { stringSprite ->
                mapOf(
                    "fontWidth" to stringSprite.fontWidth,
                    "fontHeight" to stringSprite.fontHeight,
                    "shadow" to stringSprite.shadow,
                    "color" to stringSprite.color,
                    "shadowColor" to stringSprite.shadowColor,
                    "text" to stringSprite.text.take(2_000)
                )
            }
        )
    },
    "buttons" to buttons.map {
        linkedMapOf(
            "number" to it.buttonNumber, "x" to it.x, "y" to it.y,
            "width" to it.width, "height" to it.height, "spriteNumber" to it.spriteNumber,
            "label" to it.label, "buttonImage" to it.buttonImage,
            "sourceX" to it.sourceX, "sourceY" to it.sourceY
        )
    },
    "choices" to choices.map { mapOf("label" to it.label, "destination" to it.destination) },
    "menu" to menu.map { mapOf("label" to it.label, "action" to it.action) },
    "dialogue" to dialogue.take(MAX_TRACE_DIALOGUE_CHARS),
    "dialogueLength" to dialogue.length,
    "textButtons" to textButtons.map { mapOf("number" to it.number, "start" to it.start, "end" to it.end) },
    "buttonWaitActive" to buttonWaitActive,
    "textButtonWaitActive" to textButtonWaitActive,
    "textButtonsEnabled" to textButtonsEnabled,
    "pressedTextButtonNumber" to pressedTextButtonNumber,
    "linkColor" to linkColor,
    "linkHoverColor" to linkHoverColor,
    "rightClickEnabled" to rightClickEnabled,
    "speaker" to speaker,
    "caption" to caption,
    "textWindow" to linkedMapOf(
        "x" to textWindow.x, "y" to textWindow.y,
        "width" to textWindow.width, "height" to textWindow.height,
        "textX" to textWindow.textX, "textY" to textWindow.textY,
        "columns" to textWindow.columns, "lines" to textWindow.lines,
        "fontSizeX" to textWindow.fontSizeX, "fontSizeY" to textWindow.fontSizeY,
        "pitchX" to textWindow.pitchX, "pitchY" to textWindow.pitchY,
        "speed" to textWindow.speed, "bold" to textWindow.bold, "shadow" to textWindow.shadow,
        "isWindow" to textWindow.isWindow, "color" to textWindow.color,
        "backgroundImage" to textWindow.backgroundImage,
        "textAreaWidthPixels" to textWindow.textAreaWidthPixels
    ),
    "textWindowVisible" to textWindowVisible,
    "windowBack" to windowBack,
    "windowEffect" to windowEffect,
    "windowEffectMillis" to windowEffectMillis,
    "buttonDefinition" to buttonDefinition,
    "eraseTextWindowDuringEffect" to eraseTextWindowDuringEffect,
    "selectMouseOverColor" to selectMouseOverColor,
    "selectMouseOffColor" to selectMouseOffColor,
    "clickIndicator" to mapOf(
        "visible" to clickIndicatorVisible, "x" to clickIndicatorX, "y" to clickIndicatorY
    ),
    "isTyping" to isTyping,
    "menuWindowStyle" to mapOf(
        "fontSizeX" to menuWindowStyle.fontSizeX, "fontSizeY" to menuWindowStyle.fontSizeY,
        "pitchX" to menuWindowStyle.pitchX, "pitchY" to menuWindowStyle.pitchY,
        "bold" to menuWindowStyle.bold, "shadow" to menuWindowStyle.shadow,
        "color" to menuWindowStyle.color
    ),
    "useWheel" to useWheel
)

private const val MAX_TRACE_DIALOGUE_CHARS = 16_000

/** Dependency-free JSON encoder for bounded diagnostic records. */
private object NscripterTraceJson {
    fun encode(value: Any?): String = buildString { appendValue(value, this) }

    private fun appendValue(value: Any?, destination: Appendable) {
        if (Thread.currentThread().isInterrupted) {
            throw InterruptedIOException("NScripter trace serialization was cancelled.")
        }
        when (value) {
            null -> destination.append("null")
            is String -> appendQuoted(value, destination)
            is Char -> appendQuoted(value.toString(), destination)
            is Boolean -> destination.append(value.toString())
            is Byte, is Short, is Int, is Long -> destination.append(value.toString())
            is Float -> destination.append(if (value.isFinite()) value.toString() else "null")
            is Double -> destination.append(if (value.isFinite()) value.toString() else "null")
            is Number -> destination.append(value.toString())
            is Map<*, *> -> {
                destination.append('{')
                var first = true
                value.entries.forEach { entry ->
                    if (!first) destination.append(',')
                    first = false
                    appendQuoted(entry.key?.toString() ?: "null", destination)
                    destination.append(':')
                    appendValue(entry.value, destination)
                }
                destination.append('}')
            }
            is Iterable<*> -> {
                destination.append('[')
                var first = true
                value.forEach { item ->
                    if (!first) destination.append(',')
                    first = false
                    appendValue(item, destination)
                }
                destination.append(']')
            }
            is IntArray -> appendArray(value.toList(), destination)
            is LongArray -> appendArray(value.toList(), destination)
            is FloatArray -> appendArray(value.map { if (it.isFinite()) it else null }, destination)
            is DoubleArray -> appendArray(value.map { if (it.isFinite()) it else null }, destination)
            is Array<*> -> appendArray(value.asList(), destination)
            else -> appendQuoted(value.toString(), destination)
        }
    }

    private fun appendArray(values: List<*>, destination: Appendable) {
        destination.append('[')
        values.forEachIndexed { index, item ->
            if (index > 0) destination.append(',')
            appendValue(item, destination)
        }
        destination.append(']')
    }

    private fun appendQuoted(value: String, destination: Appendable) {
        destination.append('"')
        value.forEach { character ->
            when (character) {
                '"' -> destination.append("\\\"")
                '\\' -> destination.append("\\\\")
                '\b' -> destination.append("\\b")
                '\u000C' -> destination.append("\\f")
                '\n' -> destination.append("\\n")
                '\r' -> destination.append("\\r")
                '\t' -> destination.append("\\t")
                else -> if (character.code < 0x20) {
                    destination.append("\\u")
                    destination.append(character.code.toString(16).padStart(4, '0'))
                } else destination.append(character)
            }
        }
        destination.append('"')
    }
}

package com.tvremote.appletv

import java.io.IOException

/** What an Apple TV tells about the text box in use. Changes have to name its [session]. */
internal class TextSession(val session: ByteArray, val text: String)

/** Null when [archive] does not describe a text box. */
internal fun readTextSession(archive: ByteArray): TextSession? {
    val root = try {
        readPlist(archive) as? Map<*, *>
    } catch (e: IOException) {
        null
    }
    val objects = root?.get("\$objects") as? List<*> ?: return null
    fun find(vararg path: String): Any? = path.fold(root["\$top"]) { at, key ->
        val next = (at as? Map<*, *>)?.get(key)
        if (next is Uid) objects.getOrNull(next.index) else next
    }
    val session = find("sessionUUID") as? ByteArray ?: find("sessionUUID", "NS.uuidbytes") as? ByteArray ?: return null
    return TextSession(session, find("documentState", "docSt", "contextBeforeInput") as? String ?: "")
}

internal fun clearTextArchive(session: ByteArray) = textArchive(
    mapOf("\$class" to Uid(7), "targetSessionUUID" to Uid(5), "keyboardOutput" to Uid(2), "textToAssert" to Uid(4)),
    mapOf("\$class" to Uid(3)),
    classOf("TIKeyboardOutput"),
    "",
    session,
)

internal fun insertTextArchive(session: ByteArray, text: String) = textArchive(
    mapOf("keyboardOutput" to Uid(2), "\$class" to Uid(7), "targetSessionUUID" to Uid(5)),
    mapOf("insertionText" to Uid(3), "\$class" to Uid(4)),
    text,
    classOf("TIKeyboardOutput"),
    session,
)

/** Objects as Apple's own archiver numbers them: [operations] is 1, then [output], [third], [fourth], and the session is 5. */
private fun textArchive(operations: Map<String, Uid>, output: Map<String, Uid>, third: Any, fourth: Any, session: ByteArray) = writePlist(
    mapOf(
        "\$version" to 100_000,
        "\$archiver" to "RTIKeyedArchiver",
        "\$top" to mapOf("textOperations" to Uid(1)),
        "\$objects" to listOf(
            "\$null",
            operations,
            output,
            third,
            fourth,
            mapOf("NS.uuidbytes" to session, "\$class" to Uid(6)),
            classOf("NSUUID"),
            classOf("RTITextOperations"),
        ),
    ),
)

private fun classOf(name: String) = mapOf("\$classname" to name, "\$classes" to listOf(name, "NSObject"))

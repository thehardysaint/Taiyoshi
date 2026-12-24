package app.taiyoshi.core.security

/**
 * Parser for Android binary XML (AXML), the encoding of an APK's
 * `AndroidManifest.xml`. Taiyoshi must read package identity and
 * versions *before* installation, and the only way to do that is to
 * decode the binary manifest directly.
 *
 * Implemented from the public ResChunk/ResXMLTree layout:
 *  - chunk header: u16 type, u16 headerSize, u32 size
 *  - string pool (0x0001), UTF-8 or UTF-16
 *  - start element (0x0102) carrying attributes
 *
 * The parser is bounds-checked everywhere and never trusts lengths from
 * the file; malformed input throws [AxmlParseException] which callers
 * convert to a validation failure.
 */
object AxmlParser {

    private const val RES_XML_TYPE = 0x0003
    private const val RES_STRING_POOL_TYPE = 0x0001
    private const val RES_START_ELEMENT_TYPE = 0x0102
    private const val UTF8_FLAG = 0x100
    private const val CHUNK_HEADER_SIZE = 8

    // TypedValue data types we care about
    private const val TYPE_NULL = 0x00
    private const val TYPE_REFERENCE = 0x01
    private const val TYPE_STRING = 0x03
    private const val TYPE_INT_DEC = 0x10
    private const val TYPE_INT_HEX = 0x11
    private const val TYPE_INT_BOOLEAN = 0x12

    private const val MAX_CHUNKS = 10_000
    private const val MAX_STRINGS = 200_000

    data class Attribute(
        val name: String,
        val value: String?,
        val rawValue: String?,
        val dataType: Int,
        val data: Int,
    ) {
        fun asString(): String? = value ?: rawValue

        fun asIntOrNull(): Int? = when (dataType) {
            TYPE_INT_DEC, TYPE_INT_HEX -> data
            TYPE_INT_BOOLEAN -> if (data != 0) 1 else 0
            TYPE_STRING -> (value ?: rawValue)?.toIntOrNull()
            else -> null
        }
    }

    data class Element(
        val name: String,
        val attributes: List<Attribute>,
    ) {
        fun attribute(name: String): Attribute? = attributes.firstOrNull { it.name == name }
        fun attrString(name: String): String? = attribute(name)?.asString()
        fun attrInt(name: String): Int? = attribute(name)?.asIntOrNull()
    }

    data class Document(val elements: List<Element>) {
        val manifest: Element? get() = elements.firstOrNull { it.name == "manifest" }
        val packageName: String? get() = manifest?.attrString("package")
        val versionCode: Int? get() = manifest?.attrInt("versionCode")
        val versionName: String? get() = manifest?.attrString("versionName")
        val usesSdk: Element? get() = elements.firstOrNull { it.name == "uses-sdk" }
        val minSdkVersion: Int? get() = usesSdk?.attrInt("minSdkVersion")
        val targetSdkVersion: Int? get() = usesSdk?.attrInt("targetSdkVersion")
    }

    fun parse(bytes: ByteArray): Document {
        if (bytes.size < CHUNK_HEADER_SIZE) throw AxmlParseException("Manifest too small")
        val buf = ByteBuffer(bytes)

        val type = buf.u16(0)
        if (type != RES_XML_TYPE) {
            throw AxmlParseException("Not an XML document (type=0x${type.toString(16)})")
        }
        val docSize = buf.u32(4).toLong() and 0xFFFFFFFFL
        if (docSize > bytes.size) {
            // Some producers write a larger declared size; only reject if
            // the actual buffer is far smaller than claimed header implies.
            if (docSize > bytes.size + 1024) throw AxmlParseException("Truncated document")
        }

        var strings: Array<String> = emptyArray()
        var offset = CHUNK_HEADER_SIZE
        var chunks = 0
        val elements = ArrayList<Element>()

        while (offset + CHUNK_HEADER_SIZE <= bytes.size) {
            if (++chunks > MAX_CHUNKS) throw AxmlParseException("Too many chunks")
            val chunkType = buf.u16(offset)
            val headerSize = buf.u16(offset + 2)
            val chunkSize = buf.u32(offset + 4).toLong() and 0xFFFFFFFFL
            if (chunkSize < headerSize || headerSize < CHUNK_HEADER_SIZE) {
                throw AxmlParseException("Bad chunk header at $offset")
            }
            if (offset + chunkSize > bytes.size) {
                throw AxmlParseException("Chunk overruns buffer at $offset")
            }

            when (chunkType) {
                RES_STRING_POOL_TYPE -> strings = parseStringPool(buf, offset, headerSize, chunkSize)
                RES_START_ELEMENT_TYPE -> {
                    val element = parseStartElement(buf, offset, headerSize, strings)
                    if (element != null) elements += element
                }
            }
            offset += chunkSize.toInt()
        }

        if (elements.isEmpty()) throw AxmlParseException("No elements found")
        return Document(elements)
    }

    private fun parseStringPool(
        buf: ByteBuffer,
        offset: Int,
        headerSize: Int,
        chunkSize: Long,
    ): Array<String> {
        // Pool header after chunk header: stringCount, styleCount, flags,
        // stringsStart, stylesStart (5 x u32) — requires headerSize >= 28.
        if (headerSize < 28) throw AxmlParseException("Bad string pool header")
        val stringCount = buf.u32(offset + 8)
        val styleCount = buf.u32(offset + 12)
        val flags = buf.u32(offset + 16)
        val stringsStart = buf.u32(offset + 20)
        if (stringCount > MAX_STRINGS || styleCount > 10_000) {
            throw AxmlParseException("String pool too large")
        }
        val utf8 = (flags and UTF8_FLAG) != 0
        val offsetsBase = offset + headerSize
        val dataBase = offset + stringsStart
        val limit = offset + chunkSize.toInt()
        if (dataBase < offset || dataBase >= limit) {
            throw AxmlParseException("Bad string data offset")
        }

        val out = Array(stringCount.toInt()) { i ->
            val relOffset = buf.u32(offsetsBase + i * 4)
            val start = dataBase + relOffset
            if (start >= limit) throw AxmlParseException("String offset out of range")
            if (utf8) readUtf8String(buf, start, limit)
            else readUtf16String(buf, start, limit)
        }
        return out
    }

    private fun readUtf8String(buf: ByteBuffer, start: Int, limit: Int): String {
        // UTF-8 pool entry: u8/u16 varint charLen, u8/u16 varint byteLen,
        // then bytes + NUL.
        val (_, afterCharLen) = readUtf8Length(buf, start, limit)
        val (byteLen, dataStart) = readUtf8Length(buf, afterCharLen, limit)
        if (byteLen < 0 || dataStart + byteLen > limit) {
            throw AxmlParseException("UTF-8 string out of bounds")
        }
        return String(buf.bytes, dataStart, byteLen, Charsets.UTF_8)
    }

    /** Reads a UTF-8 pool varint length; returns (length, positionAfter). */
    private fun readUtf8Length(buf: ByteBuffer, pos: Int, limit: Int): Pair<Int, Int> {
        var p = pos
        if (p >= limit) throw AxmlParseException("UTF-8 length out of bounds")
        var len = buf.u8(p) and 0xFF
        p++
        if (len and 0x80 != 0) {
            if (p >= limit) throw AxmlParseException("UTF-8 length out of bounds")
            len = ((len and 0x7F) shl 8) or (buf.u8(p) and 0xFF)
            p++
        }
        return len to p
    }

    private fun readUtf16String(buf: ByteBuffer, start: Int, limit: Int): String {
        var pos = start
        if (pos + 2 > limit) throw AxmlParseException("UTF-16 string out of bounds")
        var charLen = buf.u16(pos)
        pos += 2
        if (charLen and 0x8000 != 0) {
            if (pos + 2 > limit) throw AxmlParseException("UTF-16 string out of bounds")
            charLen = ((charLen and 0x7FFF) shl 16) or buf.u16(pos)
            pos += 2
        }
        val byteLen = charLen * 2
        if (byteLen < 0 || pos + byteLen > limit) {
            throw AxmlParseException("UTF-16 string out of bounds")
        }
        val chars = CharArray(charLen)
        for (i in 0 until charLen) chars[i] = buf.u16(pos + i * 2).toChar()
        return String(chars)
    }

    private fun parseStartElement(
        buf: ByteBuffer,
        offset: Int,
        headerSize: Int,
        strings: Array<String>,
    ): Element? {
        // After chunk header (8) + lineNumber(4) + comment(4) comes
        // attributeExt: ns, name, attributeStart, attributeSize,
        // attributeCount, idIndex, classIndex, styleIndex.
        val extOffset = offset + 16
        if (extOffset + 20 > offset + headerSize + 20) {
            // headerSize for start element is 16; ext lives right after.
        }
        if (extOffset + 20 > buf.bytes.size) throw AxmlParseException("Start element truncated")
        val nameIdx = buf.u32(extOffset + 4)
        val attributeStart = buf.u16(extOffset + 8)
        val attributeSize = buf.u16(extOffset + 10)
        val attributeCount = buf.u16(extOffset + 12)
        if (attributeCount > 1024) throw AxmlParseException("Too many attributes")
        if (attributeSize < 20 && attributeCount > 0) {
            throw AxmlParseException("Bad attribute size")
        }

        val elementName = stringAt(strings, nameIdx)
        val attributes = ArrayList<Attribute>(attributeCount)
        val attrsBase = extOffset + attributeStart
        for (i in 0 until attributeCount) {
            val aOff = attrsBase + i * attributeSize
            if (aOff + 20 > buf.bytes.size) throw AxmlParseException("Attribute out of bounds")
            val attrNameIdx = buf.u32(aOff + 4)
            val rawValueIdx = buf.u32(aOff + 8)
            val dataType = buf.u8(aOff + 15) and 0xFF
            val data = buf.u32(aOff + 16)
            val attrName = stringAt(strings, attrNameIdx) ?: continue
            val rawValue = if (rawValueIdx != 0xFFFFFFFF.toInt()) stringAt(strings, rawValueIdx) else null
            val value = if (dataType == TYPE_STRING && data != 0xFFFFFFFF.toInt()) {
                stringAt(strings, data)
            } else {
                null
            }
            attributes += Attribute(attrName, value, rawValue, dataType, data)
        }
        return Element(elementName ?: return null, attributes)
    }

    private fun stringAt(strings: Array<String>, index: Int): String? =
        if (index in strings.indices) strings[index] else null

    private class ByteBuffer(val bytes: ByteArray) {
        fun u8(at: Int): Int {
            if (at < 0 || at >= bytes.size) throw AxmlParseException("Read out of bounds")
            return bytes[at].toInt() and 0xFF
        }

        fun u16(at: Int): Int {
            if (at < 0 || at + 1 >= bytes.size) throw AxmlParseException("Read out of bounds")
            return (bytes[at].toInt() and 0xFF) or ((bytes[at + 1].toInt() and 0xFF) shl 8)
        }

        fun u32(at: Int): Int {
            if (at < 0 || at + 3 >= bytes.size) throw AxmlParseException("Read out of bounds")
            return (bytes[at].toInt() and 0xFF) or
                ((bytes[at + 1].toInt() and 0xFF) shl 8) or
                ((bytes[at + 2].toInt() and 0xFF) shl 16) or
                ((bytes[at + 3].toInt() and 0xFF) shl 24)
        }
    }
}

class AxmlParseException(message: String) : Exception(message)

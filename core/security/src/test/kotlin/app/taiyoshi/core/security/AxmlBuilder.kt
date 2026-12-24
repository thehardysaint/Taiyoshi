package app.taiyoshi.core.security

/**
 * Test-only builder that emits a minimal, well-formed binary Android
 * manifest. It exists so [AxmlParser] is exercised against real byte
 * layouts rather than mocks.
 */
object AxmlBuilder {

    fun buildManifest(
        packageName: String,
        versionCode: Int? = null,
        versionName: String? = null,
        minSdkVersion: Int? = null,
        applicationLabel: String? = null,
    ): ByteArray {
        val strings = LinkedHashSet<String>()
        fun sid(value: String): Int {
            strings.add(value)
            return strings.indexOf(value)
        }

        val pkgIdx = sid(packageName)
        val manifestNameIdx = sid("manifest")
        val packageAttrIdx = sid("package")
        val versionCodeIdx = sid("versionCode")
        val versionNameIdx = sid("versionName")
        val versionNameValueIdx = versionName?.let { sid(it) } ?: -1
        val usesSdkIdx = sid("uses-sdk")
        val minSdkIdx = sid("minSdkVersion")
        val applicationIdx = sid("application")
        val labelIdx = applicationLabel?.let { sid(it) } ?: -1
        val labelAttrIdx = sid("label")

        val stringList = strings.toList()
        val pool = buildStringPool(stringList)

        val chunks = ArrayList<ByteArray>()
        chunks += pool
        chunks += startElement(manifestNameIdx, listOf(
            attr(packageAttrIdx, raw = pkgIdx, type = TYPE_STRING, data = pkgIdx),
            versionCode?.let { attr(versionCodeIdx, type = TYPE_INT_DEC, data = it) },
            versionName?.let { attr(versionNameIdx, raw = versionNameValueIdx, type = TYPE_STRING, data = versionNameValueIdx) },
        ).filterNotNull())
        chunks += endElement(manifestNameIdx)

        if (minSdkVersion != null) {
            chunks += startElement(usesSdkIdx, listOf(attr(minSdkIdx, type = TYPE_INT_DEC, data = minSdkVersion)))
            chunks += endElement(usesSdkIdx)
        }

        chunks += startElement(applicationIdx, listOfNotNull(
            applicationLabel?.let { attr(labelAttrIdx, raw = labelIdx, type = TYPE_STRING, data = labelIdx) },
        ))
        chunks += endElement(applicationIdx)

        val bodySize = chunks.sumOf { it.size }
        val total = 8 + bodySize
        val out = java.io.ByteArrayOutputStream(total)
        out.writeU16(0x0003) // RES_XML_TYPE
        out.writeU16(8)
        out.writeU32(total)
        for (chunk in chunks) out.write(chunk)
        return out.toByteArray()
    }

    // --- chunk writers -------------------------------------------------

    private const val TYPE_STRING = 0x03
    private const val TYPE_INT_DEC = 0x10

    private fun buildStringPool(strings: List<String>): ByteArray {
        val utf8 = ArrayList<ByteArray>(strings.size)
        for (s in strings) {
            val bytes = s.toByteArray(Charsets.UTF_8)
            val entry = java.io.ByteArrayOutputStream()
            // charLen (UTF-16 units; ASCII-only test data → byte length)
            entry.writeVarInt(s.length)
            entry.writeVarInt(bytes.size)
            entry.write(bytes)
            entry.write(0)
            utf8 += entry.toByteArray()
        }
        val headerSize = 28
        val offsetsSize = strings.size * 4
        var stringsStart = headerSize + offsetsSize
        // 4-byte align the string data start
        if (stringsStart % 4 != 0) stringsStart += 4 - (stringsStart % 4)
        var dataSize = 0
        for (e in utf8) dataSize += e.size
        val chunkSize = stringsStart + dataSize

        val out = java.io.ByteArrayOutputStream(chunkSize)
        out.writeU16(0x0001) // RES_STRING_POOL_TYPE
        out.writeU16(headerSize)
        out.writeU32(chunkSize)
        out.writeU32(strings.size)
        out.writeU32(0)          // styleCount
        out.writeU32(0x100)      // UTF8_FLAG
        out.writeU32(stringsStart)
        out.writeU32(0)          // stylesStart
        var offset = 0
        for (e in utf8) {
            out.writeU32(offset)
            offset += e.size
        }
        // padding between offsets and data
        while (out.size() < stringsStart) out.write(0)
        for (e in utf8) out.write(e)
        return out.toByteArray()
    }

    private fun startElement(nameIdx: Int, attributes: List<Attr>): ByteArray {
        val headerSize = 16
        val attrSize = 20
        val chunkSize = headerSize + 20 + attributes.size * attrSize
        val out = java.io.ByteArrayOutputStream(chunkSize)
        out.writeU16(0x0102) // RES_START_ELEMENT_TYPE
        out.writeU16(headerSize)
        out.writeU32(chunkSize)
        out.writeU32(1)              // lineNumber
        out.writeU32(-1)             // comment
        // attributeExt
        out.writeU32(-1)             // ns
        out.writeU32(nameIdx)
        out.writeU16(20)             // attributeStart (from ext start)
        out.writeU16(attrSize)
        out.writeU16(attributes.size)
        out.writeU16(0)              // idIndex
        out.writeU16(0)              // classIndex
        out.writeU16(0)              // styleIndex
        for (a in attributes) {
            out.writeU32(-1)         // attr ns
            out.writeU32(a.nameIdx)
            out.writeU32(a.rawIdx)
            out.writeU16(8)          // typedValue.size
            out.write(0)             // res0
            out.write(a.type)
            out.writeU32(a.data)
        }
        return out.toByteArray()
    }

    private fun endElement(nameIdx: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(24)
        out.writeU16(0x0103) // RES_END_ELEMENT_TYPE
        out.writeU16(16)
        out.writeU32(24)
        out.writeU32(1)
        out.writeU32(-1)
        out.writeU32(-1)      // ns
        out.writeU32(nameIdx)
        return out.toByteArray()
    }

    private data class Attr(val nameIdx: Int, val rawIdx: Int, val type: Int, val data: Int)

    private fun attr(nameIdx: Int, raw: Int = -1, type: Int, data: Int) =
        Attr(nameIdx, raw, type, data)

    // --- little-endian writers -----------------------------------------

    private fun java.io.ByteArrayOutputStream.writeU16(v: Int) {
        write(v and 0xFF)
        write((v ushr 8) and 0xFF)
    }

    private fun java.io.ByteArrayOutputStream.writeU32(v: Int) {
        write(v and 0xFF)
        write((v ushr 8) and 0xFF)
        write((v ushr 16) and 0xFF)
        write((v ushr 24) and 0xFF)
    }

    private fun java.io.ByteArrayOutputStream.writeVarInt(v: Int) {
        require(v < 0x80) { "test data must be ASCII-short" }
        write(v)
    }
}

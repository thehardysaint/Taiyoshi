package app.taiyoshi.domain.repositories

import app.taiyoshi.domain.extensions.ContentWarning
import app.taiyoshi.domain.extensions.ExtensionSource

/**
 * Minimal protobuf wire-format decoder for the ecosystem index schema
 * (`.proto` = Keiyoushi `index.proto`, upstream `mihonapp/tachiyomix`;
 * field numbers cross-checked against Mihon's `NetworkExtensionStore`
 * `@ProtoNumber` annotations — see docs/repository-formats.md).
 *
 * Only the wire primitives needed by that schema are implemented:
 * varint (wire type 0), length-delimited (2), fixed32/fixed64 (1/5)
 * for skipping, and unknown-field skipping so forward-compatible
 * additions (e.g. `Resources.jarUrl` = 501) are ignored, exactly like
 * kotlinx-protobuf does for Mihon.
 *
 * A hand-rolled decoder is deliberate: the schema is small and fixed,
 * the wire format is fully specified, and this keeps the module free of
 * an experimental-API dependency while remaining testable against real
 * `index.pb` fixtures (see RepositoryFormatsTest / fixtures under
 * src/test/resources).
 */
internal object ProtoIndexParser {

    private const val MAX_EXTENSIONS = 64_000
    private const val MAX_SOURCES = 4_096

    fun parse(data: ByteArray): ParsedRepository {
        val reader = ProtoReader(data)
        var name: String? = null
        var badgeLabel: String? = null
        var signingKey: String? = null
        var website: String? = null
        var discord: String? = null
        var iconUrl: String? = null
        var extensionListUrl: String? = null
        var extensions: List<RepositoryIndexValidator.RawExtension>? = null

        try {
            while (!reader.atEnd()) {
                when (val tag = reader.readTag()) {
                    1L -> name = reader.readString()
                    2L -> badgeLabel = reader.readString()
                    3L -> signingKey = reader.readString()
                    4L -> {
                        val contact = reader.readLengthDelimited()
                        val c = ProtoReader(contact)
                        while (!c.atEnd()) {
                            when (c.readTag()) {
                                1L -> website = c.readString()
                                2L -> discord = c.readString()
                                else -> c.skipLastField()
                            }
                        }
                    }
                    5L -> iconUrl = reader.readString()
                    101L -> extensions = readExtensionList(reader.readLengthDelimited())
                    102L -> extensionListUrl = reader.readString()
                    else -> reader.skipLastField()
                }
            }
        } catch (e: IndexParseException) {
            throw e
        } catch (e: Exception) {
            throw IndexParseException("Index protobuf is malformed: ${e.message ?: e::class.java.simpleName}")
        }

        return ParsedRepository(
            format = RepositoryFormat.PROTOBUF,
            meta = RepositoryMeta(
                name = name,
                shortName = badgeLabel,
                website = website,
                discord = discord,
                signingKeyFingerprint = signingKey,
                iconUrl = iconUrl,
            ),
            extensions = extensions ?: emptyList(),
            extensionListUrl = extensionListUrl,
        )
    }

    private fun readExtensionList(bytes: ByteArray): List<RepositoryIndexValidator.RawExtension> {
        val reader = ProtoReader(bytes)
        val out = ArrayList<RepositoryIndexValidator.RawExtension>()
        while (!reader.atEnd()) {
            when (reader.readTag()) {
                1L -> {
                    if (out.size >= MAX_EXTENSIONS) {
                        throw IndexParseException("Index protobuf exceeds $MAX_EXTENSIONS extensions")
                    }
                    out += readExtension(reader.readLengthDelimited())
                }
                else -> reader.skipLastField()
            }
        }
        return out
    }

    private fun readExtension(bytes: ByteArray): RepositoryIndexValidator.RawExtension {
        val reader = ProtoReader(bytes)
        var name = ""
        var packageName = ""
        var apkUrl: String? = null
        var iconUrl: String? = null
        var extensionLib: String? = null
        var versionCode = 0L
        var versionName = ""
        var contentWarning = ContentWarning.UNSPECIFIED
        val sources = ArrayList<ExtensionSource>()

        while (!reader.atEnd()) {
            when (val tag = reader.readTag()) {
                1L -> name = reader.readString()
                2L -> packageName = reader.readString()
                3L -> {
                    val res = ProtoReader(reader.readLengthDelimited())
                    while (!res.atEnd()) {
                        when (res.readTag()) {
                            1L -> apkUrl = res.readString()
                            2L -> iconUrl = res.readString()
                            // 501 (jarUrl) and future fields are skipped.
                            else -> res.skipLastField()
                        }
                    }
                }
                4L -> extensionLib = reader.readString()
                5L -> versionCode = reader.readVarint()
                6L -> versionName = reader.readString()
                7L -> contentWarning = contentWarningOf(reader.readVarint())
                8L -> {
                    if (sources.size >= MAX_SOURCES) {
                        throw IndexParseException("Source list exceeds $MAX_SOURCES entries")
                    }
                    sources += readSource(reader.readLengthDelimited())
                }
                else -> reader.skipLastField()
            }
        }

        return RepositoryIndexValidator.RawExtension(
            packageName = packageName,
            name = name,
            // v2 documents carry per-source languages only; the parser
            // entry point derives the extension-level language.
            language = languageOf(sources),
            versionName = versionName,
            code = versionCode.toString(),
            apk = apkUrl?.substringAfterLast('/').orEmpty(),
            nsfw = contentWarning == ContentWarning.NSFW,
            sources = sources,
            extensionLib = extensionLib,
            iconUrl = iconUrl,
            apkUrl = apkUrl,
            contentWarning = contentWarning,
        )
    }

    private fun readSource(bytes: ByteArray): ExtensionSource {
        val reader = ProtoReader(bytes)
        var id = 0L
        var name = ""
        var language = ""
        var homeUrl: String? = null
        var message: String? = null
        val mirrors = ArrayList<String>()
        while (!reader.atEnd()) {
            when (reader.readTag()) {
                1L -> id = reader.readVarint()
                2L -> name = reader.readString()
                3L -> language = reader.readString()
                4L -> homeUrl = reader.readString().ifBlank { null }
                5L -> mirrors += reader.readString()
                7L -> message = reader.readString().ifBlank { null }
                else -> reader.skipLastField()
            }
        }
        return ExtensionSource(
            id = id,
            name = name,
            language = language,
            baseUrl = homeUrl,
            mirrors = mirrors,
            message = message,
        )
    }

    internal fun languageOf(sources: List<ExtensionSource>): String {
        val langs = sources.map { it.language.trim().lowercase() }
            .filter { it.isNotEmpty() && it != "all" }
            .distinct()
        return when {
            langs.isEmpty() -> "all"
            langs.size == 1 -> langs.first()
            else -> "all"
        }
    }

    private fun contentWarningOf(raw: Long): ContentWarning = when (raw) {
        1L -> ContentWarning.SAFE
        2L -> ContentWarning.MIXED
        3L -> ContentWarning.NSFW
        else -> ContentWarning.UNSPECIFIED
    }
}

/**
 * Sequential reader over a protobuf wire-format byte array.
 * `readTag()` returns the field NUMBER and remembers the wire type so
 * `skipLastField()` can discard unknown fields (including future ones
 * such as `Resources.jarUrl` = 501). Not thread-safe.
 */
internal class ProtoReader(private val data: ByteArray) {
    private var pos = 0
    private var lastWireType = -1

    fun atEnd(): Boolean = pos >= data.size

    /** Reads a base-128 varint as the raw 64-bit pattern. */
    fun readVarint(): Long {
        var result = 0L
        var shift = 0
        while (shift < 64) {
            if (pos >= data.size) throw IndexParseException("Truncated varint")
            val b = data[pos].toInt() and 0xff
            pos++
            result = result or ((b and 0x7f).toLong() shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
        }
        throw IndexParseException("Varint too long")
    }

    /** Reads a tag and returns the field number; wire type is remembered. */
    fun readTag(): Long {
        val tag = readVarint()
        val field = tag ushr 3
        if (field == 0L) throw IndexParseException("Invalid field number 0")
        lastWireType = (tag and 0x7L).toInt()
        return field
    }

    fun readLengthDelimited(): ByteArray {
        requireWireType(2)
        val length = readVarint()
        if (length < 0 || length > data.size - pos) {
            throw IndexParseException("Truncated length-delimited field")
        }
        val out = data.copyOfRange(pos, pos + length.toInt())
        pos += length.toInt()
        return out
    }

    fun readString(): String = String(readLengthDelimited(), Charsets.UTF_8)

    /** Skips the body of the field whose tag was read last. */
    fun skipLastField() {
        when (lastWireType) {
            0 -> readVarint()
            1 -> advance(8)
            2 -> readLengthDelimited()
            5 -> advance(4)
            else -> throw IndexParseException("Unsupported wire type $lastWireType")
        }
    }

    private fun requireWireType(expected: Int) {
        if (lastWireType != expected) {
            throw IndexParseException("Expected wire type $expected, got $lastWireType")
        }
    }

    private fun advance(n: Int) {
        if (pos + n > data.size) throw IndexParseException("Truncated fixed-width field")
        pos += n
    }
}

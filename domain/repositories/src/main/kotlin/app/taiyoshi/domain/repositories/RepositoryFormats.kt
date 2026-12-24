package app.taiyoshi.domain.repositories

import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream

/**
 * Repository document formats observed in the wild (evidence:
 * docs/repository-formats.md — schemas taken from Keiyoushi's
 * `index.proto`/`publish-repo.py`, Mihon's `ExtensionStoreService`,
 * yuzono/manga-repo and Suwayomi/tachiyomi-extension `repo` branch).
 *
 * Repository *descriptors* (`repo.json`) and extension *indexes*
 * (`index.min.json`, `index.json`, `index.pb`) are distinct documents
 * and are never conflated.
 */
enum class RepositoryFormat {
    /** Legacy JSON array of extensions (`index.min.json`). */
    LEGACY_MIN_JSON,

    /** Combined descriptor+index document (`index.json`). */
    COMBINED_JSON,

    /** Gzipped protobuf index (`index.pb`, google-protobuf wire format). */
    PROTOBUF,

    /** Descriptor only (`repo.json`); carries an optional `index_v2` pointer. */
    REPO_DESCRIPTOR,
}

/** Repository-level metadata shared by descriptor and combined formats. */
data class RepositoryMeta(
    val name: String? = null,
    /** Badge/short name (`badgeLabel` or `meta.shortName`). */
    val shortName: String? = null,
    val website: String? = null,
    val discord: String? = null,
    /** SHA-256 hex fingerprint of the repository signing key, when provided. */
    val signingKeyFingerprint: String? = null,
    val iconUrl: String? = null,
)

/** Result of decoding one repository document. */
data class ParsedRepository(
    val format: RepositoryFormat,
    val meta: RepositoryMeta,
    val extensions: List<RepositoryIndexValidator.RawExtension>,
    /** Descriptor documents may point at a v2 index URL to follow. */
    val indexV2Url: String? = null,
    /** Combined indexes may point at a separate extension-list document. */
    val extensionListUrl: String? = null,
)

/** Document decoding helpers shared by the parser entry points. */
object RepositoryDocuments {

    /** Magic bytes of a gzip member (RFC 1952). */
    private const val GZIP_MAGIC_0 = 0x1f
    private const val GZIP_MAGIC_1 = 0x8b

    /** Upper bound on decompressed index size; matches the HTTP cap. */
    const val MAX_DECOMPRESSED_BYTES = 32L * 1024 * 1024

    /** Returns [bytes] decompressed when it is gzip, else [bytes] as-is. */
    fun gunzipIfNeeded(bytes: ByteArray): ByteArray {
        if (bytes.size < 2 ||
            (bytes[0].toInt() and 0xff) != GZIP_MAGIC_0 ||
            (bytes[1].toInt() and 0xff) != GZIP_MAGIC_1
        ) {
            return bytes
        }
        return try {
            val out = java.io.ByteArrayOutputStream(minOf(bytes.size * 3, 1 shl 20))
            val input = GZIPInputStream(ByteArrayInputStream(bytes))
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var total = 0L
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                if (total > MAX_DECOMPRESSED_BYTES) {
                    throw IndexParseException("Decompressed index exceeds $MAX_DECOMPRESSED_BYTES bytes")
                }
                out.write(buffer, 0, n)
            }
            input.close()
            out.toByteArray()
        } catch (e: IndexParseException) {
            throw e
        } catch (e: Exception) {
            throw IndexParseException("Index is not valid gzip data")
        }
    }

    /**
     * First significant byte of a decoded document:
     * `[` (0x5B) array, `{` (0x7B) object, anything else = protobuf
     * candidate. Mirrors Mihon's `ExtensionStoreService` sniffing.
     */
    fun firstSignificantByte(body: ByteArray): Byte? {
        for (b in body) {
            val c = b.toInt().toChar()
            if (!c.isWhitespace()) return b
        }
        return null
    }
}

class IndexParseException(message: String) : Exception(message)

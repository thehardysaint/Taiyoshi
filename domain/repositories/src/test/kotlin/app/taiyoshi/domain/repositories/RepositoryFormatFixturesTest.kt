package app.taiyoshi.domain.repositories

import app.taiyoshi.domain.extensions.ContentWarning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.zip.GZIPOutputStream

/**
 * Validation against REAL repository documents captured from the
 * ecosystem (sources recorded in resources/repository/SOURCES.md).
 * These tests are the guard against inventing schemas: if a parser
 * change breaks a real document, jvm-verify fails here first.
 */
class RepositoryFormatFixturesTest {

    private fun fixture(name: String): ByteArray =
        checkNotNull(javaClass.classLoader?.getResource("repository/$name")) {
            "missing fixture repository/$name"
        }.readBytes()

    private fun fetched(name: String, url: String) =
        FetchedIndex(
            repositoryId = RepositoryId.fromUrl(url),
            url = url,
            body = fixture(name),
            fetchedAt = 0L,
        )

    // --- Keiyoushi (combined index.json, 1743 extensions) -----------------

    @Test
    fun parsesKeiyoushiCombinedIndex() {
        val parsed = RepositoryIndexParser.parse(
            fetched("keiyoushi-index.json", "https://keiyoushi.github.io/extensions/index.json"),
        )
        assertEquals(RepositoryFormat.COMBINED_JSON, parsed.format)
        assertEquals("Keiyoushi", parsed.meta.name)
        assertNotNull(parsed.meta.signingKeyFingerprint)
        assertEquals(1743, parsed.extensions.size)

        val ext = parsed.extensions.first()
        assertTrue(ext.packageName.startsWith("eu.kanade.tachiyomi.extension."))
        assertEquals("1.6", ext.extensionLib)
        assertTrue(ext.apkUrl!!.startsWith("https://"))
        assertNotNull(ext.iconUrl)
        assertTrue(ext.sources.isNotEmpty())
        assertEquals("all", ext.language)
        // Real distribution: every entry carries an explicit content warning.
        assertTrue(
            parsed.extensions.all {
                it.contentWarning != ContentWarning.UNSPECIFIED
            },
        )
        val nsfwCount = parsed.extensions.count { it.contentWarning == ContentWarning.NSFW }
        assertEquals(496, nsfwCount)
    }

    @Test
    fun parsesKeiyoushiGzippedProtoIndex() {
        val parsed = RepositoryIndexParser.parse(
            fetched("keiyoushi-index.pb", "https://keiyoushi.github.io/extensions/index.pb"),
        )
        assertEquals(RepositoryFormat.PROTOBUF, parsed.format)
        assertEquals("Keiyoushi", parsed.meta.name)
        assertEquals(1743, parsed.extensions.size)
        assertEquals(496, parsed.extensions.count { it.contentWarning == ContentWarning.NSFW })
    }

    @Test
    fun protoAndJsonRepresentTheSameCatalog() {
        val json = RepositoryIndexParser.parse(
            fetched("keiyoushi-index.json", "https://keiyoushi.github.io/extensions/index.json"),
        )
        val pb = RepositoryIndexParser.parse(
            fetched("keiyoushi-index.pb", "https://keiyoushi.github.io/extensions/index.pb"),
        )
        assertEquals(
            json.extensions.map { it.packageName to it.code }.toSet(),
            pb.extensions.map { it.packageName to it.code }.toSet(),
        )
    }

    // --- Suwayomi (combined index.json, single extension) -----------------

    @Test
    fun parsesSuwayomiCombinedIndex() {
        val parsed = RepositoryIndexParser.parse(
            fetched("suwayomi-index.json", "https://raw.githubusercontent.com/Suwayomi/tachiyomi-extension/repo/index.json"),
        )
        assertEquals(RepositoryFormat.COMBINED_JSON, parsed.format)
        assertEquals("Suwayomi", parsed.meta.name)
        assertEquals(1, parsed.extensions.size)
        val ext = parsed.extensions.single()
        assertEquals("eu.kanade.tachiyomi.extension.all.tachidesk", ext.packageName)
        assertEquals("1.6", ext.extensionLib)
        assertEquals(ContentWarning.SAFE, ext.contentWarning)
        assertTrue(ext.apkUrl!!.startsWith("https://"))
    }

    @Test
    fun parsesSuwayomiDescriptor() {
        val parsed = RepositoryIndexParser.parse(
            fetched("suwayomi-repo.json", "https://raw.githubusercontent.com/Suwayomi/tachiyomi-extension/repo/repo.json"),
        )
        assertEquals(RepositoryFormat.REPO_DESCRIPTOR, parsed.format)
        assertEquals("Suwayomi", parsed.meta.name)
        assertEquals(
            "https://github.com/suwayomi/tachiyomi-extension/raw/repo/index.pb",
            parsed.indexV2Url,
        )
        assertEquals(
            "263228f0827ca0b66e8aad8eba50d71c0f13927fe6912520f8a05f19667283bc",
            parsed.meta.signingKeyFingerprint,
        )
        assertTrue(parsed.extensions.isEmpty())
    }

    // --- yuzono (descriptor + min array) ----------------------------------

    @Test
    fun parsesYuzonoDescriptorWithoutIndexV2() {
        val parsed = RepositoryIndexParser.parse(
            fetched("yuzono-repo.json", "https://raw.githubusercontent.com/yuzono/manga-repo/main/repo.json"),
        )
        assertEquals(RepositoryFormat.REPO_DESCRIPTOR, parsed.format)
        assertEquals("Yūzōnō", parsed.meta.name)
        assertNull(parsed.indexV2Url)
        assertNotNull(parsed.meta.signingKeyFingerprint)
    }

    @Test
    fun parsesYuzonoMinArray() {
        val parsed = RepositoryIndexParser.parse(
            fetched("yuzono-index.min.json", "https://raw.githubusercontent.com/yuzono/manga-repo/main/index.min.json"),
        )
        assertEquals(RepositoryFormat.LEGACY_MIN_JSON, parsed.format)
        assertTrue(parsed.extensions.isNotEmpty())
        val first = parsed.extensions.first()
        assertEquals("eu.kanade.tachiyomi.extension.all.keiyoushi", first.packageName)
        // relative apk resolved against the document directory
        assertTrue(first.apkUrl!!.startsWith("https://raw.githubusercontent.com/yuzono/manga-repo/main/"))
        assertTrue(first.sources.isNotEmpty())
        assertEquals("all", first.language)
    }

    // --- gzip sniffing (Mihon-style first-byte detection) -----------------

    @Test
    fun sniffsGzippedJsonDocument() {
        val raw = fixture("yuzono-index.min.json")
        val gzipped = java.io.ByteArrayOutputStream().also { out ->
            GZIPOutputStream(out).use { it.write(raw) }
        }.toByteArray()
        val parsed = RepositoryIndexParser.parse(
            FetchedIndex(
                repositoryId = RepositoryId.fromUrl("https://raw.githubusercontent.com/yuzono/manga-repo/main/index.min.json"),
                url = "https://raw.githubusercontent.com/yuzono/manga-repo/main/index.min.json",
                body = gzipped,
                fetchedAt = 0L,
            ),
        )
        assertEquals(RepositoryFormat.LEGACY_MIN_JSON, parsed.format)
        assertTrue(parsed.extensions.isNotEmpty())
    }

    // --- invalid documents stay rejected ----------------------------------

    @Test
    fun rejectsTruncatedProtoDocument() {
        val pb = fixture("keiyoushi-index.pb")
        val truncated = pb.copyOfRange(0, pb.size / 3)
        val result = runCatching {
            RepositoryIndexParser.parse(
                FetchedIndex(
                    repositoryId = RepositoryId.fromUrl("https://example.org/index.pb"),
                    url = "https://example.org/index.pb",
                    body = truncated,
                    fetchedAt = 0L,
                ),
            )
        }
        assertTrue(
            "truncated proto must not parse, got $result",
            result.isFailure || result.getOrNull()!!.extensions.isEmpty(),
        )
    }

    @Test
    fun rejectsJsonObjectWithoutRecognizablePayload() {
        val body = """{"something":"else"}""".toByteArray()
        val result = runCatching {
            RepositoryIndexParser.parse(
                FetchedIndex(
                    repositoryId = RepositoryId.fromUrl("https://example.org/index.json"),
                    url = "https://example.org/index.json",
                    body = body,
                    fetchedAt = 0L,
                ),
            )
        }
        assertTrue("unrecognized object must fail", result.isFailure)
    }

    @Test
    fun rejectsEmptyDocument() {
        val result = runCatching {
            RepositoryIndexParser.parse(
                FetchedIndex(
                    repositoryId = RepositoryId.fromUrl("https://example.org/index.json"),
                    url = "https://example.org/index.json",
                    body = ByteArray(0),
                    fetchedAt = 0L,
                ),
            )
        }
        assertTrue(result.isFailure)
    }

    @Test
    fun resolvesRelativeUrlsAgainstDocumentDirectory() {
        assertEquals(
            "https://repo.example/dir",
            RepositoryIndexParser.documentBaseDir("https://repo.example/dir/index.json"),
        )
        assertEquals(
            "https://repo.example",
            RepositoryIndexParser.documentBaseDir("https://repo.example"),
        )
        assertEquals(
            "https://repo.example/dir",
            RepositoryIndexParser.documentBaseDir("https://repo.example/dir/"),
        )
        assertEquals(
            "https://repo.example/a/b",
            RepositoryIndexParser.documentBaseDir("https://repo.example/a/b/index.min.json"),
        )
        assertFalse(
            RepositoryIndexParser.documentBaseDir("https://repo.example").contains("//dir"),
        )
    }
}

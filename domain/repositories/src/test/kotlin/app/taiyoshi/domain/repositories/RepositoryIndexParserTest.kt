package app.taiyoshi.domain.repositories

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class RepositoryIndexParserTest {

    private fun fetched(body: String) = FetchedIndex(
        repositoryId = RepositoryId.fromUrl("https://repo.example"),
        url = "https://repo.example/index.min.json",
        body = body.toByteArray(),
        fetchedAt = 0L,
    )

    @Test
    fun parsesCanonicalArrayIndex() {
        val json = """
            [
              {
                "name": "Tachiyomi: MangaDex",
                "pkg": "eu.kanade.tachiyomi.extension.all.mangadex",
                "apk": "tachiyomi-all.mangadex-v1.4.207.apk",
                "lang": "all",
                "code": 207,
                "version": "1.4.207",
                "nsfw": 0,
                "sources": [
                  {"id": 72, "name": "MangaDex", "lang": "all", "baseUrl": "https://mangadex.org"}
                ]
              }
            ]
        """.trimIndent()

        val parsed = RepositoryIndexParser.parse(fetched(json))
        assertEquals(1, parsed.extensions.size)
        val ext = parsed.extensions.first()
        assertEquals("eu.kanade.tachiyomi.extension.all.mangadex", ext.packageName)
        assertEquals("Tachiyomi: MangaDex", ext.name)
        assertEquals("all", ext.language)
        assertEquals("207", ext.code)
        assertEquals("1.4.207", ext.versionName)
        assertEquals(false, ext.nsfw)
        assertEquals(1, ext.sources.size)
        assertEquals(72L, ext.sources.first().id)
        assertEquals("https://mangadex.org", ext.sources.first().baseUrl)
    }

    @Test
    fun parsesWrappedObjectIndex() {
        val json = """
            {
              "name": "Keiyoushi",
              "extensions": [
                {"name": "A", "pkg": "eu.kanade.tachiyomi.extension.en.a",
                 "apk": "a.apk", "lang": "en", "code": 1, "version": "1.0", "nsfw": 1}
              ]
            }
        """.trimIndent()
        val parsed = RepositoryIndexParser.parse(fetched(json))
        assertEquals("Keiyoushi", parsed.meta.name)
        assertEquals(1, parsed.extensions.size)
        assertEquals(true, parsed.extensions.first().nsfw)
    }

    @Test
    fun parsesNsfwAsBooleanString() {
        val json = """[{"name":"A","pkg":"eu.kanade.tachiyomi.extension.en.a",
            "apk":"a.apk","lang":"en","code":1,"version":"1.0","nsfw":"true"}]""".trimIndent()
        val parsed = RepositoryIndexParser.parse(fetched(json))
        assertEquals(true, parsed.extensions.first().nsfw)
    }

    @Test
    fun entriesWithoutPackageAreSkipped() {
        val json = """[{"name":"broken","lang":"en"},{"name":"ok",
            "pkg":"eu.kanade.tachiyomi.extension.en.ok","apk":"o.apk","lang":"en",
            "code":1,"version":"1.0"}]""".trimIndent()
        val parsed = RepositoryIndexParser.parse(fetched(json))
        assertEquals(1, parsed.extensions.size)
    }

    @Test
    fun rejectsInvalidJson() {
        try {
            RepositoryIndexParser.parse(fetched("[{ not json"))
            fail("expected IndexParseException")
        } catch (expected: IndexParseException) {
            // ok
        }
    }

    @Test
    fun rejectsWrongRootType() {
        try {
            RepositoryIndexParser.parse(fetched("\"just a string\""))
            fail("expected IndexParseException")
        } catch (expected: IndexParseException) {
            // ok
        }
    }

    @Test
    fun parserPlusValidatorAcceptRealisticIndex() {
        val json = """
            [{"name":"Ext","pkg":"eu.kanade.tachiyomi.extension.en.ext",
              "apk":"tachiyomi-en.ext-v1.4.2.apk","lang":"en","code":2,
              "version":"1.4.2","nsfw":0,"sources":[]}]
        """.trimIndent()
        val parsed = RepositoryIndexParser.parse(fetched(json))
        val repoId = RepositoryId.fromUrl("https://repo.example")
        val result = RepositoryIndexValidator().validate(repoId, "Repo", parsed.extensions)
        assertTrue(result is app.taiyoshi.core.common.TaiyoshiResult.Success)
    }
}

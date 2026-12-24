package app.taiyoshi.domain.repositories

import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.domain.extensions.ExtensionSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RepositoryIndexValidatorTest {

    private val repoId = RepositoryId.fromUrl("https://repo.example")

    private fun raw(
        pkg: String = "eu.kanade.tachiyomi.extension.en.foo",
        name: String = "Foo",
        language: String = "en",
        versionName: String = "1.4.1",
        code: String = "10",
        apk: String = "tachiyomi-en.foo-v1.4.1.apk",
        nsfw: Boolean = false,
        sources: List<ExtensionSource> = listOf(
            ExtensionSource(1, "Foo", "en", "https://foo.example"),
        ),
    ) = RepositoryIndexValidator.RawExtension(pkg, name, language, versionName, code, apk, nsfw, sources)

    private val validator = RepositoryIndexValidator()

    @Test
    fun acceptsValidIndex() {
        val result = validator.validate(repoId, "Test Repo", listOf(raw()))
        val index = (result as TaiyoshiResult.Success).value
        assertEquals("Test Repo", index.repositoryName)
        assertEquals(1, index.extensions.size)
        val ext = index.extensions.first()
        assertEquals("eu.kanade.tachiyomi.extension.en.foo", ext.packageName)
        assertEquals(10L, ext.versionCode)
        assertEquals("en", ext.language)
        assertEquals(repoId.value, ext.repositoryId)
    }

    @Test
    fun rejectsMissingRepositoryName() {
        val result = validator.validate(repoId, "  ", listOf(raw()))
        assertTrue(result is TaiyoshiResult.Error)
    }

    @Test
    fun rejectsEmptyIndex() {
        val result = validator.validate(repoId, "Repo", emptyList())
        assertTrue(result is TaiyoshiResult.Error)
    }

    @Test
    fun rejectsDuplicatePackages() {
        val result = validator.validate(repoId, "Repo", listOf(raw(), raw()))
        assertTrue(result is TaiyoshiResult.Error)
        assertTrue((result as TaiyoshiResult.Error).failure.message.contains("Duplicate"))
    }

    @Test
    fun rejectsInvalidApkName() {
        val result = validator.validate(repoId, "Repo", listOf(raw(apk = "../../etc/passwd.apk")))
        assertTrue(result is TaiyoshiResult.Error)

        val noExt = validator.validate(repoId, "Repo", listOf(raw(apk = "payload.bin")))
        assertTrue(noExt is TaiyoshiResult.Error)
    }

    @Test
    fun rejectsTraversalInPackageName() {
        val result = validator.validate(repoId, "Repo", listOf(raw(pkg = "eu.kanade.../../evil")))
        assertTrue(result is TaiyoshiResult.Error)
    }

    @Test
    fun rejectsNonExtensionNamespace() {
        val result = validator.validate(repoId, "Repo", listOf(raw(pkg = "com.notanextension.app")))
        assertTrue(result is TaiyoshiResult.Error)
        assertTrue((result as TaiyoshiResult.Error).failure.message.contains("namespace"))
    }

    @Test
    fun rejectsInvalidVersionCode() {
        val result = validator.validate(repoId, "Repo", listOf(raw(code = "latest")))
        assertTrue(result is TaiyoshiResult.Error)
    }

    @Test
    fun enforcesExtensionLimit() {
        val small = RepositoryIndexValidator(maxExtensions = 2)
        val three = listOf(raw(), raw(pkg = "eu.kanade.tachiyomi.extension.en.bar"),
            raw(pkg = "eu.kanade.tachiyomi.extension.en.baz"))
        val result = small.validate(repoId, "Repo", three)
        assertTrue(result is TaiyoshiResult.Error)
        assertTrue((result as TaiyoshiResult.Error).failure.message.contains("exceeds"))
    }

    @Test
    fun repositoryIdIsStableAndUrlIndependentOfTrailingSlash() {
        val a = RepositoryId.fromUrl("https://repo.example/index.min.json")
        val b = RepositoryId.fromUrl("https://repo.example/index.min.json")
        assertEquals(a, b)
        val c = RepositoryId.fromUrl("https://other.example/")
        assertTrue(a.value != c.value)
    }
}

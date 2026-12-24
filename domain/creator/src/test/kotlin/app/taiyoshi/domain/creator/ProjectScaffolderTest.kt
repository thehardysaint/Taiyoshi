package app.taiyoshi.domain.creator

import app.taiyoshi.core.common.TaiyoshiResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ProjectScaffolderTest {

    private fun descriptor(
        slug: String = "my_source",
        language: String = "en",
        sources: List<SourceDefinition> = listOf(
            SourceDefinition(1, "My Source", "en", "https://source.example"),
        ),
    ) = ExtensionProjectDescriptor(
        displayName = "My Source Extension",
        slug = slug,
        language = language,
        sources = sources,
    )

    @Test
    fun validatorAcceptsGoodDescriptor() {
        val result = ProjectDescriptorValidator.validate(descriptor())
        assertTrue(result is TaiyoshiResult.Success)
    }

    @Test
    fun validatorRejectsBadInputs() {
        val badSlug = ProjectDescriptorValidator.validate(descriptor(slug = "Bad Slug!"))
        assertTrue(badSlug is TaiyoshiResult.Error)

        val noSources = ProjectDescriptorValidator.validate(descriptor(sources = emptyList()))
        assertTrue(noSources is TaiyoshiResult.Error)

        val badLang = ProjectDescriptorValidator.validate(descriptor(language = "english!!"))
        assertTrue(badLang is TaiyoshiResult.Error)

        val dupIds = ProjectDescriptorValidator.validate(
            descriptor(sources = listOf(
                SourceDefinition(1, "A", "en", "https://a.example"),
                SourceDefinition(1, "B", "en", "https://b.example"),
            )),
        )
        assertTrue(dupIds is TaiyoshiResult.Error)

        val badUrl = ProjectDescriptorValidator.validate(
            descriptor(sources = listOf(SourceDefinition(1, "A", "en", "ftp://x"))),
        )
        assertTrue(badUrl is TaiyoshiResult.Error)
    }

    @Test
    fun scaffolderGeneratesExpectedFileTree() {
        val files = ProjectScaffolder().scaffold(descriptor())
        assertTrue(files.containsKey("settings.gradle.kts"))
        assertTrue(files.containsKey("build.gradle.kts"))
        assertTrue(files.containsKey("app/build.gradle.kts"))
        assertTrue(files.containsKey("app/src/main/AndroidManifest.xml"))
        assertTrue(files.containsKey("README.md"))

        val manifest = files.getValue("app/src/main/AndroidManifest.xml")
        assertTrue(manifest.contains("My Source Extension"))

        val gradle = files.getValue("app/build.gradle.kts")
        assertTrue(gradle.contains("eu.kanade.tachiyomi.extension.en.my_source"))

        val factory = files.getValue(
            "app/src/main/kotlin/eu/kanade/tachiyomi/extension/en/my_source/MySourceFactory.kt",
        )
        assertTrue(factory.contains("package eu.kanade.tachiyomi.extension.en.my_source"))
        assertTrue(factory.contains("MySourceFactory"))
        assertTrue(factory.contains("https://source.example"))
    }

    @Test
    fun scaffolderEscapesQuotesInSourceNames() {
        val files = ProjectScaffolder().scaffold(
            descriptor(sources = listOf(
                SourceDefinition(1, "He said \"hi\"", "en", "https://x.example"),
            )),
        )
        val factory = files.values.first { it.contains("Factory.kt") || it.contains("class ") }
        // The generated source class must remain valid Kotlin
        assertTrue(factory.contains("\\\"hi\\\""))
    }

    @Test
    fun packageNameIsDerivedFromSlugAndLanguage() {
        val d = descriptor(slug = "cool_src", language = "pt_br")
        assertEquals(
            "eu.kanade.tachiyomi.extension.pt_br.cool_src",
            d.packageName,
        )
    }

    @Test
    fun invalidDescriptorNeverScaffolds() {
        val result = ProjectDescriptorValidator.validate(descriptor(slug = "9lives"))
        when (result) {
            is TaiyoshiResult.Error -> Unit
            is TaiyoshiResult.Success -> fail("expected validation failure")
        }
    }
}

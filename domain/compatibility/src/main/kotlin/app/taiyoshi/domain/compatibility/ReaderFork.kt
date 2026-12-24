package app.taiyoshi.domain.compatibility

/**
 * Reader applications in the Tachiyomi ecosystem.
 *
 * `applicationId` values are verified against each project's build
 * configuration (evidence recorded in docs/compatibility.md):
 *  - Mihon      — app.mihon (+ .dev/.foss/.debug suffixes)  [app/build.gradle.kts]
 *  - Komikku    — app.komikku (+ .dev/.rt)                  [app/build.gradle.kts]
 *  - TachiyomiSY— eu.kanade.tachiyomi.sy (+ .debug)         [app/build.gradle.kts]
 *  - TachiyomiJ2K — eu.kanade.tachiyomi.j2k                 [APKMirror/Uptodown listings]
 *  - TachiyomiAZ  — eu.kanade.tachiyomi.az (+ .debug/.rt)   [app/build.gradle]
 *  - Tachiyomi    — eu.kanade.tachiyomi (project discontinued; id kept
 *                   for detecting legacy installs)
 *
 * [applicationIds] lists every package variant that identifies the
 * fork, used for detection under Android package visibility.
 */
enum class ReaderFork(
    val displayName: String,
    val applicationId: String,
    val applicationIds: List<String> = listOf(applicationId).filter { it.isNotEmpty() },
) {
    TACHIYOMI("Tachiyomi", "eu.kanade.tachiyomi"),
    MIHON("Mihon", "app.mihon", listOf("app.mihon", "app.mihon.dev", "app.mihon.foss", "app.mihon.debug")),
    KOMIKKU("Komikku", "app.komikku", listOf("app.komikku", "app.komikku.dev", "app.komikku.rt")),
    TACHIYOMI_SY("TachiyomiSY", "eu.kanade.tachiyomi.sy", listOf("eu.kanade.tachiyomi.sy", "eu.kanade.tachiyomi.sy.debug")),
    TACHIYOMI_J2K("TachiyomiJ2K", "eu.kanade.tachiyomi.j2k"),
    TACHIYOMI_AZ("TachiyomiAZ", "eu.kanade.tachiyomi.az", listOf("eu.kanade.tachiyomi.az", "eu.kanade.tachiyomi.az.debug", "eu.kanade.tachiyomi.az.rt")),
    /** Any other compatible reader discovered generically. */
    GENERIC("Compatible reader", "");

    companion object {
        fun fromApplicationId(packageName: String): ReaderFork =
            entries.firstOrNull { it.applicationIds.contains(packageName) }
                ?: GENERIC

        /** Every package name Taiyoshi asks Android for visibility to. */
        fun allApplicationIds(): List<String> =
            entries.flatMap { it.applicationIds }.distinct()
    }
}

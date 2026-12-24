package app.taiyoshi.domain.compatibility

/**
 * Reader applications in the Tachiyomi ecosystem.
 *
 * Package names are the application ids of the reader apps themselves.
 * Values beyond Mihon/Tachiyomi are best-effort and flagged as such in
 * docs/compatibility.md — they must be confirmed on-device in M2 before
 * being used for automated decisions.
 */
enum class ReaderFork(
    val displayName: String,
    val applicationId: String,
) {
    TACHIYOMI("Tachiyomi", "eu.kanade.tachiyomi"),
    MIHON("Mihon", "app.mihon"),
    KOMIKKU("Komikku", "com.komikku"),
    TACHIYOMI_SY("TachiyomiSY", "eu.kanade.tachiyomi.sy"),
    TACHIYOMI_J2K("TachiyomiJ2K", "eu.kanade.tachiyomi.j2k"),
    TACHIYOMI_AZ("TachiyomiAZ", "eu.kanade.tachiyomi.az"),
    /** Any other compatible reader discovered generically. */
    GENERIC("Compatible reader", "");

    companion object {
        fun fromApplicationId(packageName: String): ReaderFork =
            entries.firstOrNull { it.applicationId == packageName && it.applicationId.isNotEmpty() }
                ?: GENERIC
    }
}

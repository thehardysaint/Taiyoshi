package app.taiyoshi.domain.creator.build

/**
 * Mutable holder for the user-configured build service URL. The
 * Preferences flow writes it; the provider reads it at call time so a
 * settings change takes effect without rebuilding the container.
 *
 * Lives in the domain so feature modules can wire it without depending
 * on data-layer types; `isConfigured` stays empty-string-honest.
 */
class BuildEndpoint {
    @Volatile
    var url: String = ""
}

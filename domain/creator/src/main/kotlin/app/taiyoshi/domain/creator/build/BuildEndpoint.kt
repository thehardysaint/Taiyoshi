package app.taiyoshi.data.creator.build

import app.taiyoshi.core.common.TaiyoshiFailure
import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.domain.creator.build.BuildProvider
import app.taiyoshi.domain.creator.build.BuildStatus
import java.io.File

/**
 * Mutable holder for the user-configured build service URL. The
 * Preferences flow writes it; the provider reads it at call time so a
 * settings change takes effect without rebuilding the container.
 */
class BuildEndpoint {
    @Volatile
    var url: String = ""
}

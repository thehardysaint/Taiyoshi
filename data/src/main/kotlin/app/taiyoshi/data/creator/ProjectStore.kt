package app.taiyoshi.data.creator

import android.content.Context
import app.taiyoshi.domain.creator.ProjectStorage
import java.io.File

/**
 * Android wiring for the file-backed project store: projects live
 * under `<filesDir>/creator-projects/<uuid>/` where only the app can
 * write, keyed by stable UUIDs (never by display name).
 *
 * All persistence logic — atomic writes, bounded history, rename /
 * duplicate / delete, export-import — lives in [ProjectFileStore] so
 * it is reusable and (via the domain port) interface-stable.
 */
class ProjectStore(context: Context) : ProjectStorage by ProjectFileStore(
    File(context.filesDir, "creator-projects"),
)

package app.taiyoshi.domain.updates

import app.taiyoshi.core.common.TaiyoshiFailure

/**
 * Port for downloading + validating an update and staging it for
 * Android's package installer. The Android implementation lives in the
 * data module; this contract stays pure so the domain and tests never
 * touch Android types.
 *
 * Invariants:
 *  - The staged artifact is validated (identity, version, certificate
 *    continuity) before any Uri is handed out.
 *  - Nothing is ever "installed" by Taiyoshi itself — the platform
 *    installer plus explicit user confirmation performs the install.
 */
interface UpdateInstaller {
    sealed interface Outcome {
        data class ReadyToInstall(
            /** content:// Uri for the ACTION_VIEW install intent. */
            val contentUri: String,
            val apkPath: String,
            val sha256: String,
            val reportSummary: String,
        ) : Outcome

        data class Failed(val failure: TaiyoshiFailure) : Outcome
    }

    suspend fun prepare(candidate: UpdateCandidate): Outcome

    /** Deletes previously staged artifacts (safe to call at app start). */
    fun clearStaged()
}

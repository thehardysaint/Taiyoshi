package app.taiyoshi.data.fetch

import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.core.network.HttpTransport
import app.taiyoshi.core.network.RepositoryUrls
import app.taiyoshi.domain.repositories.FetchedIndex
import app.taiyoshi.domain.repositories.IndexFetcher
import app.taiyoshi.domain.repositories.RepositoryId

/**
 * Fetches `<repoUrl>/index.min.json` through the HTTP transport.
 * The canonical ecosystem index lives at that path relative to the
 * repository base URL users paste into Taiyoshi.
 */
class NetworkIndexFetcher(
    private val transport: HttpTransport,
) : IndexFetcher {

    override suspend fun fetch(url: String): TaiyoshiResult<FetchedIndex> {
        val indexUrl = RepositoryUrls.indexUrl(url)
        return when (val result = transport.getIndex(indexUrl)) {
            is TaiyoshiResult.Error -> result
            is TaiyoshiResult.Success -> TaiyoshiResult.success(
                FetchedIndex(
                    repositoryId = RepositoryId.fromUrl(url),
                    url = indexUrl,
                    body = result.value,
                    fetchedAt = System.currentTimeMillis(),
                ),
            )
        }
    }
}

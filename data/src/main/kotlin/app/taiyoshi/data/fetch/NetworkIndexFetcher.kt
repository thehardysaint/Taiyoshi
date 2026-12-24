package app.taiyoshi.data.fetch

import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.core.network.HttpTransport
import app.taiyoshi.domain.repositories.FetchedIndex
import app.taiyoshi.domain.repositories.IndexFetcher
import app.taiyoshi.domain.repositories.RepositoryId

/**
 * Fetches a repository document URL through the HTTP transport.
 *
 * The URL is used exactly as given: [app.taiyoshi.domain.repositories
 * .RepositoryManager] expands base URLs into the canonical candidate
 * list (`index.json`, `index.min.json`, `index.pb`, `repo.json`) and
 * follows descriptor redirects, so this class must not append paths of
 * its own.
 */
class NetworkIndexFetcher(
    private val transport: HttpTransport,
) : IndexFetcher {

    override suspend fun fetch(url: String): TaiyoshiResult<FetchedIndex> {
        return when (val result = transport.getIndex(url)) {
            is TaiyoshiResult.Error -> result
            is TaiyoshiResult.Success -> TaiyoshiResult.success(
                FetchedIndex(
                    repositoryId = RepositoryId.fromUrl(url),
                    url = url,
                    body = result.value,
                    fetchedAt = System.currentTimeMillis(),
                ),
            )
        }
    }
}

package app.taiyoshi.domain.repositories

import app.taiyoshi.core.common.TaiyoshiFailure
import app.taiyoshi.core.common.TaiyoshiResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RepositoryManagerTest {

    private class FakeStore : RepositoryStore {
        val repos = LinkedHashMap<RepositoryId, Repository>()
        val indices = LinkedHashMap<RepositoryId, ValidatedIndex>()

        override fun observeRepositories(): Flow<List<Repository>> =
            flow { emit(repos.values.toList()) }

        override suspend fun getRepositories(): List<Repository> = repos.values.toList()

        override suspend fun getRepository(id: RepositoryId): Repository? = repos[id]

        override suspend fun upsertRepository(repository: Repository) {
            repos[repository.id] = repository
        }

        override suspend fun deleteRepository(id: RepositoryId) {
            repos.remove(id)
            indices.remove(id)
        }

        override suspend fun getLastGoodIndex(id: RepositoryId): ValidatedIndex? = indices[id]

        override suspend fun saveLastGoodIndex(index: ValidatedIndex) {
            indices[index.repositoryId] = index
        }

        override fun observeCachedExtensions(
            repositoryId: RepositoryId?,
        ): Flow<List<app.taiyoshi.domain.extensions.AvailableExtension>> = flow {
            emit(indices.values.flatMap { it.extensions })
        }
    }

    private class FakeFetcher(
        var responder: (String) -> TaiyoshiResult<FetchedIndex>,
    ) : IndexFetcher {
        var fetchCount = 0
        override suspend fun fetch(url: String): TaiyoshiResult<FetchedIndex> {
            fetchCount++
            return responder(url)
        }
    }

    private val goodIndexJson = """
        [{"name":"Good Repo","pkg":"eu.kanade.tachiyomi.extension.en.good",
          "apk":"tachiyomi-en.good-v1.4.1.apk","lang":"en","code":1,
          "version":"1.4.1","nsfw":0,"sources":[]}]
    """.trimIndent()

    private fun fetched(url: String, body: String) = TaiyoshiResult.success(
        FetchedIndex(
            repositoryId = RepositoryId.fromUrl(url),
            url = url,
            body = body.toByteArray(),
            fetchedAt = 1L,
        ),
    )

    @Test
    fun addRepositoryNormalizesAndDeduplicates() = runBlocking {
        val store = FakeStore()
        val manager = RepositoryManager(store, FakeFetcher { fetched("x", goodIndexJson) })

        val first = manager.addRepository("https://repo.example/")
        assertTrue(first is TaiyoshiResult.Success)
        val second = manager.addRepository("https://repo.example")
        assertEquals(
            (first as TaiyoshiResult.Success).value.id,
            (second as TaiyoshiResult.Success).value.id,
        )
        assertEquals(1, store.repos.size)
    }

    @Test
    fun addRepositoryRejectsBadUrl() = runBlocking {
        val store = FakeStore()
        val manager = RepositoryManager(store, FakeFetcher { fetched("x", goodIndexJson) })
        val result = manager.addRepository("ftp://nope.example")
        assertTrue(result is TaiyoshiResult.Error)
        val result2 = manager.addRepository("not a url")
        assertTrue(result2 is TaiyoshiResult.Error)
        assertTrue(store.repos.isEmpty())
    }

    @Test
    fun refreshSucceedsAndPersistsLastGoodIndex() = runBlocking {
        val store = FakeStore()
        val url = "https://repo.example"
        val fetcher = FakeFetcher { fetched(it, goodIndexJson) }
        val manager = RepositoryManager(store, fetcher)
        val repo = (manager.addRepository(url) as TaiyoshiResult.Success).value

        val outcome = manager.refresh(repo.id)
        assertTrue(outcome is RefreshOutcome.Updated)
        assertEquals(1, store.indices.size)
        assertEquals(1, store.getRepository(repo.id)!!.name.let { if (it.isNotEmpty()) 1 else 0 })
        assertNull(store.getRepository(repo.id)!!.lastError)
        assertNotNull(store.getRepository(repo.id)!!.lastGoodSyncAt)

        // Second refresh with same content → Unchanged
        val second = manager.refresh(repo.id)
        assertTrue(second is RefreshOutcome.Unchanged)
    }

    @Test
    fun refreshFailurePreservesLastKnownGood() = runBlocking {
        val store = FakeStore()
        val url = "https://repo.example"
        var healthy = true
        val fetcher = FakeFetcher {
            if (healthy) fetched(it, goodIndexJson)
            else TaiyoshiResult.failure(TaiyoshiFailure.Network("boom", url = it))
        }
        val manager = RepositoryManager(store, fetcher)
        val repo = (manager.addRepository(url) as TaiyoshiResult.Success).value

        manager.refresh(repo.id)
        assertEquals(1, store.indices.size)
        val goodBefore = store.getLastGoodIndex(repo.id)
        assertNotNull(goodBefore)

        healthy = false
        val outcome = manager.refresh(repo.id)
        assertTrue(outcome is RefreshOutcome.Failed)
        // Last-known-good must survive the failed sync
        assertEquals(goodBefore, store.getLastGoodIndex(repo.id))
        val after = store.getRepository(repo.id)!!
        assertNotNull(after.lastError)
        assertNotNull(after.lastGoodSyncAt)
        assertEquals(2, fetcher.fetchCount)
    }

    @Test
    fun refreshRejectsInvalidIndexButKeepsPreviousData() = runBlocking {
        val store = FakeStore()
        val url = "https://repo.example"
        var body = goodIndexJson
        val fetcher = FakeFetcher { fetched(it, body) }
        val manager = RepositoryManager(store, fetcher)
        val repo = (manager.addRepository(url) as TaiyoshiResult.Success).value

        manager.refresh(repo.id)
        body = "[{ garbage"
        val outcome = manager.refresh(repo.id)
        assertTrue(outcome is RefreshOutcome.Failed)
        assertNotNull(store.getLastGoodIndex(repo.id))
    }

    @Test
    fun refreshSkipsDisabledRepositories() = runBlocking {
        val store = FakeStore()
        val fetcher = FakeFetcher { fetched(it, goodIndexJson) }
        val manager = RepositoryManager(store, fetcher)
        val repo = (manager.addRepository("https://repo.example") as TaiyoshiResult.Success).value
        manager.setEnabled(repo.id, false)

        val outcome = manager.refresh(repo.id)
        assertTrue(outcome is RefreshOutcome.Failed)
        assertEquals(0, fetcher.fetchCount)
    }

    @Test
    fun refreshAllOnlyVisitsEnabledRepositories() = runBlocking {
        val store = FakeStore()
        val fetcher = FakeFetcher { fetched(it, goodIndexJson) }
        val manager = RepositoryManager(store, fetcher)
        val a = (manager.addRepository("https://a.example") as TaiyoshiResult.Success).value
        val b = (manager.addRepository("https://b.example") as TaiyoshiResult.Success).value
        manager.setEnabled(b.id, false)

        val outcomes = manager.refreshAll()
        assertEquals(1, outcomes.size)
        assertEquals(a.id, outcomes.first().let { (it as RefreshOutcome.Updated).repositoryId })
    }

    @Test
    fun removeRepositoryDeletesEverything() = runBlocking {
        val store = FakeStore()
        val fetcher = FakeFetcher { fetched(it, goodIndexJson) }
        val manager = RepositoryManager(store, fetcher)
        val repo = (manager.addRepository("https://repo.example") as TaiyoshiResult.Success).value
        manager.refresh(repo.id)
        manager.removeRepository(repo.id)
        assertNull(store.getRepository(repo.id))
        assertNull(store.getLastGoodIndex(repo.id))
    }

    @Test
    fun cancelledRefreshPropagatesAndLeavesStateUntouched() = runBlocking {
        val store = FakeStore()
        // Seed a successful sync first.
        val seedFetcher = FakeFetcher { fetched(it, goodIndexJson) }
        val manager = RepositoryManager(store, seedFetcher)
        val repo = (manager.addRepository("https://repo.example") as TaiyoshiResult.Success).value
        manager.refresh(repo.id)
        val seededRepo = store.getRepository(repo.id)!!
        val seededIndex = store.getLastGoodIndex(repo.id)!!

        // A fetcher that suspends forever (until cancelled).
        val started = CompletableDeferred<Unit>()
        val hangingFetcher = object : IndexFetcher {
            override suspend fun fetch(url: String): TaiyoshiResult<FetchedIndex> {
                started.complete(Unit)
                awaitCancellation()
            }
        }
        val slowManager = RepositoryManager(store, hangingFetcher)
        val job = launch { slowManager.refresh(repo.id) }
        started.await()
        job.cancelAndJoin()
        assertTrue(job.isCancelled)

        // Last-known-good state is byte-for-byte untouched.
        assertEquals(seededRepo, store.getRepository(repo.id))
        assertEquals(seededIndex, store.getLastGoodIndex(repo.id))
    }
}

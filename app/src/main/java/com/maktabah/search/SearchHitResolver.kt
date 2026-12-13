package com.maktabah.search

import android.content.Context
import android.util.LruCache
import com.maktabah.database.BookArchiveIntegrator
import com.maktabah.database.SQLiteDB
import com.maktabah.database.ZstdContextPool
import com.maktabah.database.decompressBlob
import com.maktabah.models.SearchMode
import com.maktabah.models.SnippetResult
import com.maktabah.ui.search.computeArabicHighlightRanges
import com.maktabah.utils.cleaningLineBreaks
import com.maktabah.utils.convertToArabicDigits
import com.maktabah.utils.snippetAround
import com.maktabah.utils.snippetNear
import com.maktabah.utils.stripSpanTags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

internal class RefCountedDbPool<T : Any>(
    private val maxEntries: Int = 8,
    private val closeHandle: (T) -> Unit,
) {
    class Entry<T : Any>(
        val handle: T,
        val queryLock: Any = Any(),
        var activeUsers: Int = 0,
        var markedForClose: Boolean = false,
    )

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry<T>>(maxEntries + 1, 0.75f, true)

    fun acquire(key: String, opener: () -> T?): Entry<T>? {
        synchronized(lock) {
            val existing = entries[key]
            if (existing != null && !existing.markedForClose) {
                existing.activeUsers++
                return existing
            }
            val opened = opener() ?: return null
            val entry = Entry(handle = opened, activeUsers = 1)
            entries[key] = entry
            while (entries.size > maxEntries) {
                val eldestKey = entries.entries.iterator().next().key
                if (eldestKey == key) break
                val evicted = entries.remove(eldestKey) ?: break
                markOrCloseLocked(evicted)
            }
            return entry
        }
    }

    fun release(entry: Entry<T>) {
        synchronized(lock) {
            if (entry.activeUsers > 0) {
                entry.activeUsers--
            }
            if (entry.markedForClose && entry.activeUsers == 0) {
                runCatching { closeHandle(entry.handle) }
            }
        }
    }

    fun evict(key: String) {
        synchronized(lock) {
            val removed = entries.remove(key) ?: return
            markOrCloseLocked(removed)
        }
    }

    fun evictAll() {
        synchronized(lock) {
            val iterator = entries.values.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                iterator.remove()
                markOrCloseLocked(entry)
            }
        }
    }

    private fun markOrCloseLocked(entry: Entry<T>) {
        entry.markedForClose = true
        if (entry.activeUsers == 0) {
            runCatching { closeHandle(entry.handle) }
        }
    }
}

internal data class CachedSearchHit(
    val snippet: String,
    val chapterTitle: String?,
    val remainingCount: Int = 0,
)

private data class ChapterIndexKey(
    val archivePath: String,
    val bookId: Int,
)

object SearchHitResolver {
    // Snippet is query-dependent -> keyed per (content, query). Chapter title is content-only -> keyed by packedId.
    private val snippetCache = LruCache<String, SnippetResult>(1000)
    private val chapterTitleCache = LruCache<Long, String>(1000)
    private val chapterIndexCache = LruCache<ChapterIndexKey, CachedChapterEntries>(100)
    private val highlightCache = LruCache<String, Pair<String, List<IntRange>>>(1000)
    private val dbPool = RefCountedDbPool<SQLiteDB>(maxEntries = 8) { db -> db.close() }
    private val inFlightHits = ConcurrentHashMap<String, CompletableDeferred<CachedSearchHit?>>()
    private val chapterIndexLocks = Array(64) { Any() }
    private val cacheGeneration = AtomicInteger(0)

    /**
     * Returns the query-scoped snippet hit. [CachedSearchHit.chapterTitle] may be null while the
     * chapter title is still being resolved; callers should read it independently via
     * [getCachedChapterTitle] so a snippet miss does not hide an already-cached title.
     */
    internal fun getCachedHit(
        packedId: Long,
        searchKeywords: List<String>,
        mode: SearchMode,
        nearDistance: Int,
    ): CachedSearchHit? {
        val snippet = snippetCache.get(buildHighlightKey(packedId, searchKeywords, mode, nearDistance)) ?: return null
        return CachedSearchHit(snippet.text, chapterTitleCache.get(packedId), snippet.remainingCount)
    }

    internal fun getCachedChapterTitle(packedId: Long): String? = chapterTitleCache.get(packedId)

    private fun buildHighlightKey(
        packedId: Long,
        searchKeywords: List<String>,
        mode: SearchMode,
        nearDistance: Int,
    ): String = "$packedId:${mode.name}:$nearDistance:${searchKeywords.joinToString("\u0000")}"

    fun getCachedHighlightRanges(
        packedId: Long,
        text: String,
        searchKeywords: List<String>,
        mode: SearchMode,
        nearDistance: Int,
    ): List<IntRange>? {
        if (text.isEmpty() || searchKeywords.isEmpty()) return emptyList()
        val entry = highlightCache.get(buildHighlightKey(packedId, searchKeywords, mode, nearDistance))
        return if (entry != null && entry.first == text) entry.second else null
    }

    suspend fun resolveHighlightRanges(
        packedId: Long,
        text: String,
        searchKeywords: List<String>,
        mode: SearchMode,
        nearDistance: Int,
    ): List<IntRange> {
        if (text.isEmpty() || searchKeywords.isEmpty()) return emptyList()
        getCachedHighlightRanges(packedId, text, searchKeywords, mode, nearDistance)?.let { return it }
        return withContext(Dispatchers.Default) {
            coroutineContext.ensureActive()
            val ranges = computeArabicHighlightRanges(text, searchKeywords, mode, nearDistance)
            highlightCache.put(buildHighlightKey(packedId, searchKeywords, mode, nearDistance), text to ranges)
            ranges
        }
    }

    fun invalidateArchive(archivePath: String, bookIds: Set<Int> = emptySet()) {
        dbPool.evict(archivePath)
        cacheGeneration.incrementAndGet()
        if (bookIds.isEmpty()) {
            snippetCache.evictAll()
            chapterTitleCache.evictAll()
            chapterIndexCache.evictAll()
            highlightCache.evictAll()
            cancelFlightsFor(null)
            return
        }
        for (key in snippetCache.snapshot().keys) {
            if (packedIdOf(key)?.let { (it ushr 32).toInt() in bookIds } == true) {
                snippetCache.remove(key)
            }
        }
        for (packedId in chapterTitleCache.snapshot().keys) {
            if ((packedId ushr 32).toInt() in bookIds) {
                chapterTitleCache.remove(packedId)
            }
        }
        for (key in highlightCache.snapshot().keys) {
            if (packedIdOf(key)?.let { (it ushr 32).toInt() in bookIds } == true) {
                highlightCache.remove(key)
            }
        }
        val normalizedPath = File(archivePath).absolutePath
        for (key in chapterIndexCache.snapshot().keys) {
            if (key.archivePath == normalizedPath && key.bookId in bookIds) {
                chapterIndexCache.remove(key)
            }
        }
        cancelFlightsFor(bookIds)
    }

    private fun packedIdOf(key: String): Long? {
        val sep = key.indexOf(':')
        return if (sep > 0) key.substring(0, sep).toLongOrNull() else null
    }

    /** Make in-flight resolutions stop waiting on now-invalid data so they re-resolve. */
    private fun cancelFlightsFor(bookIds: Set<Int>?) {
        for ((key, deferred) in inFlightHits) {
            val packedId = packedIdOf(key) ?: continue
            if (bookIds == null || (packedId ushr 32).toInt() in bookIds) {
                inFlightHits.remove(key, deferred)
                deferred.complete(null)
            }
        }
    }

    fun clearCache() {
        cacheGeneration.incrementAndGet()
        snippetCache.evictAll()
        chapterTitleCache.evictAll()
        chapterIndexCache.evictAll()
        highlightCache.evictAll()
        dbPool.evictAll()
        cancelFlightsFor(null)
    }

    internal suspend fun resolveHit(
        context: Context,
        bookId: Int,
        contentId: Int,
        archiveId: Int,
        searchKeywords: List<String>,
        mode: SearchMode,
        nearDistance: Int,
        cachedSnippet: SnippetResult? = null,
    ): CachedSearchHit? = withContext(Dispatchers.IO) {
        coroutineContext.ensureActive()
        val packedId = (bookId.toLong() shl 32) or (contentId.toLong() and 0xFFFFFFFFL)
        val queryKey = buildHighlightKey(packedId, searchKeywords, mode, nearDistance)

        if (cachedSnippet != null && cachedSnippet.text.isNotEmpty()) {
            snippetCache.put(queryKey, cachedSnippet)
        }

        while (true) {
            coroutineContext.ensureActive()
            val generation = cacheGeneration.get()
            val cachedSnippetResult = snippetCache.get(queryKey)
            val cachedChapterTitle = chapterTitleCache.get(packedId)
            if (cachedSnippetResult != null && cachedChapterTitle != null) {
                if (cacheGeneration.get() == generation) {
                    cacheHighlightRanges(packedId, cachedSnippetResult.text, searchKeywords, mode, nearDistance)
                }
                return@withContext CachedSearchHit(
                    snippet = cachedSnippetResult.text,
                    chapterTitle = cachedChapterTitle,
                    remainingCount = cachedSnippetResult.remainingCount,
                )
            }

            val deferred = CompletableDeferred<CachedSearchHit?>()
            val existingFlight = inFlightHits.putIfAbsent(queryKey, deferred)
            if (existingFlight != null) {
                val shared = existingFlight.await()
                if (shared != null) return@withContext shared
                // Leader failed or was cancelled: take over instead of returning null.
                inFlightHits.remove(queryKey, existingFlight)
                continue
            }

            try {
                val actualArchiveId = if (archiveId > 0) {
                    archiveId
                } else {
                    BookArchiveIntegrator.getArchiveIdForBook(context, bookId) ?: 0
                }
                val archiveFile = File(context.filesDir, "$actualArchiveId.sqlite")
                val snippetResult = when {
                    cachedSnippetResult != null -> cachedSnippetResult
                    cachedSnippet != null && cachedSnippet.text.isNotEmpty() -> cachedSnippet
                    !archiveFile.exists() -> SnippetResult("")
                    else -> {
                        coroutineContext.ensureActive()
                        val rawNass = fetchSingleNass(archiveFile, bookId, contentId).orEmpty()
                        if (rawNass.isBlank()) {
                            SnippetResult("")
                        } else {
                            val normalized = rawNass.cleaningLineBreaks().stripSpanTags().convertToArabicDigits()
                            if (mode == SearchMode.NEAR) {
                                normalized.snippetNear(searchKeywords, nearDistance, contextLength = 60)
                            } else {
                                normalized.snippetAround(searchKeywords, contextLength = 60)
                            }
                        }
                    }
                }

                coroutineContext.ensureActive()
                val chapterTitle = cachedChapterTitle ?: if (archiveFile.exists()) {
                    lookupChapterTitle(archiveFile, bookId, contentId, generation)
                } else {
                    "-"
                }

                // Skip cache writes if an invalidation raced with this resolution.
                val stillValid = cacheGeneration.get() == generation
                if (stillValid) {
                    if (snippetResult.text.isNotEmpty()) {
                        snippetCache.put(queryKey, snippetResult)
                    }
                    if (chapterTitle != null) {
                        chapterTitleCache.put(packedId, chapterTitle)
                    }
                }

                val resolved = CachedSearchHit(
                    snippet = snippetResult.text,
                    chapterTitle = chapterTitle,
                    remainingCount = snippetResult.remainingCount,
                )
                if (stillValid) {
                    cacheHighlightRanges(packedId, resolved.snippet, searchKeywords, mode, nearDistance)
                }
                deferred.complete(resolved)
                return@withContext resolved
            } catch (cancelled: CancellationException) {
                // Do not propagate the leader's cancellation to followers awaiting this flight.
                deferred.complete(null)
                throw cancelled
            } catch (_: Exception) {
                deferred.complete(null)
                return@withContext null
            } finally {
                inFlightHits.remove(queryKey, deferred)
            }
        }
        // Unreachable: every path returns from within the loop above.
        @Suppress("UNREACHABLE_CODE")
        return@withContext null
    }

    internal suspend fun resolveChapterTitle(
        context: Context,
        bookId: Int,
        contentId: Int,
        archiveId: Int,
    ): String? = withContext(Dispatchers.IO) {
        coroutineContext.ensureActive()
        val packedId = (bookId.toLong() shl 32) or (contentId.toLong() and 0xFFFFFFFFL)
        chapterTitleCache.get(packedId)?.let { return@withContext it }

        val generation = cacheGeneration.get()
        val actualArchiveId = if (archiveId > 0) {
            archiveId
        } else {
            BookArchiveIntegrator.getArchiveIdForBook(context, bookId) ?: 0
        }
        val archiveFile = File(context.filesDir, "$actualArchiveId.sqlite")
        val title = if (archiveFile.exists()) {
            lookupChapterTitle(archiveFile, bookId, contentId, generation)
        } else {
            "-"
        }
        if (title != null && cacheGeneration.get() == generation) {
            chapterTitleCache.put(packedId, title)
        }
        title
    }

    private fun cacheHighlightRanges(
        packedId: Long,
        snippet: String,
        searchKeywords: List<String>,
        mode: SearchMode,
        nearDistance: Int,
    ) {
        if (snippet.isEmpty() || searchKeywords.isEmpty()) return
        val key = buildHighlightKey(packedId, searchKeywords, mode, nearDistance)
        if (highlightCache.get(key)?.first == snippet) return
        val ranges = computeArabicHighlightRanges(snippet, searchKeywords, mode, nearDistance)
        highlightCache.put(key, snippet to ranges)
    }

    private fun lookupChapterTitle(
        archiveFile: File,
        bookId: Int,
        contentId: Int,
        generation: Int,
    ): String? {
        val key = ChapterIndexKey(archiveFile.absolutePath, bookId)
        chapterIndexCache.get(key)?.let { return it.chapterTitle(contentId) ?: "-" }
        val lock = chapterIndexLocks[(key.hashCode() and 0x7FFFFFFF) % chapterIndexLocks.size]
        val index = synchronized(lock) {
            chapterIndexCache.get(key) ?: loadChapterEntries(archiveFile, bookId)?.also { loaded ->
                if (cacheGeneration.get() == generation) {
                    chapterIndexCache.put(key, loaded)
                }
            }
        } ?: return null
        return index.chapterTitle(contentId) ?: "-"
    }

    private fun loadChapterEntries(archiveFile: File, bookId: Int): CachedChapterEntries? {
        // Do not cache a failure to open the archive; a later attempt should retry.
        val entry = acquireDb(archiveFile.absolutePath) ?: return null
        val chapters = mutableListOf<ChapterEntry>()
        try {
            synchronized(entry.queryLock) {
                entry.handle.prepare("SELECT id, tit FROM \"t$bookId\" ORDER BY id ASC;")?.use { stmt ->
                    while (stmt.step() == SQLiteDB.SQLITE_ROW) {
                        chapters += ChapterEntry(
                            id = stmt.columnInt(0),
                            title = stmt.columnText(1)?.trim()?.takeIf { it.isNotEmpty() },
                        )
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A missing TOC table is valid for some imported books.
        } finally {
            dbPool.release(entry)
        }
        return CachedChapterEntries(chapters)
    }

    private fun acquireDb(path: String): RefCountedDbPool.Entry<SQLiteDB>? {
        return dbPool.acquire(path) {
            try {
                SQLiteDB(
                    path,
                    SQLiteDB.SQLITE_OPEN_READONLY or SQLiteDB.SQLITE_OPEN_FULLMUTEX,
                )
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun fetchSingleNass(archiveFile: File, bookId: Int, contentId: Int): String? {
        val entry = acquireDb(archiveFile.absolutePath) ?: return null
        var nass: String? = null
        try {
            synchronized(entry.queryLock) {
                entry.handle.prepare("SELECT nass FROM \"b$bookId\" WHERE id = ? LIMIT 1;")?.use { stmt ->
                    stmt.bindInt(1, contentId)
                    if (stmt.step() == SQLiteDB.SQLITE_ROW) {
                        val type = stmt.columnType(0)
                        if (type == SQLiteDB.SQLITE_BLOB) {
                            val ctx = ZstdContextPool.getDecompressCtx()
                            try {
                                val blob = stmt.columnBlobDirect(0)
                                nass = decompressBlob(blob, ctx)
                            } finally {
                                ZstdContextPool.releaseDecompressCtx(ctx)
                            }
                        } else if (type == SQLiteDB.SQLITE_TEXT) {
                            nass = stmt.columnText(0)
                        }
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            dbPool.release(entry)
        }
        return nass
    }
}

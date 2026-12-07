package com.flowreader.app.data.local

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/** One book row plus its chapters (ordered), as a single observable unit. */
data class BookWithChapters(
    @Embedded val book: BookEntity,
    @Relation(parentColumn = "id", entityColumn = "bookId")
    val chapters: List<ChapterEntity>,
)

@Dao
interface BookDao {
    @Query("SELECT COUNT(*) FROM books")
    suspend fun countBooks(): Int

    @Query("SELECT * FROM books WHERE id = :bookId")
    suspend fun getBook(bookId: String): BookEntity?

    @Query("SELECT * FROM books WHERE id = :bookId")
    fun observeBook(bookId: String): Flow<BookEntity?>

    /**
     * All books for the bookshelf (v1.2 #4): imported books first (newest
     * first), the sample book last. The repository maps this to
     * [BookSummary] with per-book progress.
     */
    @Query("SELECT * FROM books ORDER BY isImported DESC, importedAt DESC")
    fun observeAllBooks(): Flow<List<BookEntity>>

    /**
     * Fallback active book: the sample book first (it is never overwritten by
     * an import), then the most recently imported book.
     */
    @Query(
        "SELECT * FROM books ORDER BY CASE WHEN id = 'sample' THEN 0 ELSE 1 END, " +
            "importedAt DESC LIMIT 1",
    )
    suspend fun getFallbackBook(): BookEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBook(book: BookEntity)

    @Query("DELETE FROM books WHERE id = :bookId")
    suspend fun deleteBook(bookId: String)
}

@Dao
interface ChapterDao {
    @Query("SELECT * FROM chapters WHERE bookId = :bookId ORDER BY `index` ASC")
    suspend fun getChaptersForBook(bookId: String): List<ChapterEntity>

    @Query("SELECT * FROM chapters WHERE bookId = :bookId ORDER BY `index` ASC")
    fun observeChaptersForBook(bookId: String): Flow<List<ChapterEntity>>

    @Query("SELECT * FROM chapters WHERE id = :chapterId")
    suspend fun getChapter(chapterId: String): ChapterEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChapters(chapters: List<ChapterEntity>)

    @Query("DELETE FROM chapters WHERE bookId = :bookId")
    suspend fun deleteChaptersForBook(bookId: String)

    /** Book + chapters in one transaction, for the repository's active-book flow. */
    @Transaction
    @Query("SELECT * FROM books WHERE id = :bookId")
    suspend fun getBookWithChapters(bookId: String): BookWithChapters?
}

@Dao
interface NodeDao {
    @Query("SELECT * FROM review_nodes WHERE chapterId = :chapterId ORDER BY id ASC")
    fun observeNodesForChapter(chapterId: String): Flow<List<ReviewNodeEntity>>

    @Query("SELECT * FROM review_nodes WHERE chapterId = :chapterId ORDER BY id ASC")
    suspend fun getNodesForChapter(chapterId: String): List<ReviewNodeEntity>

    @Query("SELECT * FROM review_nodes WHERE id = :nodeId")
    suspend fun getNode(nodeId: String): ReviewNodeEntity?

    /** All nodes of a book (via its chapters), for JSON export. */
    @Query(
        "SELECT n.* FROM review_nodes n JOIN chapters c ON n.chapterId = c.id " +
            "WHERE c.bookId = :bookId ORDER BY c.`index` ASC, n.id ASC",
    )
    suspend fun getNodesForBook(bookId: String): List<ReviewNodeEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNodes(nodes: List<ReviewNodeEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNode(node: ReviewNodeEntity)

    @Query("UPDATE review_nodes SET name = :name WHERE id = :nodeId")
    suspend fun renameNode(nodeId: String, name: String)

    @Query("UPDATE review_nodes SET deleted = :deleted WHERE id = :nodeId")
    suspend fun setNodeDeleted(nodeId: String, deleted: Boolean)

    @Query("DELETE FROM review_nodes WHERE chapterId IN (SELECT id FROM chapters WHERE bookId = :bookId)")
    suspend fun deleteNodesForBook(bookId: String)
}

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks WHERE bookId = :bookId ORDER BY createdAt DESC")
    fun observeBookmarks(bookId: String): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks WHERE bookId = :bookId ORDER BY createdAt DESC")
    suspend fun getBookmarks(bookId: String): List<BookmarkEntity>

    @Query("SELECT COUNT(*) FROM bookmarks WHERE bookId = :bookId")
    fun observeBookmarkCount(bookId: String): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBookmark(bookmark: BookmarkEntity)

    @Query("DELETE FROM bookmarks WHERE id = :bookmarkId")
    suspend fun deleteBookmark(bookmarkId: String)

    /** Importing a new book clears bookmarks (preview behaviour, spec §3.4). */
    @Query("DELETE FROM bookmarks")
    suspend fun clearAllBookmarks()
}

@Dao
interface HistoryDao {
    @Query("SELECT * FROM reading_history ORDER BY time DESC LIMIT 6")
    fun observeHistory(): Flow<List<HistoryEntity>>

    @Query("SELECT * FROM reading_history WHERE bookId = :bookId ORDER BY time DESC LIMIT 6")
    fun observeHistoryForBook(bookId: String): Flow<List<HistoryEntity>>

    @Query("SELECT * FROM reading_history ORDER BY time DESC LIMIT 6")
    suspend fun getHistory(): List<HistoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: HistoryEntity)

    /** Keep only the 6 most recent rows overall (history is per active book in v1). */
    @Query(
        "DELETE FROM reading_history WHERE rowid NOT IN " +
            "(SELECT rowid FROM reading_history ORDER BY time DESC LIMIT 6)",
    )
    suspend fun pruneToSix()

    /** Importing a new book clears history (preview behaviour, spec §3.4). */
    @Query("DELETE FROM reading_history")
    suspend fun clearAllHistory()
}

@Dao
interface ProgressDao {
    @Query("SELECT * FROM reading_progress WHERE bookId = :bookId")
    suspend fun getProgress(bookId: String): ProgressEntity?

    @Query("SELECT * FROM reading_progress WHERE bookId = :bookId")
    fun observeProgress(bookId: String): Flow<ProgressEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveProgress(progress: ProgressEntity)
}

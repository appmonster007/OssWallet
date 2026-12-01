package com.osscabinet.ossWallet.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import androidx.sqlite.db.SupportSQLiteQuery
import com.osscabinet.ossWallet.data.local.entity.TransactionEntity
import com.osscabinet.ossWallet.data.local.entity.TransactionTagCrossRef
import com.osscabinet.ossWallet.data.local.entity.TransactionWithTags
import com.osscabinet.ossWallet.domain.model.query.RawAggregateResult
import kotlinx.coroutines.flow.Flow
import java.math.BigDecimal

data class TransactionSummary(
    val totalIncome: BigDecimal,
    val totalExpense: BigDecimal
)

data class CurrencySummary(
    val currency: String,
    val totalIncome: BigDecimal,
    val totalExpense: BigDecimal
)

@Dao
abstract class TransactionDao {
    @Query("SELECT * FROM transactions WHERE profileId = :profileId ORDER BY timestamp DESC")
    abstract fun getAllTransactions(profileId: Int): Flow<List<TransactionEntity>>

    @Query("SELECT MAX(lastUpdated) FROM transactions WHERE profileId = :profileId")
    abstract fun getLatestTransactionVersion(profileId: Int): Flow<Long?>

    @Transaction
    @Query("SELECT * FROM transactions WHERE profileId = :profileId ORDER BY timestamp DESC")
    abstract fun getAllTransactionsWithTags(profileId: Int): Flow<List<TransactionWithTags>>

    @RawQuery(observedEntities = [TransactionEntity::class])
    abstract fun getFilteredTransactions(query: SupportSQLiteQuery): Flow<List<TransactionEntity>>

    @RawQuery
    abstract suspend fun getFilteredTransactionsSync(query: SupportSQLiteQuery): List<TransactionEntity>

    @Upsert
    abstract suspend fun _insertTransaction(transaction: TransactionEntity): Long

    @Transaction
    open suspend fun insertTransactionWithBalanceUpdate(
        transaction: TransactionEntity,
        accountDao: AccountDao
    ): Long {
        return _insertTransaction(transaction)
    }

    @Query("SELECT * FROM transactions WHERE id = :id AND profileId = :profileId")
    abstract suspend fun getTransactionById(id: Long, profileId: Int): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE accountId = :accountId AND currency = :currency AND categoryId IN (:categoryIds) AND profileId = :profileId LIMIT 1")
    abstract suspend fun getInitialBalanceTransaction(
        accountId: String, currency: String, categoryIds: List<Long>, profileId: Int
    ): TransactionEntity?

    @Query("SELECT DISTINCT currency FROM transactions WHERE accountId = :accountId AND categoryId = :categoryId AND profileId = :profileId")
    abstract suspend fun getCurrenciesForCategory(accountId: String, categoryId: Long, profileId: Int): List<String>

    @Query("SELECT DISTINCT currency FROM transactions WHERE accountId = :accountId AND categoryId IN (:categoryIds) AND profileId = :profileId")
    abstract suspend fun getCurrenciesForCategories(accountId: String, categoryIds: List<Long>, profileId: Int): List<String>

    @Query("UPDATE transactions SET categoryId = :newCategoryId WHERE categoryId IN (:oldCategoryIds)")
    abstract suspend fun reassignCategory(oldCategoryIds: List<Long>, newCategoryId: Long)

    /**
     * Dates every opening balance of [profileId] one day before the earliest real row (not an
     * opening balance or adjustment) of its account. For bulk loads, such as an import, that create
     * the opening balance before the rows it must precede.
     *
     * The literals are `Category.SYSTEM_INITIAL_BALANCE` (1003), `SYSTEM_RECONCILIATION_ADJUSTMENT`
     * (1004) and one day in milliseconds; Room needs compile-time constants in the query text.
     */
    @Query(
        "UPDATE transactions SET lastUpdated = :now, timestamp = " +
            "(SELECT MIN(t.timestamp) FROM transactions t WHERE t.profileId = transactions.profileId " +
            "AND t.accountId = transactions.accountId AND t.categoryId NOT IN (1003, 1004)) - 86400000 " +
            "WHERE profileId = :profileId AND categoryId = 1003 AND EXISTS (SELECT 1 FROM transactions t " +
            "WHERE t.profileId = transactions.profileId AND t.accountId = transactions.accountId " +
            "AND t.categoryId NOT IN (1003, 1004))"
    )
    abstract suspend fun realignOpeningBalances(profileId: Int, now: Long = System.currentTimeMillis())

    @Query("SELECT MIN(timestamp) FROM transactions WHERE accountId = :accountId AND profileId = :profileId AND categoryId NOT IN (:excludedCategoryIds)")
    abstract suspend fun getEarliestTimestampExcluding(
        accountId: String, excludedCategoryIds: List<Long>, profileId: Int
    ): Long?

    @Query("SELECT * FROM transactions WHERE accountId = :accountId AND profileId = :profileId ORDER BY timestamp DESC")
    abstract fun getTransactionsByAccount(
        accountId: String,
        profileId: Int
    ): Flow<List<TransactionEntity>>

    @Delete
    abstract suspend fun _deleteTransaction(transaction: TransactionEntity)

    @Transaction
    open suspend fun deleteTransactionWithBalanceUpdate(
        transaction: TransactionEntity,
        accountDao: AccountDao
    ) {
        _deleteTransaction(transaction)
    }

    @Transaction
    open suspend fun updateTransactionWithBalanceUpdate(
        oldTransaction: TransactionEntity,
        newTransaction: TransactionEntity,
        accountDao: AccountDao
    ): Long {
        return _insertTransaction(newTransaction)
    }

    @Query("SELECT * FROM transactions WHERE profileId = :profileId")
    abstract suspend fun getAllTransactionsSync(profileId: Int): List<TransactionEntity>

    @Query("SELECT currency, SUM(CASE WHEN transactionType = 'income' THEN CAST(amount AS REAL) ELSE 0 END) as totalIncome, SUM(CASE WHEN transactionType = 'expense' THEN CAST(amount AS REAL) ELSE 0 END) as totalExpense FROM transactions WHERE profileId = :profileId GROUP BY currency")
    abstract suspend fun getCurrencySummaries(profileId: Int): List<CurrencySummary>

    @Query("SELECT currency, SUM(CASE WHEN transactionType = 'income' THEN CAST(amount AS REAL) ELSE 0 END) as totalIncome, SUM(CASE WHEN transactionType = 'expense' THEN CAST(amount AS REAL) ELSE 0 END) as totalExpense FROM transactions WHERE profileId = :profileId AND timestamp >= :start AND timestamp <= :end GROUP BY currency")
    abstract suspend fun getCurrencySummariesInRange(
        profileId: Int,
        start: Long,
        end: Long
    ): List<CurrencySummary>

    @Query("SELECT * FROM transactions")
    abstract suspend fun getAllTransactionsSync(): List<TransactionEntity>

    @Query("DELETE FROM transactions")
    abstract suspend fun clearAll()

    @Query("DELETE FROM transaction_tag_cross_ref")
    abstract suspend fun clearAllCrossRefs()

    @Query("SELECT * FROM transactions WHERE tags LIKE '%' || :tagName || '%'")
    abstract suspend fun getTransactionsWithTag(tagName: String): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE tags LIKE '%' || :tagName || '%' AND profileId = :profileId")
    abstract suspend fun getTransactionsWithTag(
        tagName: String,
        profileId: Int
    ): List<TransactionEntity>

    /**
     * Search transactions using Full-Text Search.
     */
    @Query(
        """
        SELECT transactions.* FROM transactions 
        JOIN transactions_fts ON transactions.id = transactions_fts.docid 
        WHERE transactions_fts MATCH :query AND profileId = :profileId
        ORDER BY timestamp DESC
    """
    )
    abstract fun searchTransactions(profileId: Int, query: String): Flow<List<TransactionEntity>>

    @Query(
        """
        SELECT transactions.* FROM transactions
        JOIN categories ON transactions.categoryId = categories.id
        WHERE categories.name LIKE '%' || :query || '%' AND transactions.profileId = :profileId
        ORDER BY transactions.timestamp DESC
    """
    )
    abstract fun searchTransactionsByCategoryName(
        profileId: Int,
        query: String
    ): Flow<List<TransactionEntity>>

    @Query(
        """
        SELECT transactions.* FROM transactions
        JOIN transactions_fts ON transactions.id = transactions_fts.docid
        WHERE transactions_fts MATCH :ftsQuery AND profileId = :profileId
        UNION
        SELECT transactions.* FROM transactions
        JOIN categories ON transactions.categoryId = categories.id
        WHERE categories.name LIKE '%' || :categoryQuery || '%' AND transactions.profileId = :profileId
        ORDER BY timestamp DESC
    """
    )
    abstract fun searchTransactionsUnified(
        profileId: Int,
        ftsQuery: String,
        categoryQuery: String
    ): Flow<List<TransactionEntity>>

    /** One-shot global search: full-text hits plus category-name hits, newest first. */
    @Query(
        """
        SELECT transactions.* FROM transactions
        JOIN transactions_fts ON transactions.id = transactions_fts.docid
        WHERE transactions_fts MATCH :ftsQuery AND transactions.profileId = :profileId
        UNION
        SELECT transactions.* FROM transactions
        JOIN categories ON transactions.categoryId = categories.id
        WHERE instr(lower(categories.name), lower(:categoryQuery)) > 0 AND transactions.profileId = :profileId
        ORDER BY timestamp DESC
        LIMIT :limit
    """
    )
    abstract suspend fun searchText(profileId: Int, ftsQuery: String, categoryQuery: String, limit: Int): List<TransactionEntity>

    /** instr rather than LIKE so a typed % or _ is just a character. */
    @Query(
        """
        SELECT * FROM transactions
        WHERE profileId = :profileId AND instr(lower(tags), lower(:tag)) > 0
        ORDER BY timestamp DESC LIMIT :limit
    """
    )
    abstract suspend fun searchByTag(profileId: Int, tag: String, limit: Int): List<TransactionEntity>

    /** Amounts are stored as text; compare by magnitude so expenses and income both match. */
    @Query(
        """
        SELECT * FROM transactions
        WHERE profileId = :profileId AND abs(CAST(amount AS REAL)) BETWEEN :min AND :max
        ORDER BY timestamp DESC LIMIT :limit
    """
    )
    abstract suspend fun searchByAmount(profileId: Int, min: Double, max: Double, limit: Int): List<TransactionEntity>

    @Query("SELECT MIN(timestamp) FROM transactions WHERE profileId = :profileId")
    abstract suspend fun getMinTransactionTimestamp(profileId: Int): Long?

    @Query("SELECT DISTINCT payee FROM transactions WHERE profileId = :profileId AND payee IS NOT NULL AND payee != '' ORDER BY payee ASC")
    abstract suspend fun getUniquePayees(profileId: Int): List<String>

    @Query("SELECT DISTINCT payee FROM transactions WHERE profileId = :profileId AND payee IS NOT NULL AND payee != '' ORDER BY payee ASC")
    abstract fun observeUniquePayees(profileId: Int): Flow<List<String>>

    @Query("SELECT DISTINCT note FROM transactions WHERE profileId = :profileId AND note IS NOT NULL AND note != '' ORDER BY note ASC")
    abstract suspend fun getUniqueNotes(profileId: Int): List<String>

    @Query("SELECT DISTINCT note FROM transactions WHERE profileId = :profileId AND note IS NOT NULL AND note != '' ORDER BY note ASC")
    abstract fun observeUniqueNotes(profileId: Int): Flow<List<String>>

    @Update
    abstract suspend fun updateTransactions(transactions: List<TransactionEntity>)

    @Upsert
    abstract suspend fun insertTransactions(transactions: List<TransactionEntity>)

    @Upsert
    abstract suspend fun insertTransaction(transaction: TransactionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertTransactionTagCrossRef(crossRef: TransactionTagCrossRef)

    @Query("DELETE FROM transaction_tag_cross_ref WHERE transactionId = :transactionId")
    abstract suspend fun deleteTransactionTagCrossRefs(transactionId: Long)

    @Delete
    abstract suspend fun deleteTransaction(transaction: TransactionEntity)

    @RawQuery
    abstract suspend fun aggregateTransactionsSync(query: SupportSQLiteQuery): List<RawAggregateResult>

    @RawQuery(observedEntities = [TransactionEntity::class])
    abstract fun aggregateTransactions(query: SupportSQLiteQuery): Flow<List<RawAggregateResult>>
}

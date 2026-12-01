package com.osscabinet.ossWallet.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.sqlite.db.SupportSQLiteDatabase
import com.osscabinet.ossWallet.data.local.dao.AccountDao
import com.osscabinet.ossWallet.data.local.dao.BudgetDao
import com.osscabinet.ossWallet.data.local.dao.CardCacheDao
import com.osscabinet.ossWallet.data.local.dao.CategoryDao
import com.osscabinet.ossWallet.data.local.dao.CurrencyDao
import com.osscabinet.ossWallet.data.local.dao.FilterDao
import com.osscabinet.ossWallet.data.local.dao.AttachmentDao
import com.osscabinet.ossWallet.data.local.dao.GoalDao
import com.osscabinet.ossWallet.data.local.dao.LoanDao
import com.osscabinet.ossWallet.data.local.dao.LoanPaymentDao
import com.osscabinet.ossWallet.data.local.dao.PlannedPaymentDao
import com.osscabinet.ossWallet.data.local.dao.PlannedPaymentOccurrenceDao
import com.osscabinet.ossWallet.data.local.dao.ProfileDao
import com.osscabinet.ossWallet.data.local.dao.TagDao
import com.osscabinet.ossWallet.data.local.dao.TemplateDao
import com.osscabinet.ossWallet.data.local.dao.TransactionDao
import com.osscabinet.ossWallet.data.local.dao.TransactionLinkDao
import com.osscabinet.ossWallet.data.local.entity.AccountEntity
import com.osscabinet.ossWallet.data.local.entity.CreditCardDetailsEntity
import com.osscabinet.ossWallet.data.local.entity.BudgetEntity
import com.osscabinet.ossWallet.data.local.entity.CardCacheEntity
import com.osscabinet.ossWallet.data.local.entity.CategoryEntity
import com.osscabinet.ossWallet.data.local.entity.CurrencyRateEntity
import com.osscabinet.ossWallet.data.local.entity.FilterEntity
import com.osscabinet.ossWallet.data.local.entity.AttachmentEntity
import com.osscabinet.ossWallet.data.local.entity.GoalEntity
import com.osscabinet.ossWallet.data.local.entity.LoanEntity
import com.osscabinet.ossWallet.data.local.entity.LoanPaymentEntity
import com.osscabinet.ossWallet.data.local.entity.PlannedPaymentEntity
import com.osscabinet.ossWallet.data.local.entity.PlannedPaymentOccurrenceEntity
import com.osscabinet.ossWallet.data.local.entity.ProfileEntity
import com.osscabinet.ossWallet.data.local.entity.TagEntity
import com.osscabinet.ossWallet.data.local.entity.TemplateEntity
import com.osscabinet.ossWallet.data.local.entity.TransactionEntity
import com.osscabinet.ossWallet.data.local.entity.TransactionFtsEntity
import com.osscabinet.ossWallet.data.local.entity.TransactionLinkEntity
import com.osscabinet.ossWallet.data.local.entity.TransactionTagCrossRef
import com.osscabinet.ossWallet.domain.model.SystemCategory
import com.osscabinet.ossWallet.domain.model.SystemTag
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [
        TransactionEntity::class,
        TransactionFtsEntity::class,
        TransactionLinkEntity::class,
        TransactionTagCrossRef::class,
        CurrencyRateEntity::class,
        AccountEntity::class,
        CategoryEntity::class,
        TagEntity::class,
        ProfileEntity::class,
        TemplateEntity::class,
        FilterEntity::class,
        PlannedPaymentEntity::class,
        PlannedPaymentOccurrenceEntity::class,
        BudgetEntity::class,
        LoanEntity::class,
        LoanPaymentEntity::class,
        CardCacheEntity::class,
        GoalEntity::class,
        AttachmentEntity::class,
        CreditCardDetailsEntity::class
    ],
    version = 1,
    exportSchema = true
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun transactionDao(): TransactionDao
    abstract fun transactionLinkDao(): TransactionLinkDao
    abstract fun currencyDao(): CurrencyDao
    abstract fun accountDao(): AccountDao
    abstract fun categoryDao(): CategoryDao
    abstract fun tagDao(): TagDao
    abstract fun profileDao(): ProfileDao
    abstract fun templateDao(): TemplateDao
    abstract fun filterDao(): FilterDao
    abstract fun plannedPaymentDao(): PlannedPaymentDao
    abstract fun plannedPaymentOccurrenceDao(): PlannedPaymentOccurrenceDao
    abstract fun budgetDao(): BudgetDao
    abstract fun loanDao(): LoanDao
    abstract fun loanPaymentDao(): LoanPaymentDao
    abstract fun cardCacheDao(): CardCacheDao
    abstract fun goalDao(): GoalDao
    abstract fun attachmentDao(): AttachmentDao

    companion object {
        init {
            System.loadLibrary("sqlcipher")
        }

        private fun upgradeToFts4(db: SupportSQLiteDatabase) {
            // Drop ALL possible FTS triggers (Room-generated, manual, old, new)
            db.execSQL("DROP TRIGGER IF EXISTS room_fts_content_sync_transactions_fts_BEFORE_UPDATE")
            db.execSQL("DROP TRIGGER IF EXISTS room_fts_content_sync_transactions_fts_BEFORE_DELETE")
            db.execSQL("DROP TRIGGER IF EXISTS room_fts_content_sync_transactions_fts_AFTER_UPDATE")
            db.execSQL("DROP TRIGGER IF EXISTS room_fts_content_sync_transactions_fts_AFTER_INSERT")
            db.execSQL("DROP TRIGGER IF EXISTS transactions_fts_content_sync_ins")
            db.execSQL("DROP TRIGGER IF EXISTS transactions_fts_content_sync_upd")
            db.execSQL("DROP TRIGGER IF EXISTS transactions_fts_content_sync_del")
            db.execSQL("DROP TRIGGER IF EXISTS manual_fts_content_sync_ins")
            db.execSQL("DROP TRIGGER IF EXISTS manual_fts_content_sync_upd")
            db.execSQL("DROP TRIGGER IF EXISTS manual_fts_content_sync_del")

            // Recreate table as FTS4 (Room natively supports FTS4)
            db.execSQL("DROP TABLE IF EXISTS transactions_fts")
            db.execSQL(
                "CREATE VIRTUAL TABLE IF NOT EXISTS `transactions_fts` " +
                        "USING fts4(note, payee, name, content=`transactions`)"
            )

            // Create FTS4 triggers using docid (Room's standard for FTS4)
            db.execSQL(
                """
                CREATE TRIGGER room_fts_content_sync_transactions_fts_AFTER_INSERT AFTER INSERT ON `transactions` BEGIN
                  INSERT INTO transactions_fts(docid, note, payee, name) VALUES (new.id, new.note, new.payee, new.name);
                END
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TRIGGER room_fts_content_sync_transactions_fts_AFTER_UPDATE AFTER UPDATE ON `transactions` BEGIN
                  DELETE FROM transactions_fts WHERE docid = old.id;
                  INSERT INTO transactions_fts(docid, note, payee, name) VALUES (new.id, new.note, new.payee, new.name);
                END
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TRIGGER room_fts_content_sync_transactions_fts_AFTER_DELETE AFTER DELETE ON `transactions` BEGIN
                  DELETE FROM transactions_fts WHERE docid = old.id;
                END
                """.trimIndent()
            )

            // Initial index build
            db.execSQL("INSERT INTO transactions_fts(docid, note, payee, name) SELECT id, note, payee, name FROM `transactions`")
        }

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context, passphrase: ByteArray): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val factory = SupportOpenHelperFactory(passphrase)

                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "osswallet_manager_db"
                ).openHelperFactory(factory)
                    .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
                    .addCallback(object : Callback() {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            super.onCreate(db)
                            upgradeToFts4(db)
                            ensureSystemCategories(db)
                            ensureSystemTags(db)
                            context.applicationContext.assets.open("default_data.sql")
                                .bufferedReader()
                                .useLines { lines ->
                                    lines.map { it.trim() }
                                        .filter { it.isNotBlank() && !it.startsWith("--") }
                                        .forEach { db.execSQL(it) }
                                }
                        }

                        override fun onOpen(db: SupportSQLiteDatabase) {
                            super.onOpen(db)
                            ensureSystemCategories(db)
                            ensureSystemTags(db)
                            pruneOrphanedCategories(db)
                            OpeningBalanceGuard.install(db)
                        }

                        /**
                         * One-time cleanup for installs that predate CategoryEntity's
                         * self-referencing cascade FK: categories whose parentId no longer
                         * resolves to an existing row (plus their own descendants) are
                         * reassigned to "Other" and deleted. No-op once no orphans remain.
                         */
                        private fun pruneOrphanedCategories(db: SupportSQLiteDatabase) {
                            val orphanTreeIds = mutableListOf<Long>()
                            db.query(
                                """
                                WITH RECURSIVE orphan_roots(id) AS (
                                    SELECT id FROM categories
                                    WHERE parentId IS NOT NULL AND parentId NOT IN (SELECT id FROM categories)
                                ),
                                orphan_tree(id) AS (
                                    SELECT id FROM orphan_roots
                                    UNION
                                    SELECT c.id FROM categories c JOIN orphan_tree ot ON c.parentId = ot.id
                                )
                                SELECT id FROM orphan_tree
                                """.trimIndent()
                            ).use { cursor ->
                                while (cursor.moveToNext()) {
                                    orphanTreeIds.add(cursor.getLong(0))
                                }
                            }
                            if (orphanTreeIds.isEmpty()) return

                            val placeholders = orphanTreeIds.joinToString(",") { "?" }
                            val args = orphanTreeIds.toTypedArray()
                            db.execSQL(
                                "UPDATE transactions SET categoryId = ${SystemCategory.OTHERS.id} WHERE categoryId IN ($placeholders)",
                                args
                            )
                            db.execSQL(
                                "UPDATE templates SET categoryId = ${SystemCategory.OTHERS.id} WHERE categoryId IN ($placeholders)",
                                args
                            )
                            // Deleting any row in the tree cascades to its descendants via the FK,
                            // so deleting the whole set (roots and descendants alike) is safe and simple.
                            db.execSQL("DELETE FROM categories WHERE id IN ($placeholders)", args)
                        }

                        private fun ensureSystemCategories(db: SupportSQLiteDatabase) {
                            SystemCategory.entries.forEach { sc ->
                                // IGNORE keeps a user's edits to a system category; only a missing one is re-created
                                db.execSQL(
                                    "INSERT OR IGNORE INTO categories (id, name, iconName, colorHex, isDefault, parentId, nature) VALUES (?, ?, ?, ?, 1, ?, ?)",
                                    arrayOf<Any?>(
                                        sc.id,
                                        sc.displayName,
                                        sc.iconName,
                                        sc.colorHex,
                                        sc.parentId,
                                        sc.nature.value
                                    )
                                )
                            }
                        }

                        private fun ensureSystemTags(db: SupportSQLiteDatabase) {
                            SystemTag.entries.forEach { st ->
                                // Tag names are unique, so an existing tag of that name wins.
                                db.execSQL(
                                    "INSERT OR IGNORE INTO tags (id, name, colorHex) VALUES (?, ?, ?)",
                                    arrayOf<Any?>(st.id, st.tagName, st.colorHex)
                                )
                            }
                        }
                    })
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}

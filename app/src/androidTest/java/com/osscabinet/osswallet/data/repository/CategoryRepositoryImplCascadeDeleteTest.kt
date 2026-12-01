package com.osscabinet.ossWallet.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.osscabinet.ossWallet.data.local.AppDatabase
import com.osscabinet.ossWallet.data.local.entity.CategoryEntity
import com.osscabinet.ossWallet.data.local.entity.TemplateEntity
import com.osscabinet.ossWallet.data.local.entity.TransactionEntity
import com.osscabinet.ossWallet.domain.model.Category
import com.osscabinet.ossWallet.domain.model.EntryMode
import com.osscabinet.ossWallet.domain.model.TransactionType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.math.BigDecimal

/**
 * Deleting a category with descendants and assigned transactions/templates, against a real
 * (in-memory) database: the descendants must be gone (via CategoryEntity's cascade FK), and
 * every transaction/template that pointed at the deleted category or any of its descendants
 * must be reassigned to "Other" rather than throwing a RESTRICT constraint violation.
 */
@RunWith(AndroidJUnit4::class)
class CategoryRepositoryImplCascadeDeleteTest {
    private lateinit var db: AppDatabase
    private lateinit var repository: CategoryRepositoryImpl

    @Before
    fun setup() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        repository = CategoryRepositoryImpl(db.categoryDao(), db.transactionDao(), db.templateDao(), db)

        // parent (1) -> child (2) -> grandchild (3)
        db.categoryDao().insertCategory(CategoryEntity(id = 1, name = "Parent", iconName = "i", colorHex = -1, parentId = null))
        db.categoryDao().insertCategory(CategoryEntity(id = 2, name = "Child", iconName = "i", colorHex = -1, parentId = 1))
        db.categoryDao().insertCategory(CategoryEntity(id = 3, name = "Grandchild", iconName = "i", colorHex = -1, parentId = 2))

        db.transactionDao().insertTransaction(
            TransactionEntity(
                id = 100, name = "t-parent", amount = BigDecimal("-1"), timestamp = 0L, currency = "USD",
                transactionType = TransactionType.EXPENSE, accountId = null, categoryId = 1, profileId = 1
            )
        )
        db.transactionDao().insertTransaction(
            TransactionEntity(
                id = 101, name = "t-grandchild", amount = BigDecimal("-1"), timestamp = 0L, currency = "USD",
                transactionType = TransactionType.EXPENSE, accountId = null, categoryId = 3, profileId = 1
            )
        )
        db.templateDao().insertTemplate(
            TemplateEntity(
                id = 200, name = "tmpl", categoryId = 2, amount = BigDecimal("-1"),
                entryMode = EntryMode.EXPENSE, currency = "USD"
            )
        )
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun deletingAParent_cascadesToDescendants_andReassignsTransactionsAndTemplatesToOther() = runBlocking<Unit> {
        repository.deleteCategory(Category(id = 1, name = "Parent", iconName = "i", colorHex = -1, isDefault = false, parentId = null))

        assertNull(db.categoryDao().getAllCategoriesSync().find { it.id == 1L })
        assertNull(db.categoryDao().getAllCategoriesSync().find { it.id == 2L })
        assertNull(db.categoryDao().getAllCategoriesSync().find { it.id == 3L })

        assertEquals(Category.SYSTEM_OTHERS, db.transactionDao().getTransactionById(100, 1)?.categoryId)
        assertEquals(Category.SYSTEM_OTHERS, db.transactionDao().getTransactionById(101, 1)?.categoryId)
        assertEquals(Category.SYSTEM_OTHERS, db.templateDao().getTemplateById(200)?.categoryId)
    }
}

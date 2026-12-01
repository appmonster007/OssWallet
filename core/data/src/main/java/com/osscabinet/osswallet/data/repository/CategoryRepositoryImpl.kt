package com.osscabinet.ossWallet.data.repository

import androidx.room.withTransaction
import com.osscabinet.ossWallet.data.local.AppDatabase
import com.osscabinet.ossWallet.data.local.dao.CategoryDao
import com.osscabinet.ossWallet.data.local.dao.TemplateDao
import com.osscabinet.ossWallet.data.local.dao.TransactionDao
import com.osscabinet.ossWallet.data.mapper.toDomain
import com.osscabinet.ossWallet.data.mapper.toEntity
import com.osscabinet.ossWallet.domain.model.Category
import com.osscabinet.ossWallet.domain.repository.CategoryRepository
import com.osscabinet.ossWallet.domain.service.category.CategoryHierarchyCache
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Singleton
class CategoryRepositoryImpl @Inject constructor(
    private val categoryDao: CategoryDao,
    private val transactionDao: TransactionDao,
    private val templateDao: TemplateDao,
    private val database: AppDatabase
) : CategoryRepository {
    override val categories: Flow<List<Category>> =
        categoryDao.getAllCategories().map { list -> list.map { it.toDomain() } }

    override fun getAllCategories(profileId: Int): Flow<List<Category>> =
        categoryDao.getAllCategories(profileId).map { list -> list.map { it.toDomain() } }

    override suspend fun upsertCategory(category: Category) {
        if (Category.isSystemCategory(category.id)) return
        val toInsert = if (category.id == 0L) {
            // A genuinely new category, not an edit of an existing one (editing always
            // passes a real, already-assigned id). Assign an explicit id at or above the
            // user-category floor instead of trusting Room's bare autoincrement, so this
            // category's id can never fall inside the range reserved for defaults -- even
            // if a future release adds more default categories above today's highest id.
            val nextId = maxOf(categoryDao.getMaxCategoryId() ?: 0L, Category.USER_CATEGORY_ID_FLOOR - 1) + 1
            category.copy(id = nextId)
        } else {
            category
        }
        categoryDao.insertCategory(toInsert.toEntity())
    }

    override suspend fun deleteCategory(category: Category) {
        if (Category.isSystemCategory(category.id)) return
        database.withTransaction {
            val allCategories = categoryDao.getAllCategoriesSync().map { it.toDomain() }
            val toReassign = CategoryHierarchyCache.build(allCategories).expand(setOf(category.id)).toList()
            transactionDao.reassignCategory(toReassign, Category.SYSTEM_OTHERS)
            templateDao.reassignCategory(toReassign, Category.SYSTEM_OTHERS)
            // Deleting the category cascades to its (now-reassigned, transaction/template-free)
            // descendants via CategoryEntity's self-referencing FK.
            categoryDao.deleteCategory(category.toEntity())
        }
    }

    override suspend fun getAllCategoriesSync(): List<Category> =
        categoryDao.getAllCategoriesSync().map { it.toDomain() }
}

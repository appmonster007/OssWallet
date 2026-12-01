package com.osscabinet.ossWallet.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.osscabinet.ossWallet.domain.model.CategoryNature

@Entity(
    tableName = "categories",
    indices = [Index(value = ["name", "profileId"]), Index(value = ["parentId"])],
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["parentId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val name: String,
    val iconName: String,
    val colorHex: Int,
    val isDefault: Boolean = false,
    val parentId: Long? = null,
    val nature: CategoryNature = CategoryNature.WANT,
    @ColumnInfo(defaultValue = "1")
    val profileId: Int = 1
)

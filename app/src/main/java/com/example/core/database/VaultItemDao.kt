package com.example.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface VaultItemDao {
    @Query("SELECT * FROM vault_items WHERE deleted_at IS NULL ORDER BY is_favorite DESC, updated_at DESC")
    fun observeAll(): Flow<List<VaultItemEntity>>

    @Query("SELECT * FROM vault_items WHERE deleted_at IS NOT NULL ORDER BY deleted_at DESC")
    fun observeDeleted(): Flow<List<VaultItemEntity>>

    @Query("SELECT * FROM vault_items WHERE deleted_at IS NULL ORDER BY is_favorite DESC, updated_at DESC")
    suspend fun getAllOnce(): List<VaultItemEntity>

    @Query("SELECT * FROM vault_items WHERE deleted_at IS NULL AND category = :category ORDER BY is_favorite DESC, updated_at DESC")
    suspend fun getByCategoryOnce(category: String): List<VaultItemEntity>

    @Query("SELECT * FROM vault_items WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): VaultItemEntity?

    @Query("SELECT COUNT(*) FROM vault_items")
    suspend fun countAll(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: VaultItemEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<VaultItemEntity>)

    @Query("UPDATE vault_items SET is_favorite = :isFavorite, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateFavorite(id: String, isFavorite: Boolean, updatedAt: Long)

    @Query("UPDATE vault_items SET folder_name = :folderName, updated_at = :updatedAt WHERE id IN (:ids)")
    suspend fun updateFolderByIds(ids: List<String>, folderName: String, updatedAt: Long)

    @Query("UPDATE vault_items SET folder_name = :newName, updated_at = :updatedAt WHERE LOWER(folder_name) = LOWER(:oldName)")
    suspend fun renameFolder(oldName: String, newName: String, updatedAt: Long): Int

    @Query("UPDATE vault_items SET account_status = :status, updated_at = :updatedAt WHERE id IN (:ids)")
    suspend fun updateStatusByIds(ids: List<String>, status: String, updatedAt: Long)

    @Query("UPDATE vault_items SET linked_parent_id = :parentId, updated_at = :updatedAt WHERE id IN (:ids)")
    suspend fun updateLinkedParentByIds(ids: List<String>, parentId: String?, updatedAt: Long)

    @Query("UPDATE vault_items SET linked_parent_id = NULL, updated_at = :updatedAt WHERE linked_parent_id IN (:parentIds)")
    suspend fun clearLinkedParentReferences(parentIds: List<String>, updatedAt: Long)

    @Query("UPDATE vault_items SET deleted_at = :deletedAt WHERE id = :id")
    suspend fun softDeleteById(id: String, deletedAt: Long)

    @Query("UPDATE vault_items SET deleted_at = :deletedAt WHERE id IN (:ids)")
    suspend fun softDeleteByIds(ids: List<String>, deletedAt: Long)

    @Query("UPDATE vault_items SET deleted_at = NULL, updated_at = :updatedAt WHERE id = :id")
    suspend fun restoreById(id: String, updatedAt: Long)

    @Query("UPDATE vault_items SET deleted_at = NULL, updated_at = :updatedAt WHERE id IN (:ids)")
    suspend fun restoreByIds(ids: List<String>, updatedAt: Long)

    @Query("DELETE FROM vault_items WHERE deleted_at IS NOT NULL")
    suspend fun emptyTrash()

    @Query("DELETE FROM vault_items WHERE deleted_at IS NOT NULL AND deleted_at < :cutoffMillis")
    suspend fun purgeDeletedBefore(cutoffMillis: Long): Int

    @Query("DELETE FROM vault_items WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM vault_items WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM vault_items")
    suspend fun deleteAll()
}

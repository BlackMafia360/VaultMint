package com.example.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "vault_items")
data class VaultItemEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "category") val category: String,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "subtitle_index") val subtitleIndex: String,
    @ColumnInfo(name = "is_favorite") val isFavorite: Boolean,
    @ColumnInfo(name = "encrypted_payload", typeAffinity = ColumnInfo.BLOB) val encryptedPayload: ByteArray,
    @ColumnInfo(name = "payload_nonce", typeAffinity = ColumnInfo.BLOB) val payloadNonce: ByteArray,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "deleted_at") val deletedAt: Long? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VaultItemEntity) return false
        return id == other.id &&
            category == other.category &&
            title == other.title &&
            subtitleIndex == other.subtitleIndex &&
            isFavorite == other.isFavorite &&
            encryptedPayload.contentEquals(other.encryptedPayload) &&
            payloadNonce.contentEquals(other.payloadNonce) &&
            createdAt == other.createdAt &&
            updatedAt == other.updatedAt &&
            deletedAt == other.deletedAt
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + category.hashCode()
        result = 31 * result + title.hashCode()
        result = 31 * result + subtitleIndex.hashCode()
        result = 31 * result + isFavorite.hashCode()
        result = 31 * result + encryptedPayload.contentHashCode()
        result = 31 * result + payloadNonce.contentHashCode()
        result = 31 * result + createdAt.hashCode()
        result = 31 * result + updatedAt.hashCode()
        result = 31 * result + (deletedAt?.hashCode() ?: 0)
        return result
    }
}

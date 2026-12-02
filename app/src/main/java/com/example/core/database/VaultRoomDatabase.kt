package com.example.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [VaultItemEntity::class],
    version = 1,
    exportSchema = false
)
abstract class VaultRoomDatabase : RoomDatabase() {
    abstract fun vaultItemDao(): VaultItemDao

    companion object {
        const val DATABASE_NAME = "vaultmint_encrypted.db"

        @Volatile
        private var sqlCipherLoaded = false

        fun ensureSqlCipherLoaded() {
            if (!sqlCipherLoaded) {
                synchronized(this) {
                    if (!sqlCipherLoaded) {
                        System.loadLibrary("sqlcipher")
                        sqlCipherLoaded = true
                    }
                }
            }
        }

        fun openEncrypted(
            context: Context,
            passphraseBytes: ByteArray,
            customFactory: SupportSQLiteOpenHelper.Factory? = null
        ): VaultRoomDatabase {
            val factory = customFactory ?: run {
                ensureSqlCipherLoaded()
                SupportOpenHelperFactory(passphraseBytes)
            }
            return Room.databaseBuilder(
                context.applicationContext,
                VaultRoomDatabase::class.java,
                DATABASE_NAME
            )
                .openHelperFactory(factory)
                .build()
        }
    }
}

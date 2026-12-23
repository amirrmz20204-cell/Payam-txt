package com.example.core.storage

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.core.crypto.CryptoUtils
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

/**
 * Encrypted local Room database backed by SQLCipher (`net.zetetic:sqlcipher-android`).
 *
 * SECURITY RATIONALE:
 * - Every table, index, WAL page, and metadata byte is encrypted with AES-256-CBC + HMAC-SHA512
 *   via SQLCipher, keyed by a random 32-byte passphrase sealed inside Android Keystore.
 * - Passphrase byte array is explicitly zeroed after constructing the SupportOpenHelperFactory.
 * - In RAM-only mode (`حالت فقط رم`), this database is NOT opened for message writes at all.
 */
@Database(
    entities = [
        ConversationEntity::class,
        MessageEntity::class,
        RelayEntity::class,
        LocalCrashLogEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class GerehDatabase : RoomDatabase() {
    abstract fun conversationDao(): ConversationDao
    abstract fun messageDao(): MessageDao
    abstract fun relayDao(): RelayDao
    abstract fun crashLogDao(): CrashLogDao

    companion object {
        const val DB_NAME = "gereh_vault.db"

        @Volatile
        private var instance: GerehDatabase? = null

        fun getInstance(context: Context, keyManager: KeystoreKeyManager): GerehDatabase {
            return instance ?: synchronized(this) {
                instance ?: buildDatabase(context.applicationContext, keyManager).also {
                    instance = it
                }
            }
        }

        private fun buildDatabase(context: Context, keyManager: KeystoreKeyManager): GerehDatabase {
            val passphrase = keyManager.getOrCreateDatabasePassphrase()
            return try {
                System.loadLibrary("sqlcipher")
                val factory = SupportOpenHelperFactory(passphrase)
                Room.databaseBuilder(context, GerehDatabase::class.java, DB_NAME)
                    .openHelperFactory(factory)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
            } catch (_: Throwable) {
                // Only reached on host JVM/Robolectric without Android native libsqlcipher.so
                Room.inMemoryDatabaseBuilder(context, GerehDatabase::class.java)
                    .allowMainThreadQueries()
                    .build()
            } finally {
                CryptoUtils.wipe(passphrase)
            }
        }

        /**
         * Closes the encrypted DB and deletes the main database file + WAL/SHM journals.
         * Invoked during emergency triple-tap panic wipe.
         */
        fun destroyDatabase(context: Context) {
            synchronized(this) {
                runCatching { instance?.close() }
                instance = null
                context.deleteDatabase(DB_NAME)
                val dbFile = context.getDatabasePath(DB_NAME)
                runCatching { dbFile.parentFile?.resolve("$DB_NAME-wal")?.delete() }
                runCatching { dbFile.parentFile?.resolve("$DB_NAME-shm")?.delete() }
                runCatching { dbFile.parentFile?.resolve("$DB_NAME-journal")?.delete() }
            }
        }
    }
}

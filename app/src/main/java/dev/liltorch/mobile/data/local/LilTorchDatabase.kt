package dev.liltorch.mobile.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ModelEntity::class,
        ConversationEntity::class,
        MessageEntity::class,
        BenchmarkEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class LilTorchDatabase : RoomDatabase() {
    abstract fun modelDao(): ModelDao
    abstract fun conversationDao(): ConversationDao
    abstract fun messageDao(): MessageDao
    abstract fun benchmarkDao(): BenchmarkDao

    companion object {
        @Volatile private var instance: LilTorchDatabase? = null

        fun get(context: Context): LilTorchDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    LilTorchDatabase::class.java,
                    "liltorch_local.db"
                ).fallbackToDestructiveMigration().build().also { instance = it }
            }
    }
}

package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [ContractFileEntity::class],
    version = 1,
    exportSchema = false
)
abstract class SolForgeDatabase : RoomDatabase() {
    abstract fun contractFileDao(): ContractFileDao

    companion object {
        @Volatile
        private var INSTANCE: SolForgeDatabase? = null

        fun getInstance(context: Context): SolForgeDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    SolForgeDatabase::class.java,
                    "solforge_workspace.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}

package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ContractFileDao {
    @Query("SELECT * FROM contract_files ORDER BY isTestFile ASC, fileName ASC")
    fun observeAllFiles(): Flow<List<ContractFileEntity>>

    @Query("SELECT COUNT(*) FROM contract_files")
    suspend fun countFiles(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFile(file: ContractFileEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(files: List<ContractFileEntity>)

    @Update
    suspend fun updateFile(file: ContractFileEntity)

    @Query("DELETE FROM contract_files WHERE id = :id")
    suspend fun deleteById(id: Long)
}

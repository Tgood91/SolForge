package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "contract_files")
data class ContractFileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val fileName: String,
    val sourceCode: String,
    val isTestFile: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis()
)

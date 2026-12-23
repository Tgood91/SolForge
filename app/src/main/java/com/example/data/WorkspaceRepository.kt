package com.example.data

import kotlinx.coroutines.flow.Flow

class WorkspaceRepository(private val dao: ContractFileDao) {
    val files: Flow<List<ContractFileEntity>> = dao.observeAllFiles()

    suspend fun ensureSeeded() {
        if (dao.countFiles() == 0) {
            dao.insertAll(DefaultContracts.starterFiles)
        }
    }

    suspend fun createFile(fileName: String, sourceCode: String, isTestFile: Boolean): Long {
        val cleanName = if (fileName.endsWith(".sol")) fileName else "$fileName.sol"
        return dao.insertFile(
            ContractFileEntity(
                fileName = cleanName,
                sourceCode = sourceCode,
                isTestFile = isTestFile
            )
        )
    }

    suspend fun saveFile(file: ContractFileEntity) {
        dao.updateFile(file.copy(updatedAt = System.currentTimeMillis()))
    }

    suspend fun deleteFile(id: Long) {
        dao.deleteById(id)
    }
}

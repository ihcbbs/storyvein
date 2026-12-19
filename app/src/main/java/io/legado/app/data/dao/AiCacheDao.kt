package io.legado.app.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import io.legado.app.data.entities.AiCache

@Dao
interface AiCacheDao {

    @Query("SELECT * FROM ai_cache WHERE cacheKey = :cacheKey LIMIT 1")
    suspend fun getByKey(cacheKey: String): AiCache?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: AiCache)

    @Query("DELETE FROM ai_cache WHERE cacheKey = :cacheKey")
    suspend fun deleteByKey(cacheKey: String)

    @Query("DELETE FROM ai_cache")
    suspend fun clear()

    @Query("SELECT COUNT(*) FROM ai_cache")
    suspend fun count(): Int
}

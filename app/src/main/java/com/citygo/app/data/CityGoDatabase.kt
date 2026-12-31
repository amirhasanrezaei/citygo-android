package com.citygo.app.data

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase

@Entity(primaryKeys = ["accountKey", "query"])
data class SearchEntry(val accountKey: String, val query: String, val searchedAt: Long)

@Dao
interface HistoryDao {
    @Query("SELECT * FROM SearchEntry WHERE accountKey = :accountKey ORDER BY searchedAt DESC, query ASC")
    fun history(accountKey: String): PagingSource<Int, SearchEntry>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(entry: SearchEntry)
}

@Database(entities = [SearchEntry::class], version = 1, exportSchema = true)
abstract class CityGoDatabase : RoomDatabase() {
    abstract fun history(): HistoryDao
}

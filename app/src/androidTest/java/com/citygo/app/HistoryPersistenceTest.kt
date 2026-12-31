package com.citygo.app

import androidx.paging.PagingSource
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.citygo.app.data.CityGoDatabase
import com.citygo.app.data.HistoryDao
import com.citygo.app.data.SearchEntry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class HistoryPersistenceTest {
    @Test fun historySurvivesReopeningRoomAndIsScopedToAccountAndServer() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "qa-history-${UUID.randomUUID()}.db"
        fun open() = Room.databaseBuilder(context, CityGoDatabase::class.java, name).build()
        try {
            val original = open()
            try {
                val dao = original.history()
                dao.save(SearchEntry("serverA|customer1", "kebab", 1))
                dao.save(SearchEntry("serverA|customer2", "pizza", 2))
                dao.save(SearchEntry("serverB|customer1", "rice", 3))
                dao.save(SearchEntry("serverA|customer1", "soup", 4))
                dao.save(SearchEntry("serverA|customer1", "kebab", 5))
            } finally {
                original.close()
            }
            val reopened = open()
            try {
                assertEquals(listOf("kebab", "soup"), reopened.history().queries("serverA|customer1"))
                assertEquals(listOf("pizza"), reopened.history().queries("serverA|customer2"))
                assertEquals(listOf("rice"), reopened.history().queries("serverB|customer1"))
                assertEquals(emptyList<String>(), reopened.history().queries("serverA|customer3"))
            } finally {
                reopened.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
        Unit
    }

    private suspend fun HistoryDao.queries(accountKey: String): List<String> {
        val result = history(accountKey).load(PagingSource.LoadParams.Refresh(null, 10, false))
        check(result is PagingSource.LoadResult.Page) { "History did not load: $result" }
        return result.data.map(SearchEntry::query)
    }
}

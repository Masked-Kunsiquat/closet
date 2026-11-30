package com.closet.core.data.repository

import com.closet.core.data.TestDatabase
import com.closet.core.data.model.ClothingItemEntity
import com.closet.core.data.time.FixedAppClock
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlin.test.Test

/** Throwaway reproduction for #140 (never committed): insert, then close the database at once. */
class TmpCloseRaceRepro {
    @Test
    fun `insert then close repeatedly`() {
        val random = java.util.Random(1)
        repeat(1000) { round ->
            val testDb = TestDatabase()
            val repo = ClothingRepository(testDb.db, testDb.db.clothingDao(), FixedAppClock(Instant.parse("2026-01-15T07:30:00Z"), TimeZone.UTC))
            runBlocking {
                repeat(5) {
                    repo.insertItemWithAttributes(ClothingItemEntity(name = "Item $round $it"), emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
                }
            }
            val micros = random.nextInt(3000)
            Thread.sleep(micros / 1000L, (micros % 1000) * 1000)
            testDb.close()
        }
    }
}

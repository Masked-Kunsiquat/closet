package com.closet.core.data.repository

import com.closet.core.data.TestDatabase
import com.closet.core.data.model.ClothingItemEntity
import com.closet.core.data.time.FixedAppClock
import com.closet.core.data.util.DataResult
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertNotNull

/**
 * #140: the semantic description is written before a save returns. No vectorize work may outlive
 * the call, because a write still running when the database closes corrupts the bundled SQLite
 * heap (seen on CI as `free(): chunks in smallbin corrupted` and as SIGSEGVs in its write path).
 */
class ClothingRepositoryVectorizeTest {
    private lateinit var testDb: TestDatabase
    private lateinit var repo: ClothingRepository

    @BeforeTest fun setUp() {
        testDb = TestDatabase()
        repo = ClothingRepository(
            testDb.db,
            testDb.db.clothingDao(),
            FixedAppClock(Instant.parse("2026-01-15T07:30:00Z"), TimeZone.UTC),
        )
    }

    @AfterTest fun tearDown() { testDb.close() }

    private suspend fun description(id: Long): String? =
        assertIs<DataResult.Success<ClothingItemEntity>>(repo.getItemEntityById(id)).data.semanticDescription

    @Test
    fun `inserting with attributes writes the description before returning`() = runBlocking {
        repeat(20) { i ->
            val id = assertIs<DataResult.Success<Long>>(
                repo.insertItemWithAttributes(ClothingItemEntity(name = "Shirt $i"), emptyList(), emptyList(), emptyList(), emptyList(), emptyList()),
            ).data
            assertNotNull(description(id), "insert $i")
        }
    }

    @Test
    fun `inserting with colours writes the description before returning`() = runBlocking {
        repeat(20) { i ->
            val id = assertIs<DataResult.Success<Long>>(repo.insertItemWithColors(ClothingItemEntity(name = "Tee $i"), emptyList())).data
            assertNotNull(description(id), "insert $i")
        }
    }

    @Test
    fun `updating with attributes rewrites the description before returning`() = runBlocking {
        repeat(20) { i ->
            val id = assertIs<DataResult.Success<Long>>(repo.insertItem(ClothingItemEntity(name = "Coat $i"))).data
            val item = assertIs<DataResult.Success<ClothingItemEntity>>(repo.getItemEntityById(id)).data
            assertIs<DataResult.Success<Int>>(
                repo.updateItemWithAttributes(item.copy(name = "Wool coat $i"), null, emptyList(), emptyList(), emptyList(), emptyList()),
            )
            assertNotNull(description(id), "update $i")
        }
    }

    @Test
    fun `updating with colours rewrites the description before returning`() = runBlocking {
        repeat(20) { i ->
            val id = assertIs<DataResult.Success<Long>>(repo.insertItem(ClothingItemEntity(name = "Jeans $i"))).data
            val item = assertIs<DataResult.Success<ClothingItemEntity>>(repo.getItemEntityById(id)).data
            assertIs<DataResult.Success<Int>>(repo.updateItemWithColors(item.copy(name = "Dark jeans $i"), emptyList()))
            assertNotNull(description(id), "update $i")
        }
    }
}

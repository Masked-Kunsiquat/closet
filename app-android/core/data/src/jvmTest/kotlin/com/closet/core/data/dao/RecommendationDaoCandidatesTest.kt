package com.closet.core.data.dao

import com.closet.core.data.TestDatabase
import com.closet.core.data.model.ClothingItemEntity
import com.closet.core.data.model.ClothingStatus
import com.closet.core.data.model.WashStatus
import com.closet.core.data.repository.ClothingRepository
import com.closet.core.data.time.FixedAppClock
import com.closet.core.data.util.DataResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Instant

/** The candidate query returns every Active item; wash, occasion and season ride along for the engine (#147). */
class RecommendationDaoCandidatesTest {
    private lateinit var testDb: TestDatabase
    private lateinit var repo: ClothingRepository
    private lateinit var dao: RecommendationDao

    @BeforeTest fun setUp() {
        testDb = TestDatabase()
        dao = testDb.db.recommendationDao()
        repo = ClothingRepository(
            testDb.db,
            testDb.db.clothingDao(),
            FixedAppClock(Instant.parse("2026-01-15T07:30:00Z"), TimeZone.UTC),
        )
    }

    @AfterTest fun tearDown() { testDb.close() }

    private fun seasonId(name: String): Long = runBlocking {
        testDb.db.lookupDao().getSeasons().first().first { it.name == name }.id
    }

    private fun occasionId(name: String): Long = runBlocking {
        testDb.db.lookupDao().getOccasions().first().first { it.name == name }.id
    }

    private fun insert(
        item: ClothingItemEntity,
        seasonIds: List<Long> = emptyList(),
        occasionIds: List<Long> = emptyList(),
    ): Long = runBlocking {
        assertIs<DataResult.Success<Long>>(
            repo.insertItemWithAttributes(
                item,
                colors = emptyList(), seasonIds = seasonIds, occasionIds = occasionIds,
                materialIds = emptyList(), patternIds = emptyList(),
            )
        ).data
    }

    @Test
    fun `candidates include dirty items with their wash status`() = runBlocking {
        val clean = insert(ClothingItemEntity(name = "Clean tee"))
        val dirty = insert(ClothingItemEntity(name = "Dirty tee", washStatus = WashStatus.Dirty))

        val byId = dao.getCandidates().associateBy { it.id }
        assertEquals("Clean", byId.getValue(clean).washStatus)
        assertEquals("Dirty", byId.getValue(dirty).washStatus)
    }

    @Test
    fun `candidates include items with no season tags`() = runBlocking {
        val untagged = insert(ClothingItemEntity(name = "Untagged"))
        val summerOnly = insert(ClothingItemEntity(name = "Summer"), seasonIds = listOf(seasonId("Summer")))

        assertEquals(setOf(untagged, summerOnly), dao.getCandidates().map { it.id }.toSet())
    }

    @Test
    fun `candidates exclude inactive items`() = runBlocking {
        val active = insert(ClothingItemEntity(name = "Active"))
        insert(ClothingItemEntity(name = "Sold", status = ClothingStatus.Sold))

        assertEquals(listOf(active), dao.getCandidates().map { it.id })
    }

    @Test
    fun `occasion names carry their occasion id`() = runBlocking {
        val work = occasionId("Work/Business")
        val id = insert(ClothingItemEntity(name = "Shirt"), occasionIds = listOf(work))

        val row = dao.getItemOccasionNames(listOf(id)).single()
        assertEquals(work, row.occasionId)
        assertEquals("Work/Business", row.occasionName)
    }

    @Test
    fun `season names are returned per item`() = runBlocking {
        val a = insert(ClothingItemEntity(name = "A"), seasonIds = listOf(seasonId("Summer"), seasonId("Spring")))
        val b = insert(ClothingItemEntity(name = "B"))

        val rows = dao.getItemSeasonNames(listOf(a, b))
        assertEquals(setOf(a to "Summer", a to "Spring"), rows.map { it.clothingItemId to it.seasonName }.toSet())
    }

    @Test
    fun `occasion name resolves a seeded id and is null for an unknown one`() = runBlocking {
        assertEquals("Work/Business", dao.getOccasionName(occasionId("Work/Business")))
        assertNull(dao.getOccasionName(-1L))
    }
}

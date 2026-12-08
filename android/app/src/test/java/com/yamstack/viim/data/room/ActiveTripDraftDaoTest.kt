package com.yamstack.viim.data.room

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ActiveTripDraftDaoTest {
    private lateinit var db: ViimDatabase
    @Before fun setup() { db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), ViimDatabase::class.java).allowMainThreadQueries().build() }
    @After fun close() { db.close() }
    @Test fun draftsAndSamplesRoundTripWithEvidence() {
        val dao = db.activeTripDraftDao()
        val draft = ActiveTripDraftEntity("draft", 1, 2, 2, 100.0, 1, "voiture", 1, "candidate")
        val sample = ActiveTripSampleEntity("point", "draft", 1, 2, 12.3, -1.5, 50.0, 5.0, 1.0, 300.0, 3.0, 2)
        dao.saveDraft(draft)
        dao.addSample(sample)
        assertEquals(listOf(draft), dao.drafts())
        assertEquals(listOf(sample), dao.samples("draft"))
        dao.deleteDraft("draft")
        assertTrue(dao.drafts().isEmpty())
        assertEquals(listOf(sample), dao.samples("draft"))
    }
}

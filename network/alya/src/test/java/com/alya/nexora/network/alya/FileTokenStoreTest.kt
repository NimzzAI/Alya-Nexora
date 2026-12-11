package com.alya.nexora.network.alya

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileTokenStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun roundTripsAndClears() {
        val file = File(folder.root, "accounts/1/session.json")
        val store = FileTokenStore(file)
        assertNull(store.load())
        store.save(StoredSession("acc", "ref", "1000009"))
        assertEquals(StoredSession("acc", "ref", "1000009"), FileTokenStore(file).load())
        store.save(StoredSession("acc2", "ref2", "1000009"))
        assertEquals("acc2", store.load()?.accessToken)
        store.clear()
        assertNull(store.load())
        assertFalse(file.exists())
    }

    @Test
    fun corruptFileReadsAsSignedOut() {
        val file = File(folder.root, "session.json")
        file.writeText("not json")
        assertNull(FileTokenStore(file).load())
    }

    @Test
    fun promoteMovesTheSessionFile() {
        val from = File(folder.root, "pending/session.json")
        val to = File(folder.root, "accounts/7/session.json")
        FileTokenStore(from).save(StoredSession("a", "r", "7"))
        AlyaSessions.promote(from, to)
        assertFalse(from.exists())
        assertEquals("7", FileTokenStore(to).load()?.userId)
    }
}

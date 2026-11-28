package com.iquintero.kavern.data.repository

import com.iquintero.kavern.core.network.KavitaApis
import com.iquintero.kavern.core.network.ServerReachability
import com.iquintero.kavern.core.storage.KavitaConfig
import com.iquintero.kavern.data.api.dto.ReaderProgressDto
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeRepositoryTest {
    private val servers = mutableListOf<LocalHttpServer>()

    @After
    fun cleanUp() = servers.forEach { it.close() }

    private fun server(answer: (Seen) -> Pair<Int, String>) = LocalHttpServer(answer).also { servers += it }

    private fun repository(url: String) = VolumeRepository(flowOf(KavitaConfig(url, "KEY", "KEY", 1)), KavitaApis(ServerReachability()))

    @Test
    fun `a volume is asked for by its id and returned`() {
        val kavita = server { 200 to """{"id":12,"name":"1","title":"Volume one"}""" }
        val volume = runBlocking { repository(kavita.url).volume(12) }
        assertEquals("Volume one", volume?.title)
        assertEquals("volumeId=12", kavita.seen.single().query)
    }

    @Test
    fun `a volume the server will not give is nothing`() {
        val kavita = server { 404 to "" }
        assertNull(runBlocking { repository(kavita.url).volume(12) })
    }

    @Test
    fun `the contents of a book are returned with their children`() {
        val kavita = server { 200 to """[{"title":"One","part":null,"page":0,"children":[{"title":"A","part":null,"page":1,"children":null}]}]""" }
        val contents = runBlocking { repository(kavita.url).bookContents(5) }
        assertEquals("/api/Book/5/chapters", kavita.seen.single().path)
        assertEquals(
            "A",
            contents
                ?.single()
                ?.children
                ?.single()
                ?.title,
        )
    }

    @Test
    fun `a book with no contents the server will not give is nothing, an empty one is empty`() {
        assertNull(runBlocking { repository(server { 500 to "" }.url).bookContents(5) })
        assertEquals(emptyList<Any>(), runBlocking { repository(server { 200 to "[]" }.url).bookContents(5) })
    }

    @Test
    fun `how far a chapter has been read is sent as it is`() {
        val kavita = server { 200 to "" }
        val progress = ReaderProgressDto(volumeId = 2, chapterId = 5, pageNum = 14, seriesId = 4, libraryId = 1)
        assertEquals(ChangeResult.Done, runBlocking { repository(kavita.url).setProgress(progress) })
        val request = kavita.seen.single()
        assertEquals("/api/reader/progress", request.path)
        assertTrue(request.body, "\"chapterId\":5" in request.body && "\"pageNum\":14" in request.body && "\"seriesId\":4" in request.body)
    }

    @Test
    fun `a volume is marked read or unread`() {
        val kavita = server { 200 to "" }
        runBlocking {
            repository(kavita.url).markVolumeRead(seriesId = 4, volumeId = 12, read = true)
            repository(kavita.url).markVolumeRead(seriesId = 4, volumeId = 12, read = false)
        }
        assertEquals(listOf("/api/reader/mark-volume-read", "/api/reader/mark-volume-unread"), kavita.seen.map { it.path })
        assertTrue(kavita.seen.all { "\"seriesId\":4" in it.body && "\"volumeId\":12" in it.body })
    }

    @Test
    fun `a change the server turns down says so`() {
        val kavita = server { 500 to "" }
        assertTrue(runBlocking { repository(kavita.url).setProgress(ReaderProgressDto(chapterId = 5)) } is ChangeResult.Rejected)
    }
}

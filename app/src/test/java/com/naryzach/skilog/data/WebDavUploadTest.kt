package com.naryzach.skilog.data

import com.naryzach.skilog.data.backup.BackupException
import com.naryzach.skilog.data.backup.BackupNames
import com.naryzach.skilog.data.backup.WebDavBackupDestination
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File

/** What is on the server while an upload is running, and after one that broke off. */
class WebDavUploadTest {
    private lateinit var server: MockWebServer
    private val name = "skilog-backup-20261012-081500.zip"

    @Before fun start() { server = MockWebServer().also { it.start() } }
    @After fun stop() { server.shutdown() }

    private fun dest() = WebDavBackupDestination(server.url("/dav").toString(), "me", "pw", "SkiLog")
    private fun backupFile(size: Int = 1000) = File.createTempFile("backup", ".zip").apply { writeBytes(ByteArray(size) { it.toByte() }); deleteOnExit() }

    @Test fun aBackupGetsItsNameWhenAllOfItHasArrived() = runBlocking {
        for (code in listOf(405, 201, 201)) server.enqueue(MockResponse().setResponseCode(code)) // MKCOL: already there, PUT, MOVE
        dest().upload(name, backupFile())
        assertEquals(3, server.requestCount)
        assertEquals("MKCOL", server.takeRequest().method)
        val put = server.takeRequest(); val move = server.takeRequest()
        assertEquals("PUT", put.method); assertEquals("/dav/SkiLog/.$name.tmp", put.path)
        assertEquals(1000L, put.bodySize)
        assertEquals("MOVE", move.method); assertEquals(put.path, move.path)
        assertEquals(server.url("/dav/SkiLog/$name").toString(), move.getHeader("Destination"))
        assertTrue(move.getHeader("Authorization")!!.startsWith("Basic "))
    }

    @Test fun anUploadThatBreaksOffNeverGetsTheNameOfABackup() {
        server.dispatcher = object : Dispatcher() {
            override fun peek() = MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_DURING_REQUEST_BODY) // the connection goes halfway through a file
            override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(201)
        }
        try {
            runBlocking { dest().upload(name, backupFile(3_000_000)) }
            fail()
        } catch (e: BackupException) {
            assertEquals(BackupException.Kind.NETWORK, e.kind)
        }
        val seen = List(server.requestCount) { server.takeRequest() }
        assertTrue(seen.any { it.method == "PUT" && it.bodySize < 3_000_000 })
        assertTrue(seen.filter { it.method == "PUT" }.all { it.path!!.endsWith("/.$name.tmp") })
        assertFalse(seen.any { it.method == "MOVE" })
    }

    @Test fun anUploadEndsAtOnceWhenItsJobIsStopped() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) =
                if (request.method == "PUT") MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE) else MockResponse().setResponseCode(405)
        }
        val job = launch(Dispatchers.Default) { dest().upload(name, backupFile()) }
        withTimeout(10_000) { while (server.requestCount < 2) delay(10) } // MKCOL and PUT: the file is there, and the server says nothing
        withTimeout(5_000) { job.cancelAndJoin() }
        assertEquals(2, server.requestCount)
    }

    @Test fun aServerThatCannotRenameGetsTheFileUnderItsOwnName() = runBlocking {
        for (code in listOf(405, 201, 502, 204, 201)) server.enqueue(MockResponse().setResponseCode(code)) // MKCOL, PUT, MOVE, DELETE, PUT
        dest().upload(name, backupFile())
        val seen = List(server.requestCount) { server.takeRequest() }
        assertEquals(listOf("MKCOL", "PUT", "MOVE", "DELETE", "PUT"), seen.map { it.method })
        assertEquals(seen[1].path, seen[3].path)
        assertEquals("/dav/SkiLog/$name", seen[4].path)
        assertEquals(1000L, seen[4].bodySize)
    }

    @Test fun aServerThatRefusesTheTemporaryNameGetsTheFileUnderItsOwnName() = runBlocking {
        for (code in listOf(405, 400, 404, 201)) server.enqueue(MockResponse().setResponseCode(code)) // MKCOL, PUT, DELETE, PUT
        dest().upload(name, backupFile())
        val seen = List(server.requestCount) { server.takeRequest() }
        assertEquals(listOf("MKCOL", "PUT", "DELETE", "PUT"), seen.map { it.method })
        assertEquals("/dav/SkiLog/$name", seen[3].path)
        assertEquals(1000L, seen[3].bodySize)
    }

    @Test fun aServerThatIsFullNeverSeesTheNameOfABackup() {
        for (code in listOf(405, 507)) server.enqueue(MockResponse().setResponseCode(code)) // MKCOL, PUT
        try {
            runBlocking { dest().upload(name, backupFile()) }
            fail()
        } catch (e: BackupException) {
            assertEquals("The server is out of storage space.", e.message)
        }
        assertEquals(2, server.requestCount)
    }

    @Test fun whatABrokenUploadLeftBehindIsNotListedAndGetsClearedAway() = runBlocking {
        val unfinished = ".skilog-backup-20261014-070000.zip.tmp"
        val listing = "<d:multistatus xmlns:d=\"DAV:\"><d:response><d:href>/dav/SkiLog/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response>" +
            listOf(name, unfinished, "notes.txt", ".journal-backup-20261014-070000.zip.tmp").joinToString("") {
                "<d:response><d:href>/dav/SkiLog/$it</d:href><d:propstat><d:prop><d:getcontentlength>5</d:getcontentlength><d:resourcetype/></d:prop></d:propstat></d:response>"
            } + "</d:multistatus>"
        repeat(2) { server.enqueue(MockResponse().setResponseCode(207).setBody(listing)) }
        server.enqueue(MockResponse().setResponseCode(204)) // DELETE
        assertEquals(listOf(name), dest().list().map { it.name })
        dest().removeUnfinished()
        assertEquals(3, server.requestCount)
        repeat(2) { assertEquals("PROPFIND", server.takeRequest().method) }
        val gone = server.takeRequest()
        assertEquals("DELETE", gone.method); assertEquals("/dav/SkiLog/$unfinished", gone.path)
    }

    @Test fun unfinishedNamesAreNotBackups() {
        assertTrue(BackupNames.isBackup(name)); assertFalse(BackupNames.isUnfinished(name))
        val unfinished = BackupNames.unfinished(name)
        assertTrue(BackupNames.isUnfinished(unfinished)); assertFalse(BackupNames.isBackup(unfinished))
        assertFalse(unfinished.endsWith("part")) // Nextcloud refuses .part and .filepart
    }
}

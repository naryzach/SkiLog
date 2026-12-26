package com.naryzach.skilog.data.backup

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.w3c.dom.Element
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import javax.xml.parsers.DocumentBuilderFactory

/**
 * WebDAV backups: works with Synology (WebDAV Server package), QNAP, TrueNAS, Unraid, OpenMediaVault,
 * Nextcloud / ownCloud (`https://host/remote.php/dav/files/USER/`), and any other WebDAV share.
 */
class WebDavBackupDestination(
    baseUrl: String,
    private val user: String,
    private val password: String,
    private val folder: String,
    trustedCertSha256: String = "",
    client: OkHttpClient? = null,
) : BackupDestination {

    private val base: HttpUrl = normalize(baseUrl)
    override val description: String get() = base.host + (if (folderSegments().isEmpty()) "" else "/" + folderSegments().joinToString("/"))

    private val http: OkHttpClient = client ?: OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .apply { PinnedTls.apply(this, trustedCertSha256) }
        .build()

    private fun folderSegments() = folder.split('/').map { it.trim() }.filter { it.isNotEmpty() && it != "." && it != ".." }

    /** [base] + extra path segments; [directory] adds the trailing slash WebDAV collections want. */
    private fun urlFor(segments: List<String>, directory: Boolean): HttpUrl =
        base.newBuilder().apply {
            segments.forEach { addPathSegment(it) }
            if (directory) addPathSegment("")
        }.build()

    private fun folderUrl() = urlFor(folderSegments(), directory = true)
    private fun fileUrl(name: String) = urlFor(folderSegments() + name, directory = false)

    private fun request(url: HttpUrl, method: String, body: RequestBody? = null, depth: String? = null, moveTo: HttpUrl? = null): Request =
        Request.Builder().url(url)
            .header("Authorization", Credentials.basic(user, password, Charsets.UTF_8))
            .apply { depth?.let { header("Depth", it) } }
            .apply { moveTo?.let { header("Destination", it.toString()); header("Overwrite", "T") } }
            .method(method, body)
            .build()

    /** Talks to the server, and hangs up at once when the job or the page that asked for it has ended. */
    private suspend fun <T> call(block: () -> T): T = coroutineScope {
        val hangUp = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { http.dispatcher.cancelAll() } }
        try {
            withContext(Dispatchers.IO) { translateErrors(block) }
        } catch (e: BackupException) {
            ensureActive() // what fails because of hanging up is not an error
            throw e
        } finally {
            hangUp.cancel()
        }
    }

    /** Turns network and certificate problems into messages a person can act on. */
    private fun <T> translateErrors(block: () -> T): T =
        try {
            block()
        } catch (e: BackupException) {
            throw e
        } catch (e: UnknownHostException) {
            throw BackupException("Can't find the server \"${base.host}\". Check the address and that you're on the right network.", BackupException.Kind.NETWORK, e)
        } catch (e: ConnectException) {
            throw BackupException("Couldn't connect to ${base.host}:${base.port}. Is the WebDAV service running?", BackupException.Kind.NETWORK, e)
        } catch (e: SocketTimeoutException) {
            throw BackupException("The server took too long to respond.", BackupException.Kind.NETWORK, e)
        } catch (e: SSLException) {
            throw BackupException("The server's certificate isn't trusted (${e.message?.take(80)}).", BackupException.Kind.CERTIFICATE, e)
        } catch (e: IOException) {
            throw BackupException("Network error: ${e.message ?: e.javaClass.simpleName}", BackupException.Kind.NETWORK, e)
        }

    private fun expect(response: Response, vararg ok: Int) {
        if (response.code in ok) return
        val kind: BackupException.Kind
        val message = when (response.code) {
            401 -> { kind = BackupException.Kind.AUTH; "The server rejected the username or password." }
            403 -> { kind = BackupException.Kind.AUTH; "Access denied. Does this user have write permission on that folder?" }
            404 -> { kind = BackupException.Kind.NOT_FOUND; "That path wasn't found on the server. Check the URL." }
            405 -> { kind = BackupException.Kind.OTHER; "The server doesn't allow that WebDAV operation here (405). Is this a WebDAV address?" }
            409 -> { kind = BackupException.Kind.NOT_FOUND; "A parent folder is missing on the server (409)." }
            507 -> { kind = BackupException.Kind.OTHER; "The server is out of storage space." }
            else -> { kind = BackupException.Kind.OTHER; "The server answered ${response.code} ${response.message}." }
        }
        throw BackupException(message, kind)
    }

    /** Creates the backup folder (and its parents) if it doesn't exist yet. */
    private fun ensureFolder() {
        val segments = folderSegments()
        for (depth in 1..segments.size) {
            http.newCall(request(urlFor(segments.take(depth), directory = true), "MKCOL")).execute().use { r ->
                // 201 created; 405 / 301 / 302 mean it already exists
                if (r.code !in listOf(200, 201, 204, 301, 302, 405)) expect(r)
            }
        }
    }

    override suspend fun test(): String = call {
        http.newCall(request(urlFor(emptyList(), directory = true), "PROPFIND", PROPFIND_BODY, depth = "0")).execute()
            .use { expect(it, 200, 207) }
        ensureFolder()
        val probe = fileUrl(".skilog-write-test")
        http.newCall(request(probe, "PUT", "ok".toRequestBody("text/plain".toMediaType()))).execute().use { expect(it, 200, 201, 204) }
        http.newCall(request(probe, "DELETE")).execute().use { }
        "Connected to $description and can write there."
    }

    override suspend fun list(): List<RemoteBackup> = call { files().filter { BackupNames.isBackup(it.name) } }

    private fun files(): List<RemoteBackup> =
        http.newCall(request(folderUrl(), "PROPFIND", PROPFIND_BODY, depth = "1")).execute().use { r ->
            if (r.code == 404) emptyList()
            else {
                expect(r, 200, 207)
                parseMultiStatus(r.body?.string().orEmpty())
            }
        }

    /** Sends the file under another name and gives it its own when all of it is there: servers keep what they have got of an upload that breaks off. */
    override suspend fun upload(name: String, file: File) {
        call {
            ensureFolder()
            val unfinished = fileUrl(BackupNames.unfinished(name))
            val refused = put(unfinished, file).use { r -> (r.code in 400..499).also { if (!it) expect(r, 200, 201, 204) } }
            val renamed = !refused && http.newCall(request(unfinished, "MOVE", moveTo = fileUrl(name))).execute().use { it.code in listOf(200, 201, 204) }
            if (!renamed) {
                // some servers don't take a name like that, and some can't rename, for example behind a proxy that changes their address
                http.newCall(request(unfinished, "DELETE")).execute().close()
                put(fileUrl(name), file).use { expect(it, 200, 201, 204) }
            }
        }
    }

    private fun put(url: HttpUrl, file: File): Response =
        http.newCall(request(url, "PUT", file.asRequestBody("application/zip".toMediaType()))).execute()

    override suspend fun removeUnfinished() {
        call { files().filter { BackupNames.isUnfinished(it.name) }.forEach { http.newCall(request(fileUrl(it.name), "DELETE")).execute().close() } }
    }

    override suspend fun download(backup: RemoteBackup, target: File) {
        call {
            http.newCall(request(fileUrl(backup.handle), "GET")).execute().use { r ->
                expect(r, 200)
                val body = r.body ?: throw BackupException("The server sent an empty response.")
                body.byteStream().use { src -> target.outputStream().use { src.copyTo(it) } }
            }
        }
    }

    override suspend fun delete(backup: RemoteBackup) {
        call { http.newCall(request(fileUrl(backup.handle), "DELETE")).execute().use { expect(it, 200, 202, 204, 404) } }
    }

    internal fun parseMultiStatus(xml: String): List<RemoteBackup> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        }
        val doc = factory.newDocumentBuilder().parse(xml.byteInputStream())
        val responses = doc.getElementsByTagNameNS("*", "response")
        val result = ArrayList<RemoteBackup>()
        for (i in 0 until responses.length) {
            val el = responses.item(i) as? Element ?: continue
            val href = el.firstText("href") ?: continue
            if (el.getElementsByTagNameNS("*", "collection").length > 0) continue
            val name = java.net.URLDecoder.decode(href.trimEnd('/').substringAfterLast('/'), "UTF-8")
            val size = el.firstText("getcontentlength")?.trim()?.toLongOrNull() ?: 0L
            val modified = el.firstText("getlastmodified")?.let {
                runCatching { ZonedDateTime.parse(it.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull()
            } ?: 0L
            result.add(RemoteBackup(name, size, modified, name))
        }
        return result
    }

    private fun Element.firstText(local: String): String? =
        getElementsByTagNameNS("*", local).item(0)?.textContent

    companion object {
        private val PROPFIND_BODY = (
            """<?xml version="1.0" encoding="utf-8"?>""" +
                """<d:propfind xmlns:d="DAV:"><d:prop><d:getcontentlength/><d:getlastmodified/><d:resourcetype/></d:prop></d:propfind>"""
            ).toRequestBody("application/xml".toMediaType())

        fun normalize(url: String): HttpUrl {
            val trimmed = url.trim().let { if (it.contains("://")) it else "https://$it" }
            val parsed = trimmed.toHttpUrlOrNull() ?: throw BackupException("That doesn't look like a valid server address.")
            // drop a trailing empty segment so folders can be appended cleanly
            return if (parsed.pathSegments.size > 1 && parsed.pathSegments.last().isEmpty())
                parsed.newBuilder().removePathSegment(parsed.pathSegments.lastIndex).build()
            else parsed
        }
    }
}

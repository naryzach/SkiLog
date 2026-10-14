package com.naryzach.skilog.data.backup

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Backs up into any folder the user picked with the system file picker. Because Google Drive, Dropbox,
 * OneDrive, Nextcloud, and file-manager apps that mount SMB/NAS shares all expose themselves to that picker,
 * this one destination covers "cloud service" without the app needing any cloud-specific credentials.
 */
class SafBackupDestination(
    private val context: Context,
    private val treeUri: Uri,
    private val label: String,
) : BackupDestination {
    override val description: String get() = label.ifBlank { "Selected folder" }

    private fun root(): DocumentFile {
        val dir = DocumentFile.fromTreeUri(context, treeUri)
        if (dir == null || !dir.exists()) {
            throw BackupException("The backup folder is no longer available. Pick it again.", BackupException.Kind.NOT_FOUND)
        }
        if (!dir.canWrite()) throw BackupException("SkiLog no longer has permission to write to that folder. Pick it again.", BackupException.Kind.AUTH)
        return dir
    }

    override suspend fun test(): String = withContext(Dispatchers.IO) {
        val dir = root()
        val probe = dir.createFile("application/octet-stream", ".skilog-write-test")
            ?: throw BackupException("Couldn't create a file in that folder.")
        runCatching { probe.delete() }
        "Can write to \"$description\"."
    }

    override suspend fun list(): List<RemoteBackup> = withContext(Dispatchers.IO) {
        root().listFiles().filter { it.isFile && BackupNames.isBackup(it.name) }.map {
            RemoteBackup(it.name!!, it.length(), it.lastModified(), it.uri.toString())
        }
    }

    override suspend fun upload(name: String, file: File) {
        withContext(Dispatchers.IO) {
            val dir = root()
            dir.findFile(name)?.delete()
            val doc = dir.createFile("application/zip", name) ?: throw BackupException("Couldn't create the backup file in that folder.")
            val out = context.contentResolver.openOutputStream(doc.uri, "w")
                ?: throw BackupException("Couldn't open the backup file for writing.")
            out.use { sink -> file.inputStream().use { it.copyTo(sink) } }
        }
    }

    override suspend fun download(backup: RemoteBackup, target: File) {
        withContext(Dispatchers.IO) {
            val input = context.contentResolver.openInputStream(Uri.parse(backup.handle))
                ?: throw BackupException("Couldn't open ${backup.name}.")
            input.use { src -> target.outputStream().use { src.copyTo(it) } }
        }
    }

    override suspend fun delete(backup: RemoteBackup) {
        withContext(Dispatchers.IO) { DocumentFile.fromSingleUri(context, Uri.parse(backup.handle))?.delete() }
    }
}

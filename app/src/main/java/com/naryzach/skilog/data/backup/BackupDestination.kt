package com.naryzach.skilog.data.backup

import java.io.File

data class RemoteBackup(
    val name: String,
    val sizeBytes: Long,
    val modifiedAt: Long,
    /** Destination-specific locator (a document Uri, or the file name on a WebDAV server). */
    val handle: String,
)

class BackupException(
    message: String,
    val kind: Kind = Kind.OTHER,
    cause: Throwable? = null,
) : Exception(message, cause) {
    enum class Kind { AUTH, NOT_FOUND, CERTIFICATE, NETWORK, OTHER }
}

/** Somewhere backups can be written to and read back from. */
interface BackupDestination {
    /** Short human description, e.g. the folder name or server host. */
    val description: String

    /** Verifies the destination works (reachable, credentials ok, writable). Returns a friendly detail line. */
    suspend fun test(): String

    suspend fun list(): List<RemoteBackup>
    suspend fun upload(name: String, file: File)
    suspend fun download(backup: RemoteBackup, target: File)
    suspend fun delete(backup: RemoteBackup)
}

object BackupNames {
    private const val PREFIX = "skilog-backup-"
    private const val SUFFIX = ".zip"

    fun isBackup(name: String?): Boolean = name != null && name.startsWith(PREFIX) && name.endsWith(SUFFIX)

    fun forTimestamp(time: java.time.LocalDateTime): String =
        PREFIX + time.format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + SUFFIX
}

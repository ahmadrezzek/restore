package com.ispmanager.app.data

import com.jcraft.jsch.ChannelSftp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.util.UUID

object HotspotPush {
    /** Keep verified copies of all existing pages before changing any live page. */
    suspend fun pushHotspotPages(
        api: RouterApi,
        conn: RouterConn,
        htmlDirectory: String,
        pages: Map<String, String>,
        sshCreds: SshCreds?,
        trust: SectorSecrets
    ): String? = withContext(Dispatchers.IO) {
        val previous = pages.keys.associateWith { api.readFile("$htmlDirectory/$it") }
        val backupSuffix = UUID.randomUUID().toString()
        for ((name, contents) in previous) {
            if (contents == null) continue
            val backupPath = "$htmlDirectory/$name.$backupSuffix.bak"
            write(api, conn, sshCreds, trust, backupPath, contents)
            if (api.readFile(backupPath) != contents) {
                throw RouterException(tr("Could not verify the backup: %s", backupPath))
            }
        }
        val backupId = backupSuffix.takeIf { previous.values.any { it != null } }
        for ((name, contents) in pages) {
            try {
                val path = "$htmlDirectory/$name"
                write(api, conn, sshCreds, trust, path, contents)
                if (api.readFile(path) != contents) {
                    throw RouterException(tr("Could not verify the uploaded page: %s", name))
                }
            } catch (e: RouterException) {
                if (backupId == null) throw e
                throw RouterException(tr("Upload stopped at %s. Router backup ID: %s", name, backupId))
            }
        }
        backupId
    }

    suspend fun restoreHotspotPages(
        api: RouterApi, conn: RouterConn, htmlDirectory: String, backupId: String, sshCreds: SshCreds?,
        trust: SectorSecrets
    ): String? {
        val id = UUID.fromString(backupId).toString()
        val pages = buildMap {
            for (name in listOf("login.html", "status.html", "logout.html")) {
                api.readFile("$htmlDirectory/$name.$id.bak")?.let { put(name, it) }
            }
        }
        if (pages.isEmpty()) throw RouterException(tr("No hotspot backup with this ID was found on the active router."))
        return pushHotspotPages(api, conn, htmlDirectory, pages, sshCreds, trust)
    }

    private suspend fun write(api: RouterApi, conn: RouterConn, creds: SshCreds?, trust: SectorSecrets, path: String, contents: String) {
        try {
            api.writeFile(path, contents)
        } catch (e: RouterException) {
            if (creds == null) throw e
            try {
                sftpWrite(conn.host, creds, trust, path, contents)
            } catch (e: com.jcraft.jsch.JSchException) {
                throw RouterException(tr("Could not write the router file: %s", path))
            } catch (e: com.jcraft.jsch.SftpException) {
                throw RouterException(tr("Could not write the router file: %s", path))
            }
        }
    }

    private fun sftpWrite(host: String, creds: SshCreds, trust: SectorSecrets, path: String, contents: String) {
        val session = SectorSsh.openSession(host, creds, trust)
        try {
            val channel = session.openChannel("sftp") as ChannelSftp
            try {
                channel.connect(5000)
                channel.put(ByteArrayInputStream(contents.toByteArray(Charsets.UTF_8)), path)
            } finally {
                channel.disconnect()
            }
        } finally {
            session.disconnect()
        }
    }
}

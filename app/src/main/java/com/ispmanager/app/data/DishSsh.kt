package com.ispmanager.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.security.SecureRandom

/** What was found on a receiver dish (or any airOS radio) without touching it. */
data class DishProbe(
    val firmware: String,
    val name: String,
    val ssid: String,
    /** "managed" is a station (a receiver); "master" is an access point. */
    val mode: String,
    val hasKey: Boolean,
    val platform: String = ""
) {
    val isStation: Boolean get() = mode.isBlank() || mode.equals("managed", true) || mode.equals("sta", true)
}

class DishException(message: String) : Exception(message)

/** Reads and changes Ubiquiti airOS radios over SSH. Passwords and keys are never printed or logged. */
object DishSsh {
    private const val TAG_ROLLBACK = "/tmp/app-rollback.pid"

    /** Only plain characters, so the value can be placed inside a single-quoted sed command safely. */
    fun cleanValue(v: String, min: Int, max: Int): Boolean =
        v.length in min..max && v.all { it.code in 32..126 && it !in "'\"\\|&$`" }

    private suspend fun run(host: String, c: SshCreds, command: String, secrets: SectorSecrets? = null): String =
        withContext(Dispatchers.IO) { SectorSsh.exec(host, c, secrets, command, 6000) }

    suspend fun probe(host: String, c: SshCreds, secrets: SectorSecrets? = null): DishProbe {
        // The key itself is never read: sed blanks it before it leaves the radio.
        val out = run(
            host, c,
            "echo '##VER'; cat /etc/version 2>/dev/null; echo '##MODEL'; mca-status 2>/dev/null | grep '^platform='; echo '##CFG'; " +
                "grep -E '^(wireless\\.1\\.ssid|resolv\\.host\\.1\\.name|radio\\.1\\.mode|wireless\\.1\\.mode|users\\.1\\.name)=|\\.psk=' /tmp/system.cfg " +
                "| sed 's/\\.psk=.*/.psk=SET/'",
            secrets
        )
        val ver = out.substringAfter("##VER", "").substringBefore("##MODEL").substringBefore("##CFG").trim().lineSequence().firstOrNull().orEmpty()
        val cfg = out.substringAfter("##CFG", "").lines().mapNotNull { l ->
            val i = l.indexOf('='); if (i > 0) l.substring(0, i).trim() to l.substring(i + 1).trim() else null
        }
        val map = cfg.toMap()
        if (ver.isBlank() && map.isEmpty()) throw DishException("This does not look like a Ubiquiti radio.")
        return DishProbe(
            firmware = ver,
            name = map["resolv.host.1.name"].orEmpty(),
            ssid = map["wireless.1.ssid"].orEmpty(),
            mode = map["radio.1.mode"] ?: map["wireless.1.mode"] ?: "",
            hasKey = cfg.any { it.first.endsWith(".psk") && it.second == "SET" },
            platform = out.substringAfter("##MODEL", "").substringBefore("##CFG").lineSequence()
                .firstOrNull { it.startsWith("platform=") }?.substringAfter('=')?.trim().orEmpty()
        )
    }

    /** Updates legacy airOS through its native updater and verifies the reported version. */
    suspend fun updateFirmware(
        host: String,
        creds: SshCreds,
        trust: SectorSecrets,
        file: java.io.File,
        sha256: String,
        platform: String,
        fromVersion: String,
        expectedVersion: String
    ): DishProbe {
        val before = probe(host, creds, trust)
        check(before.mode.isNotBlank() && before.isStation &&
            before.platform == platform && before.firmware == fromVersion) {
            tr("Radio type or firmware changed since the check.")
        }
        check(fromVersion != expectedVersion)
        val stage = "/tmp/isp-" + java.util.UUID.randomUUID() + ".bin"
        val requiredKb = (file.length() + 1023) / 1024 + 4096
        val ready = run(host, creds,
            "test -x /sbin/fwupdate && command -v sha256sum >/dev/null && command -v nohup >/dev/null && test ! -e /tmp/fwupdate.bin && " +
                "df -Pk /tmp | awk 'NR == 2 && \$4 >= $requiredKb { print \"ISP_READY\" }'",
            trust)
        check(ready.lineSequence().any { it.trim() == "ISP_READY" }) {
            tr("This radio does not support the update method or already has a pending image.")
        }
        try {
            withContext(Dispatchers.IO) {
                val session = SectorSsh.openSession(host, creds, trust)
                try {
                    val channel = session.openChannel("sftp") as com.jcraft.jsch.ChannelSftp
                    try {
                        channel.connect(5000)
                        file.inputStream().use { channel.put(it, stage) }
                    } finally {
                        channel.disconnect()
                    }
                } finally {
                    session.disconnect()
                }
            }
            val remoteHash = run(host, creds, "sha256sum '$stage'", trust).trim().substringBefore(' ')
            check(remoteHash.equals(sha256, true)) { tr("Uploaded firmware checksum did not match.") }
            val started = run(host, creds,
                "if ln '$stage' /tmp/fwupdate.bin; then rm -f '$stage'; " +
                    "nohup /sbin/fwupdate -m >/tmp/isp-fwupdate.log 2>&1 </dev/null & echo ISP_UPDATE_REQUESTED; fi",
                trust)
            check(started.lineSequence().any { it.trim() == "ISP_UPDATE_REQUESTED" }) {
                tr("The radio did not acknowledge the update.")
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            try { run(host, creds, "rm -f '$stage'", trust) } catch (_: Exception) { }
            throw e
        }
        repeat(24) {
            delay(7500)
            val current = try { probe(host, creds, trust) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { null }
            if (current?.firmware == expectedVersion && current.platform == platform && current.mode.isNotBlank() && current.isStation) {
                return current
            }
        }
        throw DishException(tr("The radio did not report the expected firmware. Check it before continuing."))
    }

    /** Waits until SSH answers again (a radio takes about a minute to restart). */
    suspend fun waitUntilReachable(host: String, c: SshCreds, seconds: Int, secrets: SectorSecrets? = null): DishProbe? {
        val end = System.currentTimeMillis() + seconds * 1000L
        while (System.currentTimeMillis() < end) {
            try { return probe(host, c, secrets) } catch (e: Exception) { /* not back yet */ }
            delay(6000)
        }
        return null
    }

    /**
     * Writes the new name and key into the running configuration only and restarts the wireless.
     * A reboot is scheduled in 15 minutes: unless [confirmWireless] cancels it, the radio returns
     * to the configuration saved on its flash.
     */
    suspend fun stageWireless(host: String, c: SshCreds, ssid: String, key: String, secrets: SectorSecrets? = null) {
        require(cleanValue(ssid, 1, 32)) { "Invalid SSID" }
        require(cleanValue(key, 8, 63)) { "Invalid key" }
        val out = run(
            host, c,
            "grep -q '\\.psk=' /tmp/system.cfg || { echo NOKEY; exit 1; }; " +
                "grep -q '^wireless\\.1\\.ssid=' /tmp/system.cfg || { echo NOSSID; exit 1; }; " +
                "cp /tmp/system.cfg /tmp/system.cfg.app-bak; " +
                "nohup sh -c 'sleep 900; reboot' >/dev/null 2>&1 & echo \$! > $TAG_ROLLBACK; " +
                "sed -i 's|^wireless\\.1\\.ssid=.*|wireless.1.ssid=$ssid|' /tmp/system.cfg; " +
                "sed -i 's|^\\([A-Za-z0-9_.]*\\.psk\\)=.*|\\1=$key|' /tmp/system.cfg; " +
                "nohup /usr/etc/rc.d/rc.softrestart >/dev/null 2>&1 & echo STAGED",
            secrets
        )
        when {
            "NOKEY" in out -> throw DishException("This radio has no wireless key (open network?). Not changed.")
            "NOSSID" in out -> throw DishException("The configuration has no SSID line. Not changed.")
            "STAGED" !in out -> throw DishException("The radio did not confirm the change.")
        }
    }

    /** The radio answers on the new network: cancel the automatic reboot and save to flash. */
    suspend fun confirmWireless(host: String, c: SshCreds, ssid: String, secrets: SectorSecrets? = null) {
        val p = probe(host, c, secrets)
        if (p.ssid != ssid) throw DishException("The radio still shows the old name; not saved.")
        val out = run(
            host, c,
            "kill \$(cat $TAG_ROLLBACK 2>/dev/null) 2>/dev/null; cfgmtd -w -p /etc/ && echo SAVED",
            secrets
        )
        if ("SAVED" !in out) throw DishException("Could not save the configuration on the radio.")
    }

    private val salts = "./0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"

    private fun newSalt(): String {
        val r = SecureRandom()
        return (1..8).map { salts[r.nextInt(salts.length)] }.joinToString("")
    }

    /** Read only: who the radio is (name, MAC addresses, network it joined, access point MAC). */
    suspend fun identify(host: String, c: SshCreds, secrets: SectorSecrets? = null): DishIdentity {
        val out = run(
            host, c,
            "echo '##MAC'; for i in ath0 wifi0 eth0 br0; do m=\$(cat /sys/class/net/\$i/address 2>/dev/null); [ -n \"\$m\" ] && echo \$i=\$m; done; " +
                "echo '##MCA'; mca-status 2>/dev/null | grep -E '^(deviceName|apMac|essid|wlanOpmode|signal|platform|firmwareVersion)='; " +
                "echo '##CFG'; grep -E '^(resolv\\.host\\.1\\.name|wireless\\.1\\.ssid|radio\\.1\\.mode)=' /tmp/system.cfg; cat /etc/version 2>/dev/null",
            secrets
        )
        if (out.isBlank()) throw DishException("This does not look like a Ubiquiti radio.")
        fun block(a: String, b: String?) = out.substringAfter(a, "").let { if (b == null) it else it.substringBefore(b) }.trim()
        val macs = block("##MAC", "##MCA").lines().mapNotNull { l ->
            val v = l.substringAfter('=', "").trim()
            if (v.length >= 12) CommentCodec.normalizeMac(v) else null
        }.filter { it.isNotBlank() }.distinct()
        val kv = (block("##MCA", "##CFG") + "\n" + block("##CFG", null)).lines().mapNotNull { l ->
            val i = l.indexOf('='); if (i > 0) l.substring(0, i).trim() to l.substring(i + 1).trim() else null
        }.toMap()
        val version = block("##CFG", null).lines().lastOrNull { it.isNotBlank() && '=' !in it }.orEmpty()
        return DishIdentity(
            name = kv["deviceName"] ?: kv["resolv.host.1.name"].orEmpty(),
            macs = macs,
            ssid = kv["essid"] ?: kv["wireless.1.ssid"].orEmpty(),
            apMac = CommentCodec.normalizeMac(kv["apMac"].orEmpty()),
            mode = kv["wlanOpmode"] ?: kv["radio.1.mode"].orEmpty(),
            signal = kv["signal"].orEmpty(),
            platform = kv["platform"].orEmpty(),
            firmware = kv["firmwareVersion"] ?: version
        )
    }

    /** Read only: uptime, the user lines of the configuration (hashes cut short) and the tools the radio has. */
    suspend fun inspect(host: String, c: SshCreds, secrets: SectorSecrets? = null): String {
        val out = run(
            host, c,
            "echo '##UP'; cut -d' ' -f1 /proc/uptime; " +
                "echo '##CFG'; grep -E '^users\\.[0-9]+\\.(name|password|status)=' /tmp/system.cfg | sed -E 's/(password=.{0,7}).*/\\1.../'; " +
                "echo '##PWD'; grep -E '^(ubnt|admin|root)' /etc/passwd | cut -c1-24; " +
                "echo '##BIN'; for b in cfgmtd reboot setsid; do which \$b >/dev/null 2>&1 && echo \$b=yes || echo \$b=NO; done",
            secrets
        )
        val up = out.substringAfter("##UP", "").substringBefore("##CFG").trim().substringBefore('.').toLongOrNull()
        val cfg = out.substringAfter("##CFG", "").substringBefore("##PWD").trim().lines().joinToString("  ")
        val pwd = out.substringAfter("##PWD", "").substringBefore("##BIN").trim().lines().joinToString("  ")
        val bin = out.substringAfter("##BIN", "").trim().lines().joinToString(" ")
        return "uptime=" + (up?.let { durationText(it) } ?: "?") + " | cfg: " + cfg + " | passwd: " + pwd + " | " + bin
    }

    /**
     * Changes the radio's login password. The old password hash is kept in memory so that, if the radio
     * restarts without accepting the new password, the old one is put back.
     */
    suspend fun changePassword(host: String, c: SshCreds, newPassword: String, secrets: SectorSecrets? = null) {
        require(cleanValue(newPassword, 6, 40)) { "Invalid password" }
        require(cleanValue(c.user, 1, 32)) { "Invalid user name" }
        val before = run(
            host, c,
            "grep -q '^users\\.1\\.password=' /tmp/system.cfg || { echo NOUSER; exit 1; }; " +
                "[ \"\$(grep '^users\\.1\\.name=' /tmp/system.cfg | cut -d= -f2)\" = '${c.user}' ] || { echo OTHERUSER; exit 1; }; " +
                "which cfgmtd >/dev/null 2>&1 || { echo NOCFGMTD; exit 1; }; " +
                "echo OLD=\$(grep '^users\\.1\\.password=' /tmp/system.cfg | cut -d= -f2-)",
            secrets
        )
        when {
            "NOUSER" in before -> throw DishException("The radio has no user password entry. Not changed.")
            "OTHERUSER" in before -> throw DishException("This login is not the radio's main user. Not changed.")
            "NOCFGMTD" in before -> throw DishException("The radio has no cfgmtd tool. Not changed.")
        }
        val oldHash = before.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("OLD=") }?.removePrefix("OLD=").orEmpty()
        if (oldHash.length < 8 || !oldHash.all { it.code in 33..126 && it !in "'\"\\|&`" }) {
            throw DishException("Could not read the current password entry. Not changed.")
        }
        val hash = Md5Crypt.hash(newPassword, newSalt())
        val u = c.user
        // 1) Save the new hash in the flash, so it is also right after a restart. The radio is not restarted.
        val out = run(
            host, c,
            "grep -q '^$u:' /etc/passwd || { echo NOPASSWD; exit 1; }; " +
                "sed -i 's|^users\\.1\\.password=.*|users.1.password=$hash|' /tmp/system.cfg; " +
                "if cfgmtd -w -p /etc/; then echo SAVED; sync; fi",
            secrets
        )
        if ("NOPASSWD" in out) throw DishException("The radio has no login line for this user. Not changed.")
        if ("SAVED" !in out) {
            run(host, c, "sed -i 's|^users\\.1\\.password=.*|users.1.password=$oldHash|' /tmp/system.cfg", secrets)
            throw DishException("The radio did not confirm the change.")
        }
        // 2) Make it work now: change the user's line in the live password file. Written with cat so a link is kept.
        val live = run(
            host, c,
            "OLDLINE=\$(grep '^$u:' /etc/passwd | head -n1); echo \"OLDLINE=\$OLDLINE\"; " +
                "sed 's|^$u:[^:]*:|$u:$hash:|' /etc/passwd > /tmp/pw.new && [ -s /tmp/pw.new ] && cat /tmp/pw.new > /etc/passwd && echo LIVE; rm -f /tmp/pw.new",
            secrets
        )
        val oldLine = live.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("OLDLINE=") }?.removePrefix("OLDLINE=").orEmpty()
        // 3) Check that the new password really logs in.
        val newCreds = c.copy(password = newPassword)
        val works = "LIVE" in live && try { probe(host, newCreds, secrets); true } catch (e: Exception) { false }
        if (works) return
        // The new password was not accepted now. Put the old entries back, using whichever password still works.
        val restoreCmd = "sed -i 's|^users\\.1\\.password=.*|users.1.password=$oldHash|' /tmp/system.cfg; cfgmtd -w -p /etc/; " +
            (if (oldLine.length > u.length + 3 && oldLine.startsWith("$u:") && oldLine.all { it.code in 32..126 && it !in "'\"\\|&`" })
                "printf '%s\\n' '$oldLine' > /tmp/pw.old; grep -v '^$u:' /etc/passwd >> /tmp/pw.old; cat /tmp/pw.old > /etc/passwd; rm -f /tmp/pw.old; " else "") +
            "echo RESTORED"
        val restored = try { run(host, c, restoreCmd, secrets) } catch (e: Exception) {
            try { run(host, newCreds, restoreCmd, secrets) } catch (e2: Exception) { "" }
        }
        if ("RESTORED" in restored) throw DishException("The radio did not accept the new password without a restart. The old one was put back.")
        throw DishException("The radio did not answer with either password. Check it on site.")
    }

    fun generate(length: Int = 14): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
        val r = SecureRandom()
        return (1..length).map { chars[r.nextInt(chars.length)] }.joinToString("")
    }
}

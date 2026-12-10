package com.ispmanager.app.data

import android.content.Context
import android.util.AtomicFile
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.JSch
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.UserInfo
import com.jcraft.jsch.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class SshCreds(val user: String, val password: String, val port: Int = 22)

/** SSH logins of the sector radios, stored encrypted on the phone only. */
class SectorSecrets(context: Context) {
    private val prefs = EncryptedSharedPreferences.create(
        context, "sector_ssh",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    fun get(host: String): SshCreds? {
        val u = prefs.getString("u:$host", null) ?: return null
        return SshCreds(u, prefs.getString("p:$host", "") ?: "", prefs.getInt("port:$host", 22))
    }

    fun put(host: String, c: SshCreds) {
        prefs.edit().putString("u:$host", c.user).putString("p:$host", c.password).putInt("port:$host", c.port).apply()
    }

    fun remove(host: String) {
        prefs.edit().remove("u:$host").remove("p:$host").remove("port:$host").remove("fp:$host").apply()
    }

    fun fingerprint(host: String): String? = prefs.getString("fp:$host", null)
    fun setFingerprint(host: String, fp: String) = prefs.edit().putString("fp:$host", fp).apply()
}

data class Station(
    val mac: String,
    val name: String,
    val ip: String,
    val signal: Int?,
    val ccq: Int?,
    val txRate: String,
    val rxRate: String,
    val uptimeSec: Long,
    val distance: String,
    val platform: String
)

data class SectorReport(
    val time: Long,
    val vendor: String,
    val deviceName: String,
    val ssid: String,
    val password: String,
    val frequency: String,
    val channelWidth: String,
    val mode: String,
    val stations: List<Station>,
    /** Processor load of the radio in percent, when it could be read. */
    val cpu: Int? = null,
    val uptimeSec: Long = 0,
    /** How many stations were connected in the last readings: time to count. */
    val history: List<Pair<Long, Int>> = emptyList()
)

class SectorReportStore(context: Context) {
    private companion object { val fileLock = Any() }

    private val file = AtomicFile(File(context.filesDir, "sector_reports.json"))

    private fun read(): JSONObject {
        val root = try {
            JSONObject(file.readFully().toString(Charsets.UTF_8))
        } catch (e: Exception) {
            return JSONObject()
        }
        var changed = false
        for (host in root.keys()) {
            if (root.optJSONObject(host)?.remove("pw") != null) changed = true
        }
        if (changed) write(root)
        return root
    }

    private fun write(root: JSONObject) {
        val output = file.startWrite()
        try {
            output.write(root.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
        } catch (e: Exception) {
            file.failWrite(output)
            throw e
        }
    }

    fun all(): Map<String, SectorReport> = synchronized(fileLock) {
        val root = read()
        val out = mutableMapOf<String, SectorReport>()
        for (k in root.keys()) {
            try { out[k] = fromJson(root.getJSONObject(k)) } catch (e: Exception) { /* skip */ }
        }
        out
    }

    fun save(host: String, r: SectorReport) = synchronized(fileLock) {
        val root = read()
        val prev = root.optJSONObject(host)?.let { try { fromJson(it).history } catch (e: Exception) { emptyList() } } ?: emptyList()
        val merged = r.copy(history = (prev + (r.time to r.stations.size)).takeLast(200))
        root.put(host, toJson(merged))
        write(root)
    }

    fun remove(host: String) = synchronized(fileLock) {
        val root = read()
        root.remove(host)
        write(root)
    }

    private fun toJson(r: SectorReport) = JSONObject()
        .put("t", r.time).put("v", r.vendor).put("dn", r.deviceName).put("ssid", r.ssid)
        .put("f", r.frequency).put("w", r.channelWidth).put("m", r.mode)
        .put("cpu", r.cpu ?: JSONObject.NULL).put("ut", r.uptimeSec)
        .put("h", JSONArray().also { a -> r.history.forEach { a.put(JSONArray().put(it.first).put(it.second)) } })
        .put("s", JSONArray().also { a ->
            r.stations.forEach {
                a.put(JSONObject().put("mac", it.mac).put("n", it.name).put("ip", it.ip)
                    .put("sig", it.signal ?: JSONObject.NULL).put("ccq", it.ccq ?: JSONObject.NULL)
                    .put("tx", it.txRate).put("rx", it.rxRate).put("up", it.uptimeSec).put("d", it.distance).put("pf", it.platform))
            }
        })

    private fun fromJson(o: JSONObject): SectorReport {
        val st = o.optJSONArray("s") ?: JSONArray()
        val h = o.optJSONArray("h") ?: JSONArray()
        return SectorReport(
            time = o.optLong("t"), vendor = o.optString("v"), deviceName = o.optString("dn"),
            ssid = o.optString("ssid"), password = "",
            frequency = o.optString("f"), channelWidth = o.optString("w"), mode = o.optString("m"),
            stations = (0 until st.length()).map {
                val s = st.getJSONObject(it)
                Station(
                    s.optString("mac"), s.optString("n"), s.optString("ip"),
                    if (s.isNull("sig")) null else s.optInt("sig"), if (s.isNull("ccq")) null else s.optInt("ccq"),
                    s.optString("tx"), s.optString("rx"), s.optLong("up"), s.optString("d"), s.optString("pf")
                )
            },
            cpu = if (o.isNull("cpu")) null else o.optInt("cpu"),
            uptimeSec = o.optLong("ut"),
            history = (0 until h.length()).map { h.getJSONArray(it).let { p -> p.getLong(0) to p.getInt(1) } }
        )
    }
}

/** Reads a sector radio over SSH. Ubiquiti airOS and MikroTik are supported; each has its own commands. */
object SectorSsh {
    /**
     * Opens and connects a jsch [Session] to [host], with the cipher/kex setup old radios need
     * and trust-on-first-use fingerprint pinning. Shared by [exec] and by [HotspotPagePush]'s
     * SFTP fallback, so both speak to a device the same way. Caller disconnects the session.
     */
    internal fun openSession(host: String, c: SshCreds, secrets: SectorSecrets?, connectMs: Int? = null): Session {
        val jsch = JSch()
        val session = jsch.getSession(c.user, host, c.port)
        session.setPassword(c.password)
        if (secrets == null) {
            session.setConfig("StrictHostKeyChecking", "no")
        } else {
            session.setConfig("StrictHostKeyChecking", "yes")
            session.setHostKeyRepository(object : HostKeyRepository {
                override fun check(name: String, key: ByteArray): Int = synchronized(SectorSsh) {
                    val fingerprint = HostKey(name, key).getFingerPrint(jsch)
                    val known = secrets.fingerprint(host)
                    when {
                        known == fingerprint -> HostKeyRepository.OK
                        known != null -> HostKeyRepository.CHANGED
                        else -> {
                            secrets.setFingerprint(host, fingerprint)
                            HostKeyRepository.OK
                        }
                    }
                }

                override fun add(key: HostKey, userInfo: UserInfo?) = Unit
                override fun remove(host: String, type: String?) = Unit
                override fun remove(host: String, type: String?, key: ByteArray?) = Unit
                override fun getKnownHostsRepositoryID() = "ISP radio fingerprints"
                override fun getHostKey(): Array<HostKey> = emptyArray()
                override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()
            })
        }
        // Old radios only speak older algorithms, so they are allowed on this local link.
        session.setConfig("server_host_key", "ssh-ed25519,ecdsa-sha2-nistp256,rsa-sha2-512,rsa-sha2-256,ssh-rsa,ssh-dss")
        session.setConfig("kex", "curve25519-sha256,ecdh-sha2-nistp256,diffie-hellman-group14-sha256,diffie-hellman-group14-sha1,diffie-hellman-group-exchange-sha256,diffie-hellman-group-exchange-sha1,diffie-hellman-group1-sha1")
        session.setConfig("cipher.s2c", "aes128-ctr,aes256-ctr,aes128-cbc,aes256-cbc,3des-cbc")
        session.setConfig("cipher.c2s", "aes128-ctr,aes256-ctr,aes128-cbc,aes256-cbc,3des-cbc")
        session.setConfig("mac.s2c", "hmac-sha2-256,hmac-sha1")
        session.setConfig("mac.c2s", "hmac-sha2-256,hmac-sha1")
        session.setConfig("PreferredAuthentications", "password,keyboard-interactive")
        session.connect(connectMs ?: 8000)
        return session
    }

    internal fun exec(host: String, c: SshCreds, secrets: SectorSecrets?, command: String, connectMs: Int? = null): String {
        val session = openSession(host, c, secrets, connectMs)
        try {
            val ch = session.openChannel("exec") as ChannelExec
            ch.setCommand(command)
            val input = ch.inputStream
            ch.connect(5000)
            val out = StringBuilder()
            val buf = ByteArray(4096)
            val end = System.currentTimeMillis() + 20000
            while (System.currentTimeMillis() < end) {
                while (input.available() > 0) {
                    val n = input.read(buf, 0, buf.size)
                    if (n < 0) break
                    out.append(String(buf, 0, n))
                }
                if (ch.isClosed) { if (input.available() > 0) continue; break }
                Thread.sleep(100)
            }
            ch.disconnect()
            return out.toString()
        } finally {
            session.disconnect()
        }
    }

    suspend fun fetch(host: String, brand: String, c: SshCreds, secrets: SectorSecrets): SectorReport = withContext(Dispatchers.IO) {
        when (brand.lowercase()) {
            "ubiquiti" -> ubiquiti(host, c, secrets)
            "mikrotik" -> mikrotik(host, c, secrets)
            else -> throw IllegalStateException("Reading this brand over SSH is not supported yet. Set the brand to Ubiquiti or MikroTik.")
        }
    }

    /** Blank fields leave the corresponding device settings unchanged. */
    suspend fun updateLegacyMikroTik(
        host: String,
        creds: SshCreds,
        secrets: SectorSecrets,
        identity: String,
        ssid: String,
        wirelessPassword: String,
        frequency: String,
        channelWidth: String
    ) = withContext(Dispatchers.IO) {
        require(identity.toByteArray().size <= 64 && ssid.toByteArray().size <= 32)
        require(wirelessPassword.isEmpty() || wirelessPassword.length in 8..63)
        require(frequency.isEmpty() || frequency.toIntOrNull()?.let { it in 2300..7125 } == true)
        require(channelWidth in legacyChannelWidths || channelWidth.isEmpty())

        val wireless = listOf(
            "ssid" to ssid, "frequency" to frequency, "channel-width" to channelWidth
        ).filter { it.second.isNotEmpty() }
        val command = buildString {
            append(":local aps [/interface wireless find where disabled=no and mode=ap-bridge]; ")
            append(":if ([:len \$aps] != 1) do={ :error \"Exactly one enabled legacy AP is required\" }; ")
            if (wirelessPassword.isNotEmpty()) {
                append(":local profile [/interface wireless get \$aps security-profile]; ")
                append(":if (\$profile = \"default\" or [:len [/interface wireless find where security-profile=\$profile]] != 1) do={ :error \"The AP needs a dedicated security profile\" }; ")
                append("/interface wireless security-profiles set [find where name=\$profile] wpa2-pre-shared-key=")
                append(routerOsLiteral(wirelessPassword))
                append("; ")
            }
            if (wireless.isNotEmpty()) {
                append("/interface wireless set \$aps ")
                append(wireless.joinToString(" ") { (name, value) -> "$name=" + routerOsLiteral(value) })
                append("; ")
            }
            if (identity.isNotEmpty()) {
                append("/system identity set name=")
                append(routerOsLiteral(identity))
                append("; ")
            }
            append(":put \"ISP_SECTOR_UPDATED\"")
        }
        val output = exec(host, creds, secrets, command)
        check(output.lineSequence().any { it.trim() == "ISP_SECTOR_UPDATED" }) {
            tr("The sector did not confirm the update. Read its settings before retrying.")
        }
    }

    suspend fun changeMikroTikLogin(
        host: String, creds: SshCreds, secrets: SectorSecrets, password: String
    ): SshCreds = withContext(Dispatchers.IO) {
        require(password.length in 8..64 && password != creds.password)
        val updated = creds.copy(password = password)
        val command = "/user set [find where name=" + routerOsLiteral(creds.user) +
            "] password=" + routerOsLiteral(password)
        exec(host, creds, secrets, command)
        openSession(host, updated, secrets).disconnect()
        updated
    }

    val airOsChannelWidths = listOf("5", "8", "10", "20", "25", "30", "40", "50", "60", "80")

    suspend fun saveAirOsSector(
        host: String, creds: SshCreds, secrets: SectorSecrets,
        identity: String, ssid: String, password: String, frequency: String, width: String
    ) = withContext(Dispatchers.IO) {
        require(identity.isEmpty() || Regex("[A-Za-z0-9][A-Za-z0-9.-]{0,62}").matches(identity))
        require(ssid.isEmpty() || (ssid.isNotBlank() && ssid.toByteArray().size <= 32 && ssid.none(Char::isISOControl)))
        require(password.isEmpty() || (password.length in 8..63 && password.all { it.code in 32..126 }))
        require(frequency.isEmpty() || Regex("[0-9]{4}").matches(frequency) && frequency.toInt() in 2300..7125)
        require(width.isEmpty() || width in airOsChannelWidths)
        val changes = listOf(
            "resolv.host.1.name" to identity, "wireless.1.ssid" to ssid,
            "wpasupplicant.profile.1.psk" to password, "radio.1.freq" to frequency, "radio.1.chanbw" to width
        ).filter { it.second.isNotEmpty() }
        require(changes.isNotEmpty())
        val values = changes.joinToString(" ") { (key, value) ->
            "'" + (key + "=" + value).replace("'", "'\\''") + "'"
        }
        val command = """
            umask 077
            stage=${'$'}(mktemp -d /tmp/isp-sector.XXXXXX) || exit 1
            trap 'rm -rf "${'$'}stage"' EXIT
            printf '%s\n' $values > "${'$'}stage/changes" || exit 1
            awk '{
                key = substr(${'$'}0, 1, index(${'$'}0, "=") - 1)
                if (NR == FNR) { changes[key] = ${'$'}0; next }
                if (key in changes) { seen[key]++; print changes[key]; next }
                print
            } END {
                for (key in changes) if (seen[key] != 1) exit 1
            }' "${'$'}stage/changes" /tmp/system.cfg > "${'$'}stage/system.cfg" || exit 1
            mkdir /tmp/isp-sector-pending 2>/dev/null || { test -d /tmp/isp-sector-pending || exit 1; echo ISP_SECTOR_PENDING; exit 0; }
            cfgmtd -f "${'$'}stage/system.cfg" -w && echo ISP_SECTOR_SAVED
        """.trimIndent()
        val result = exec(host, creds, secrets, command).trim().lineSequence().lastOrNull()?.trim()
        when (result) {
            "ISP_SECTOR_PENDING" -> false
            "ISP_SECTOR_SAVED" -> true
            else -> error("Sector save was not confirmed")
        }
    }

    val legacyChannelWidths = listOf("20mhz", "20/40mhz-Ce", "20/40mhz-eC", "20/40/80mhz-Ceee")

    private fun routerOsLiteral(value: String): String =
        value.toByteArray(Charsets.UTF_8).joinToString(separator = "", prefix = "\"", postfix = "\"") {
            "\\" + (it.toInt() and 0xff).toString(16).padStart(2, '0').uppercase()
        }

    private fun kv(text: String): Map<String, String> {
        val m = mutableMapOf<String, String>()
        for (r in Regex("([A-Za-z0-9_.\\[\\]-]+)=([^,\\r\\n]*)").findAll(text)) m.putIfAbsent(r.groupValues[1], r.groupValues[2].trim())
        return m
    }

    private fun section(all: String, tag: String): String {
        val a = all.indexOf("##$tag")
        if (a < 0) return ""
        val s = all.indexOf('\n', a) + 1
        val e = all.indexOf("##", s).let { if (it < 0) all.length else it }
        return all.substring(s, e)
    }

    /** Two "cpu ..." lines of /proc/stat taken a second apart give the busy share. */
    private fun cpuPercent(text: String): Int? {
        val rows = text.lines().filter { it.startsWith("cpu") }.map { l ->
            l.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
        }.filter { it.size >= 4 }
        if (rows.size < 2) return null
        val total = rows[1].sum() - rows[0].sum()
        val idle = (rows[1][3] + rows[1].getOrElse(4) { 0 }) - (rows[0][3] + rows[0].getOrElse(4) { 0 })
        if (total <= 0) return null
        return (100.0 * (total - idle) / total).toInt().coerceIn(0, 100)
    }

    private fun ubiquiti(host: String, c: SshCreds, secrets: SectorSecrets): SectorReport {
        val out = exec(
            host, c, secrets,
            "echo '##MCA'; mca-status; echo '##STA'; wstalist; echo '##CFG'; cat /tmp/system.cfg; " +
                "echo '##UP'; cat /proc/uptime; echo '##CPU'; head -1 /proc/stat; sleep 1; head -1 /proc/stat"
        )
        val mca = kv(section(out, "MCA"))
        val cfg = kv(section(out, "CFG").replace('\n', ','))
        val stations = mutableListOf<Station>()
        try {
            val txt = section(out, "STA").trim()
            val arr = JSONArray(txt.substring(txt.indexOf('[')))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val remote = o.optJSONObject("remote")
                val rate = { k: String -> o.opt(k)?.toString().orEmpty() }
                stations += Station(
                    mac = o.optString("mac"),
                    name = o.optString("name").ifBlank { remote?.optString("hostname").orEmpty() },
                    ip = o.optString("lastip").ifBlank { remote?.optString("ipaddr").orEmpty().trim('[', ']', '"') },
                    signal = if (o.has("signal")) o.optInt("signal") else null,
                    ccq = if (o.has("ccq")) o.optInt("ccq") else null,
                    txRate = rate("tx"), rxRate = rate("rx"),
                    uptimeSec = o.optLong("uptime"),
                    distance = rate("distance"),
                    platform = remote?.optString("platform").orEmpty()
                )
            }
        } catch (e: Exception) {
            // No station list (client mode or a different firmware): the rest of the report is still useful.
        }
        val psk = cfg.entries.firstOrNull { it.key.endsWith(".psk") && it.value.isNotBlank() }?.value.orEmpty()
        val freq = mca["frequency"] ?: mca["freq"] ?: cfg["radio.1.freq"] ?: ""
        return SectorReport(
            time = System.currentTimeMillis(), vendor = "Ubiquiti",
            deviceName = mca["deviceName"] ?: cfg["resolv.host.1.name"] ?: "",
            ssid = mca["essid"] ?: cfg["wireless.1.ssid"] ?: "",
            password = psk,
            frequency = freq,
            channelWidth = mca["channelWidth"] ?: mca["chanbw"] ?: cfg["radio.1.chanbw"] ?: "",
            mode = mca["wlanOpmode"] ?: cfg["radio.1.mode"] ?: "",
            stations = stations,
            cpu = cpuPercent(section(out, "CPU")),
            uptimeSec = section(out, "UP").trim().substringBefore(" ").substringBefore(".").toLongOrNull() ?: 0
        )
    }

    private fun mikrotik(host: String, c: SshCreds, secrets: SectorSecrets): SectorReport {
        val out = exec(
            host, c, secrets,
            ":put \"##ID\"; /system identity print; " +
                ":put \"##WL\"; :do { /interface wireless print detail without-paging } on-error={ :do { /interface wifi print detail without-paging } on-error={} }; " +
                ":put \"##SEC\"; :do { /interface wireless security-profiles print detail without-paging } on-error={}; " +
                ":put \"##RES\"; /system resource print; " +
                ":put \"##REG\"; :do { /interface wireless registration-table print detail without-paging } on-error={ :do { /interface wifi registration-table print detail without-paging } on-error={} }"
        )
        val id = kv(section(out, "ID").replace("name:", "name="))
        val wl = kv(section(out, "WL").replace(Regex("\\s+(?=[a-z-]+=)"), ","))
        val sec = kv(section(out, "SEC").replace(Regex("\\s+(?=[a-z-]+=)"), ","))
        val regText = section(out, "REG")
        val stations = regText.split(Regex("\\n\\s*\\n|(?m)^\\s*\\d+\\s")).mapNotNull { block ->
            val m = kv(block.replace(Regex("\\s+(?=[a-z-]+=)"), ","))
            val mac = m["mac-address"] ?: return@mapNotNull null
            val sig = (m["signal-strength"] ?: m["signal"])?.let { Regex("-?\\d+").find(it)?.value?.toIntOrNull() }
            Station(
                mac, m["radio-name"] ?: m["comment"].orEmpty(), m["last-ip"].orEmpty(), sig,
                m["tx-ccq"]?.trim('%')?.toIntOrNull(), m["tx-rate"].orEmpty(), m["rx-rate"].orEmpty(),
                rosSeconds(m["uptime"].orEmpty()), "", m["interface"].orEmpty()
            )
        }
        return SectorReport(
            time = System.currentTimeMillis(), vendor = "MikroTik",
            deviceName = id["name"] ?: Regex("name:\\s*(\\S+)").find(section(out, "ID"))?.groupValues?.get(1).orEmpty(),
            ssid = wl["ssid"] ?: "",
            password = sec["wpa2-pre-shared-key"] ?: sec["wpa-pre-shared-key"] ?: sec["passphrase"] ?: "",
            frequency = wl["frequency"] ?: wl["channel.frequency"] ?: "",
            channelWidth = wl["channel-width"] ?: wl["channel.width"] ?: "",
            mode = wl["mode"] ?: "",
            stations = stations,
            cpu = Regex("cpu-load:\\s*(\\d+)").find(section(out, "RES"))?.groupValues?.get(1)?.toIntOrNull(),
            uptimeSec = rosSeconds(Regex("uptime:\\s*(\\S+)").find(section(out, "RES"))?.groupValues?.get(1).orEmpty())
        )
    }
}

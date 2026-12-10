package com.ispmanager.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

class RouterException(message: String) : Exception(message)

/**
 * Router certificates are usually self-signed. We accept the certificate the
 * first time (trust on first use), remember its SHA-256 fingerprint, and reject
 * the connection later if the certificate changes.
 */
class PinningTrustManager(private val pinned: String?) : X509TrustManager {
    @Volatile
    var seen: String? = null

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        val fp = fingerprint(chain[0])
        seen = fp
        if (pinned != null && !pinned.equals(fp, ignoreCase = true)) {
            throw CertificateException(
                tr("The router certificate changed. Test the connection again in the router settings to trust the new one.")
            )
        }
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    companion object {
        fun fingerprint(cert: X509Certificate): String =
            MessageDigest.getInstance("SHA-256").digest(cert.encoded)
                .joinToString(":") { "%02X".format(it) }
    }
}

/** Thin wrapper over the RouterOS v7 REST API (/rest). */
class RouterApi(private val conn: RouterConn) {
    private val trust = PinningTrustManager(conn.certFingerprint)
    private val base = "${if (conn.useHttps) "https" else "http"}://${conn.host}:${conn.port}/rest"

    val seenFingerprint: String? get() = trust.seen

    private val client: OkHttpClient = OkHttpClient.Builder().apply {
        connectTimeout(8, TimeUnit.SECONDS)
        readTimeout(20, TimeUnit.SECONDS)
        writeTimeout(20, TimeUnit.SECONDS)
        if (conn.useHttps) {
            val ctx = SSLContext.getInstance("TLS")
            ctx.init(null, arrayOf<TrustManager>(trust), null)
            sslSocketFactory(ctx.socketFactory, trust)
            hostnameVerifier { _, _ -> true }
        }
    }.build()

    private val json = "application/json".toMediaType()

    private suspend fun call(method: String, path: String, body: JSONObject? = null): String =
        withContext(Dispatchers.IO) {
            val requestBody = when {
                body != null -> body.toString().toRequestBody(json)
                method == "GET" || method == "DELETE" -> null
                else -> "{}".toRequestBody(json)
            }
            val request = Request.Builder()
                .url(base + path)
                .header("Authorization", Credentials.basic(conn.username, conn.password))
                .method(method, requestBody)
                .build()
            try {
                client.newCall(request).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    if (!response.isSuccessful) throw RouterException(errorText(response.code, text))
                    text
                }
            } catch (e: RouterException) {
                throw e
            } catch (e: IOException) {
                throw RouterException(tr("Cannot reach the router: %s", e.message ?: e.javaClass.simpleName))
            }
        }

    private fun errorText(code: Int, body: String): String {
        val detail = try {
            val o = JSONObject(body)
            o.optString("detail").ifBlank { o.optString("message") }
        } catch (e: Exception) {
            ""
        }
        return when (code) {
            401 -> tr("Wrong username or password (401).")
            403 -> tr("This user has no permission for that action (403).")
            else -> if (detail.isNotBlank()) tr("Router error %s: %s", code, detail) else tr("Router error %s.", code)
        }
    }

    private fun objects(text: String): List<JSONObject> {
        val arr = JSONArray(text)
        return (0 until arr.length()).map { arr.getJSONObject(it) }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    suspend fun systemSummary(): String {
        val o = JSONObject(call("GET", "/system/resource"))
        val board = o.optString("board-name", "RouterOS")
        val version = o.optString("version")
        val cpu = o.optString("cpu-load")
        return "$board · v$version · CPU $cpu%"
    }

    // ---- PPP secrets -------------------------------------------------------

    suspend fun listSecrets(): List<JSONObject> = objects(call("GET", "/ppp/secret"))

    /** Light version of the secret list for the background monitor (name + comment only). */
    suspend fun secretComments(): List<Pair<String, String>> =
        objects(call("GET", "/ppp/secret?.proplist=name,comment"))
            .map { it.optString("name") to it.optString("comment") }

    suspend fun listActive(): List<JSONObject> = objects(call("GET", "/ppp/active"))

    /** Devices in the router's ARP table that are not failed, with host names from the DHCP server when it has them. */
    suspend fun routerDevices(): List<RouterDevice> {
        val names = try {
            objects(call("GET", "/ip/dhcp-server/lease")).associate {
                CommentCodec.normalizeMac(it.optString("mac-address")) to it.optString("host-name")
            }
        } catch (e: Exception) {
            emptyMap()
        }
        val ports = try {
            objects(call("GET", "/interface/bridge/host")).associate {
                CommentCodec.normalizeMac(it.optString("mac-address")) to it.optString("on-interface")
            }
        } catch (e: Exception) {
            emptyMap()
        }
        return objects(call("GET", "/ip/arp"))
            .filter { it.optString("mac-address").isNotBlank() && !it.optString("status").equals("failed", true) && it.optString("invalid") != "true" }
            .map {
                val mac = CommentCodec.normalizeMac(it.optString("mac-address"))
                val iface = it.optString("interface")
                RouterDevice(it.optString("address"), mac, iface, names[mac].orEmpty(), it.optString("status"), ports[mac]?.takeIf { p -> p.isNotBlank() } ?: iface)
            }
            .distinctBy { it.mac + it.ip }
            .sortedBy { ipKey(it.ip) }
    }

    private fun ipKey(ip: String): Long = ip.split(".").fold(0L) { acc, p -> acc * 256 + (p.toLongOrNull() ?: 0) }

    suspend fun addSecret(name: String, password: String, profile: String, comment: String, disabled: Boolean) {
        val body = JSONObject()
            .put("name", name)
            .put("password", password)
            .put("profile", profile)
            .put("service", "pppoe")
            .put("comment", comment)
            .put("disabled", disabled.toString())
        call("PUT", "/ppp/secret", body)
    }

    suspend fun patchSecret(id: String, fields: Map<String, String>) {
        val body = JSONObject()
        fields.forEach { (k, v) -> body.put(k, v) }
        call("PATCH", "/ppp/secret/$id", body)
    }

    suspend fun deleteSecret(id: String) {
        call("DELETE", "/ppp/secret/$id")
    }

    /** Drops the live PPPoE session so the subscriber reconnects with new settings. */
    suspend fun kick(username: String) {
        for (o in objects(call("GET", "/ppp/active?name=${enc(username)}"))) {
            val id = o.optString(".id")
            if (id.isNotBlank()) call("DELETE", "/ppp/active/$id")
        }
    }

    // ---- Sectors (Netwatch) -----------------------------------------------

    suspend fun listSectors(): List<Sector> = objects(call("GET", "/tool/netwatch")).mapNotNull {
        val comment = it.optString("comment")
        if (!SectorCodec.isSector(comment)) null
        else SectorCodec.parse(
            id = it.optString(".id"),
            host = it.optString("host"),
            comment = comment,
            interval = it.optString("interval"),
            status = it.optString("status"),
            since = it.optString("since")
        )
    }

    suspend fun addSector(host: String, interval: String, comment: String) {
        val body = JSONObject()
            .put("host", host)
            .put("interval", interval)
            .put("timeout", "2s")
            .put("comment", comment)
        call("PUT", "/tool/netwatch", body)
    }

    suspend fun updateSector(id: String, host: String, interval: String, comment: String) {
        val body = JSONObject()
            .put("host", host)
            .put("interval", interval)
            .put("comment", comment)
        call("PATCH", "/tool/netwatch/$id", body)
    }

    suspend fun deleteSector(id: String) {
        call("DELETE", "/tool/netwatch/$id")
    }

    // ---- Netwatch: sectors and subscriber dishes ----------------------------

    /** One request for both kinds of Netwatch entries. */
    suspend fun watchLists(): Pair<List<Sector>, List<DishWatch>> {
        val sectors = mutableListOf<Sector>()
        val dishes = mutableListOf<DishWatch>()
        for (o in objects(call("GET", "/tool/netwatch"))) {
            val comment = o.optString("comment")
            if (SectorCodec.isSector(comment)) {
                SectorCodec.parse(
                    o.optString(".id"), o.optString("host"), comment,
                    o.optString("interval"), o.optString("status"), o.optString("since")
                )?.let { sectors += it }
            } else if (comment.startsWith("Dish |")) {
                dishes += DishWatch(
                    id = o.optString(".id"),
                    host = o.optString("host"),
                    user = comment.substringAfter("|").trim(),
                    status = o.optString("status"),
                    since = o.optString("since")
                )
            }
        }
        return sectors to dishes
    }

    suspend fun addDish(host: String, user: String) {
        val body = JSONObject()
            .put("host", host)
            .put("interval", "30s")
            .put("timeout", "2s")
            .put("comment", "Dish | $user")
        call("PUT", "/tool/netwatch", body)
    }

    suspend fun updateDish(id: String, host: String, user: String) {
        val body = JSONObject().put("host", host).put("comment", "Dish | $user")
        call("PATCH", "/tool/netwatch/$id", body)
    }

    suspend fun deleteDish(id: String) {
        call("DELETE", "/tool/netwatch/$id")
    }

    // ---- Ports and live traffic ---------------------------------------------

    private val portTypes = setOf("ether", "bridge", "bond", "vlan", "wg", "sfp")

    suspend fun listPorts(): List<Port> = objects(call("GET", "/interface"))
        .filter { it.optString("dynamic") != "true" && it.optString("type") in portTypes }
        .map {
            Port(
                name = it.optString("name"),
                type = it.optString("type"),
                running = it.optString("running") == "true",
                disabled = it.optString("disabled") == "true",
                comment = it.optString("comment")
            )
        }

    /** Link speed and duplex for ethernet ports. Returns name -> (rate, fullDuplex). */
    suspend fun ethernetStatus(names: List<String>): Map<String, Pair<String, Boolean?>> {
        if (names.isEmpty()) return emptyMap()
        val body = JSONObject().put("numbers", names.joinToString(",")).put("once", "")
        val out = mutableMapOf<String, Pair<String, Boolean?>>()
        for (o in objects(call("POST", "/interface/ethernet/monitor", body))) {
            val fd = o.optString("full-duplex")
            out[o.optString("name")] = o.optString("rate") to
                (if (fd.isEmpty()) null else fd == "true")
        }
        return out
    }

    /** Current rx/tx bits per second. Returns name -> (rx, tx). */
    suspend fun trafficNow(names: List<String>): Map<String, Pair<Long, Long>> {
        if (names.isEmpty()) return emptyMap()
        val body = JSONObject().put("interface", names.joinToString(",")).put("once", "")
        val out = mutableMapOf<String, Pair<Long, Long>>()
        for (o in objects(call("POST", "/interface/monitor-traffic", body))) {
            out[o.optString("name")] = (o.optString("rx-bits-per-second").toLongOrNull() ?: 0L) to
                (o.optString("tx-bits-per-second").toLongOrNull() ?: 0L)
        }
        return out
    }

    // ---- Ping from the router -----------------------------------------------

    suspend fun ping(address: String, count: Int = 4): PingResult {
        val body = JSONObject().put("address", address).put("count", count.toString())
        val rows = objects(call("POST", "/ping", body))
        val last = rows.lastOrNull() ?: return PingResult(null, 100, count, 0)
        val sent = last.optString("sent").toIntOrNull() ?: count
        val received = last.optString("received").toIntOrNull() ?: 0
        val loss = last.optString("packet-loss").toIntOrNull() ?: if (received == 0) 100 else 0
        val avg = parseRtt(last.optString("avg-rtt"))
        return PingResult(if (received == 0) null else (avg ?: 0.0), loss, sent, received)
    }

    /** RouterOS 7 writes durations like "2ms340us", "1s5ms" or "850us". Returns milliseconds. */
    private fun parseRtt(text: String): Double? {
        if (text.isBlank()) return null
        text.toDoubleOrNull()?.let { return it }
        var total = 0.0
        var found = false
        Regex("(\\d+(?:\\.\\d+)?)(ms|us|s)").findAll(text).forEach { m ->
            found = true
            val v = m.groupValues[1].toDouble()
            total += when (m.groupValues[2]) { "s" -> v * 1000; "ms" -> v; else -> v / 1000 }
        }
        return if (found) total else null
    }

    // ---- System --------------------------------------------------------------

    suspend fun resources(): ResourceInfo {
        val o = JSONObject(call("GET", "/system/resource"))
        val total = o.optString("total-memory").toLongOrNull() ?: 0L
        val free = o.optString("free-memory").toLongOrNull() ?: 0L
        val memPct = if (total > 0) (100 - free * 100 / total).toInt() else 0
        val hddTotal = o.optString("total-hdd-space").toLongOrNull() ?: 0L
        val hddFree = o.optString("free-hdd-space").toLongOrNull() ?: 0L
        val hddPct = if (hddTotal > 0) (100 - hddFree * 100 / hddTotal).toInt() else 0

        var temp: String? = null
        var volt: String? = null
        try {
            val text = call("GET", "/system/health")
            if (text.trim().startsWith("[")) {
                for (h in objects(text)) {
                    when (h.optString("name")) {
                        "cpu-temperature", "temperature" -> if (temp == null) temp = h.optString("value")
                        "voltage" -> if (volt == null) volt = h.optString("value")
                    }
                }
            } else {
                val h = JSONObject(text)
                temp = h.optString("cpu-temperature").ifBlank { h.optString("temperature") }.ifBlank { null }
                volt = h.optString("voltage").ifBlank { null }
            }
        } catch (e: Exception) {
            // Health sensors are not available on every router.
        }
        val identity = try {
            JSONObject(call("GET", "/system/identity")).optString("name")
        } catch (e: Exception) {
            ""
        }
        return ResourceInfo(
            identity = identity,
            board = o.optString("board-name"),
            version = o.optString("version"),
            cpu = o.optString("cpu-load").toIntOrNull() ?: 0,
            memUsedPercent = memPct,
            uptime = o.optString("uptime"),
            temperature = temp,
            voltage = volt,
            storageUsedPercent = hddPct
        )
    }

    /** The interface the default route leaves through (normally the WAN port). Null if unknown. */
    suspend fun defaultRouteInterface(): String? {
        val routes = objects(call("GET", "/ip/route?dst-address=0.0.0.0/0"))
        val best = routes.firstOrNull { it.optString("active") == "true" } ?: routes.firstOrNull() ?: return null
        val gw = best.optString("immediate-gw").ifBlank { best.optString("gateway") }
        return gw.substringAfter('%', "").ifBlank { null }
    }

    suspend fun createBackup(name: String) {
        call("POST", "/system/backup/save", JSONObject().put("name", name))
        call("POST", "/export", JSONObject().put("file", name))
    }

    suspend fun listBackupFiles(): List<RouterFile> = objects(call("GET", "/file"))
        .filter { val n = it.optString("name"); n.endsWith(".backup") || n.endsWith(".rsc") }
        .map {
            RouterFile(
                it.optString("name"),
                it.optString("size").toLongOrNull() ?: 0L,
                it.optString("creation-time"),
                it.optString(".id")
            )
        }
        .sortedByDescending { it.created }

    suspend fun deleteFile(id: String) {
        call("DELETE", "/file/" + enc(id))
    }

    private suspend fun findFile(name: String): JSONObject? =
        objects(call("GET", "/file?name=" + enc(name))).firstOrNull { it.optString("name") == name }

    /** Null means a successful lookup confirmed the file is absent. */
    suspend fun readFile(name: String): String? {
        val file = findFile(name) ?: return null
        val entry = JSONObject(call("GET", "/file/" + enc(file.getString(".id"))))
        return entry.opt("contents") as? String
            ?: throw RouterException(tr("Could not read the router file: %s", name))
    }

    suspend fun hotspotHtmlDirectory(): String {
        val profilesInUse = objects(call("GET", "/ip/hotspot"))
            .filter { it.optString("disabled") != "true" }
            .map { it.optString("profile", "default") }
            .toSet()
        if (profilesInUse.isEmpty()) throw RouterException(tr("No active hotspot server was found."))
        val profiles = objects(call("GET", "/ip/hotspot/profile")).associateBy { it.getString("name") }
        val directories = profilesInUse.map { name ->
            val profile = profiles[name] ?: throw RouterException(tr("Hotspot profile not found: %s", name))
            profile.optString("html-directory-override").ifBlank {
                profile.optString("html-directory").ifBlank { "hotspot" }
            }.trimEnd('/')
        }.toSet()
        return directories.singleOrNull()?.takeIf { it.isNotBlank() }
            ?: throw RouterException(tr("Active hotspot servers use different HTML directories."))
    }

    /** Creates or overwrites a file at [name] with [contents]. Throws [RouterException] on failure. */
    suspend fun writeFile(name: String, contents: String) {
        val id = findFile(name)?.getString(".id")
        val body = JSONObject().put("contents", contents)
        if (id == null) {
            call("PUT", "/file", body.put("name", name).put("type", "file"))
        } else {
            call("PATCH", "/file/" + enc(id), body)
        }
    }

    // ---- Usage counters, logs ------------------------------------------------

    /** PPPoE session byte counters: username -> (downloaded by subscriber, uploaded by subscriber). */
    suspend fun pppCounters(): Map<String, Pair<Long, Long>> {
        val out = mutableMapOf<String, Pair<Long, Long>>()
        for (o in objects(call("GET", "/interface?.proplist=name,rx-byte,tx-byte"))) {
            val name = o.optString("name")
            if (!name.startsWith("<pppoe-") || !name.endsWith(">")) continue
            val rx = o.optString("rx-byte").toLongOrNull() ?: 0L
            val tx = o.optString("tx-byte").toLongOrNull() ?: 0L
            // On the server side rx is what the subscriber uploads and tx what he downloads.
            out[name.removePrefix("<pppoe-").removeSuffix(">")] = tx to rx
        }
        return out
    }

    /** Names in /ppp/active (one per session, so a repeated name means two sessions). */
    suspend fun activeNames(): List<String> =
        objects(call("GET", "/ppp/active?.proplist=name")).map { it.optString("name") }

    /** Reads the router log and counts failed PPP logins and failed router logins. */
    suspend fun securityInfo(): SecurityInfo {
        val lines = objects(call("GET", "/log?.proplist=time,topics,message")).map { it.optString("message") }
        val ppp = mutableMapOf<String, Int>()
        val login = mutableMapOf<String, Int>()
        val userRe = Regex("user\\s+(\\S+)\\s+authentication failed", RegexOption.IGNORE_CASE)
        val ifaceRe = Regex("<pppoe-([^>]+)>.*authentication failed", RegexOption.IGNORE_CASE)
        val loginRe = Regex("login failure for user\\s+(\\S+)\\s+from\\s+(\\S+)\\s+via\\s+(\\S+)", RegexOption.IGNORE_CASE)
        for (m in lines) {
            val l = loginRe.find(m)
            if (l != null) {
                val key = l.groupValues[1] + " · " + l.groupValues[2] + " · " + l.groupValues[3]
                login[key] = (login[key] ?: 0) + 1
                continue
            }
            val u = userRe.find(m)?.groupValues?.get(1) ?: ifaceRe.find(m)?.groupValues?.get(1) ?: continue
            ppp[u] = (ppp[u] ?: 0) + 1
        }
        return SecurityInfo(
            ppp.entries.sortedByDescending { it.value }.map { it.key to it.value },
            login.entries.sortedByDescending { it.value }.map { it.key to it.value }
        )
    }

    // ---- PPP profiles ------------------------------------------------------

    // ---- hotspot (read-only status, bypass list) and DHCP alert --------------------------

    suspend fun hotspotInfo(): HotspotInfo {
        val servers = try {
            objects(call("GET", "/ip/hotspot")).map {
                HotspotServer(
                    it.optString(".id"), it.optString("name"), it.optString("interface"),
                    it.optString("profile"), it.optString("address-pool"), it.optString("disabled") == "true"
                )
            }
        } catch (e: RouterException) {
            emptyList()
        }
        val profiles = try { listHotspotProfiles() } catch (e: RouterException) { emptyList() }
        val users = try { objects(call("GET", "/ip/hotspot/user?.proplist=name")).size } catch (e: RouterException) { 0 }
        val active = try { objects(call("GET", "/ip/hotspot/active?.proplist=user")).size } catch (e: RouterException) { 0 }
        return HotspotInfo(servers, profiles, users, active)
    }

    suspend fun listHotspotProfiles(): List<HotspotProfile> = objects(call("GET", "/ip/hotspot/user/profile")).map {
        val comment = it.optString("comment")
        HotspotProfile(
            id = it.optString(".id"),
            name = it.optString("name"),
            rateLimit = it.optString("rate-limit"),
            sharedUsers = it.optString("shared-users"),
            price = priceOf(comment),
            extraComment = comment.split("|").map { t -> t.trim() }
                .filter { t -> t.isNotEmpty() && !t.lowercase().startsWith("price:") }.joinToString(" | "),
            onLogin = it.optString("on-login")
        )
    }

    suspend fun saveHotspotProfile(existingId: String?, name: String, rateLimit: String, sharedUsers: String) {
        val b = JSONObject().put("name", name)
        if (rateLimit.isNotBlank()) b.put("rate-limit", rateLimit)
        if (sharedUsers.isNotBlank()) b.put("shared-users", sharedUsers)
        if (existingId == null) call("PUT", "/ip/hotspot/user/profile", b) else call("PATCH", "/ip/hotspot/user/profile/$existingId", b)
    }

    suspend fun deleteHotspotProfile(id: String) {
        call("DELETE", "/ip/hotspot/user/profile/$id")
    }

    /** Adds this app's part to the profile's login script, keeping whatever script was already there. */
    suspend fun installLoginScript(profile: HotspotProfile) {
        call("PATCH", "/ip/hotspot/user/profile/${profile.id}", JSONObject().put("on-login", HotspotScripts.withOurs(profile.onLogin)))
    }

    suspend fun removeLoginScript(profile: HotspotProfile) {
        call("PATCH", "/ip/hotspot/user/profile/${profile.id}", JSONObject().put("on-login", HotspotScripts.strip(profile.onLogin)))
    }

    private suspend fun findId(path: String, name: String): String? =
        objects(call("GET", path + "?name=" + enc(name))).firstOrNull()?.optString(".id")

    suspend fun monitorInstalled(): Boolean =
        findId("/system/script", HotspotScripts.MONITOR) != null && findId("/system/scheduler", HotspotScripts.MONITOR) != null

    /** The script that ends expired cards, and the scheduler that runs it every minute. */
    suspend fun installMonitor() {
        val policy = "read,write,policy,test"
        val sid = findId("/system/script", HotspotScripts.MONITOR)
        val sb = JSONObject().put("name", HotspotScripts.MONITOR).put("source", HotspotScripts.MONITOR_SOURCE).put("policy", policy)
        if (sid == null) call("PUT", "/system/script", sb) else call("PATCH", "/system/script/$sid", sb)
        val cid = findId("/system/scheduler", HotspotScripts.MONITOR)
        val cb = JSONObject().put("name", HotspotScripts.MONITOR).put("on-event", HotspotScripts.MONITOR)
            .put("interval", "1m").put("policy", policy).put("start-time", "00:00:00")
        if (cid == null) call("PUT", "/system/scheduler", cb) else call("PATCH", "/system/scheduler/$cid", cb)
    }

    suspend fun removeMonitor() {
        findId("/system/scheduler", HotspotScripts.MONITOR)?.let { call("DELETE", "/system/scheduler/$it") }
        findId("/system/script", HotspotScripts.MONITOR)?.let { call("DELETE", "/system/script/$it") }
    }

    /**
     * Runs a small script on the router and reads what it wrote to the log. Returns the answers
     * (for example "ts=...", "cmp-ok", "find=0") without the token that tells them apart from other log lines.
     */
    suspend fun runSelfTest(): List<String> {
        val token = java.lang.Long.toString(System.currentTimeMillis() % 1_000_000L, 36)
        val name = "isp-selftest"
        findId("/system/script", name)?.let { call("DELETE", "/system/script/$it") }
        val created = JSONObject(call("PUT", "/system/script", JSONObject().put("name", name)
            .put("source", HotspotScripts.selfTest(token)).put("policy", "read,write,policy,test")))
        val id = created.optString(".id")
        try {
            call("POST", "/system/script/run", JSONObject().put("number", id.ifBlank { name }))
            kotlinx.coroutines.delay(1200)
            val prefix = "isp-test:$token:"
            return objects(call("GET", "/log?.proplist=message")).map { it.optString("message") }
                .filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }
        } finally {
            try { call("DELETE", "/system/script/${id.ifBlank { findId("/system/script", name).orEmpty() }}") } catch (e: Exception) { /* leave it */ }
        }
    }

    // ---- cards ---------------------------------------------------------------------------

    suspend fun listCards(): List<HotspotCard> =
        objects(call("GET", "/ip/hotspot/user?.proplist=.id,name,password,profile,email,comment,disabled,uptime"))
            .filter { CardCodec.isCard(it.optString("email")) }
            .map { toCard(it) }

    /** Name, profile and comment only: what the background monitor needs to notice first use and expiry. */
    suspend fun cardStates(): Map<String, Pair<String, CardState>> =
        objects(call("GET", "/ip/hotspot/user?.proplist=name,profile,email,comment"))
            .filter { CardCodec.isCard(it.optString("email")) }
            .associate {
                val t = CardCodec.tokens(it.optString("comment"))
                it.optString("name") to (it.optString("profile") to when {
                    "expired" in t -> CardState.EXPIRED
                    "first" in t -> CardState.USED
                    else -> CardState.NEW
                })
            }

    private fun toCard(o: JSONObject): HotspotCard {
        val comment = o.optString("comment")
        val t = CardCodec.tokens(comment)
        val d = CardCodec.details(o.optString("email"))
        return HotspotCard(
            id = o.optString(".id"), name = o.optString("name"), password = o.optString("password"),
            profile = o.optString("profile"), disabled = o.optString("disabled") == "true", comment = comment,
            validity = d.first, batch = d.second, price = d.third, firstAt = t["at"].orEmpty(),
            expired = "expired" in t, uptime = o.optString("uptime")
        )
    }

    suspend fun addCard(name: String, password: String, profile: String, validity: String, batch: String, price: String, limitUptime: String, limitBytes: String) {
        val b = JSONObject().put("name", name).put("profile", profile).put("email", CardCodec.encode(validity, batch, price))
        if (password.isNotEmpty()) b.put("password", password)
        if (limitUptime.isNotBlank()) b.put("limit-uptime", limitUptime)
        if (limitBytes.isNotBlank()) b.put("limit-bytes-total", limitBytes)
        call("PUT", "/ip/hotspot/user", b)
    }

    suspend fun hotspotUserNames(): Set<String> =
        objects(call("GET", "/ip/hotspot/user?.proplist=name")).map { it.optString("name") }.toSet()

    suspend fun deleteHotspotUser(id: String) {
        call("DELETE", "/ip/hotspot/user/$id")
    }

    suspend fun listBindings(): List<Binding> = objects(call("GET", "/ip/hotspot/ip-binding")).map {
        Binding(
            it.optString(".id"), it.optString("address"), CommentCodec.normalizeMac(it.optString("mac-address")),
            it.optString("server"), it.optString("type").ifBlank { "regular" }, it.optString("comment"),
            it.optString("disabled") == "true"
        )
    }

    /** Adds or changes a binding. Type "bypassed" lets the device skip the hotspot login. */
    suspend fun saveBinding(id: String?, address: String, mac: String, type: String, comment: String) {
        val body = JSONObject().put("type", type).put("comment", comment)
        if (address.isNotBlank()) body.put("address", address)
        if (mac.isNotBlank()) body.put("mac-address", mac)
        if (id == null) call("PUT", "/ip/hotspot/ip-binding", body) else call("PATCH", "/ip/hotspot/ip-binding/$id", body)
    }

    suspend fun deleteBinding(id: String) {
        call("DELETE", "/ip/hotspot/ip-binding/$id")
    }

    suspend fun bridgeNames(): List<String> = try {
        objects(call("GET", "/interface/bridge?.proplist=name")).map { it.optString("name") }
    } catch (e: RouterException) {
        emptyList()
    }

    private suspend fun interfaceMac(name: String): String =
        objects(call("GET", "/interface?name=" + enc(name))).firstOrNull()?.optString("mac-address").orEmpty()

    suspend fun listDhcpGuards(): List<DhcpGuard> = objects(call("GET", "/ip/dhcp-server/alert")).map {
        DhcpGuard(
            it.optString(".id"), it.optString("interface"), it.optString("valid-server"),
            it.optString("unknown-server").split(',', ' ').map { m -> m.trim() }.filter { m -> m.isNotBlank() }
                .map { m -> CommentCodec.normalizeMac(m) },
            it.optString("disabled") == "true"
        )
    }

    /** Starts watching [iface]. The router's own MAC on it is always valid, so its own DHCP server is not reported. */
    suspend fun addDhcpGuard(iface: String, extraValid: List<String>) {
        val own = interfaceMac(iface)
        val valid = (listOf(own) + extraValid).filter { it.isNotBlank() }.joinToString(",")
        val body = JSONObject().put("interface", iface).put("comment", "isp-app")
        if (valid.isNotBlank()) body.put("valid-server", valid)
        call("PUT", "/ip/dhcp-server/alert", body)
    }

    suspend fun deleteDhcpGuard(id: String) {
        call("DELETE", "/ip/dhcp-server/alert/$id")
    }

    /** Physical port of each MAC address, from the bridge host table. */
    suspend fun bridgePorts(): Map<String, String> = try {
        objects(call("GET", "/interface/bridge/host")).associate {
            CommentCodec.normalizeMac(it.optString("mac-address")) to it.optString("on-interface")
        }
    } catch (e: RouterException) {
        emptyMap()
    }

    /** Unknown DHCP servers reported by the alerts that are on right now, with their ports. */
    suspend fun rogueDhcp(): List<RogueDhcp> {
        val guards = try { listDhcpGuards() } catch (e: RouterException) { return emptyList() }
        val found = guards.filter { !it.disabled }.flatMap { g -> g.unknown.map { g.iface to it } }
        if (found.isEmpty()) return emptyList()
        val ports = bridgePorts()
        return found.distinct().map { (iface, mac) -> RogueDhcp(iface, mac, ports[mac].orEmpty()) }
    }

    suspend fun listProfiles(): List<Profile> = objects(call("GET", "/ppp/profile")).map {
        Profile(
            id = it.optString(".id"),
            name = it.optString("name"),
            rateLimit = it.optString("rate-limit"),
            localAddress = it.optString("local-address"),
            remoteAddress = it.optString("remote-address"),
            price = priceOf(it.optString("comment")),
            extraComment = it.optString("comment").split("|").map { t -> t.trim() }
                .filter { t -> t.isNotEmpty() && !t.lowercase().startsWith("price:") }.joinToString(" | ")
        )
    }

    private fun priceOf(comment: String): Double? =
        comment.split("|").map { it.trim() }.firstOrNull { it.lowercase().startsWith("price:") }
            ?.substringAfter(":")?.trim()?.toDoubleOrNull()

    private fun profileBody(p: Profile): JSONObject {
        val b = JSONObject().put("name", p.name).put("rate-limit", p.rateLimit)
        if (p.localAddress.isNotBlank()) b.put("local-address", p.localAddress)
        if (p.remoteAddress.isNotBlank()) b.put("remote-address", p.remoteAddress)
        val parts = listOfNotNull(p.extraComment.ifBlank { null }, p.price?.let { "price:" + CommentCodec.fmtFee(it) })
        b.put("comment", parts.joinToString(" | "))
        return b
    }

    suspend fun addProfile(p: Profile) {
        call("PUT", "/ppp/profile", profileBody(p))
    }

    suspend fun updateProfile(p: Profile) {
        call("PATCH", "/ppp/profile/${p.id}", profileBody(p))
    }

    suspend fun deleteProfile(id: String) {
        call("DELETE", "/ppp/profile/$id")
    }

    // ---- open speed (simple queues placed first with a 1G limit) ------------------

    suspend fun listFreeQueues(): List<FreeQueue> =
        objects(call("GET", "/queue/simple?.proplist=.id,name,target,time,disabled,comment"))
            .filter { it.optString("comment").startsWith("isp-free") }
            .map {
                FreeQueue(
                    it.optString(".id"), it.optString("name"), it.optString("target"),
                    it.optString("time"), it.optString("disabled") == "true"
                )
            }

    /** Creates or updates a queue and keeps new ones at the top of the list so they match first. */
    suspend fun saveFreeQueue(existingId: String?, name: String, target: String, time: String, disabled: Boolean) {
        val body = JSONObject()
            .put("name", name)
            .put("target", target)
            .put("max-limit", "1G/1G")
            .put("time", time)
            .put("disabled", disabled.toString())
            .put("comment", "isp-free")
        if (existingId != null) {
            call("PATCH", "/queue/simple/$existingId", body)
            return
        }
        try {
            call("POST", "/queue/simple/add", JSONObject(body.toString()).put("place-before", "0"))
        } catch (e: Exception) {
            // Empty queue list or an older build: add it normally, then try to move it first.
            call("PUT", "/queue/simple", body)
            try {
                val id = objects(call("GET", "/queue/simple?.proplist=.id,name")).first { it.optString("name") == name }.optString(".id")
                val first = objects(call("GET", "/queue/simple?.proplist=.id")).first().optString(".id")
                if (id != first) call("POST", "/queue/simple/move", JSONObject().put("numbers", id).put("destination", first))
            } catch (e2: Exception) {
                // Left where it is; the user can drag it up in WinBox.
            }
        }
    }

    suspend fun deleteQueue(id: String) {
        call("DELETE", "/queue/simple/$id")
    }
}

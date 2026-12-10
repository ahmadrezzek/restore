package com.ispmanager.app.data

/**
 * Builds the three RouterOS hotspot pages (login/status/logout) for a chosen
 * [HotspotSkin] and the account's [HotspotTemplateData]. Every page is a single
 * self-contained HTML document: no external fonts, scripts or images, since the
 * login page in particular is served before the subscriber has network access.
 *
 * RouterOS replaces its own `$(...)` placeholders in these files at serve time;
 * this engine never touches that syntax except to emit it verbatim.
 */

private const val ZWSP = "​"

/**
 * HTML-escapes [input] and then neutralizes any literal `$(` it may still
 * contain, so owner-entered free text can never be re-interpreted by RouterOS
 * as one of its own placeholders, nor break the surrounding HTML.
 */
fun escapeForHotspotPage(input: String): String {
    val htmlEscaped = input
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")
    return htmlEscaped.replace("\$(", "\$$ZWSP(")
}

private fun layoutClass(layout: SkinLayout): String = when (layout) {
    SkinLayout.CENTERED_CARD -> "layout-centered"
    SkinLayout.FULL_BLEED_BANNER -> "layout-banner"
    SkinLayout.SPLIT_PANEL -> "layout-split"
}

private fun sharedStyle(skin: HotspotSkin): String {
    val p = skin.palette
    return """
        <style>
            :root {
                --bg: ${p.bg}; --card: ${p.card}; --accent: ${p.accent}; --text: ${p.text}; --muted: ${p.muted};
            }
            * { box-sizing: border-box; }
            body {
                margin: 0; min-height: 100vh; background: var(--bg); color: var(--text);
                font-family: 'Tahoma', 'Segoe UI', sans-serif; direction: rtl;
                display: flex; align-items: center; justify-content: center; padding: 16px;
            }
            .page { width: 100%; max-width: 420px; }
            .card {
                background: var(--card); border-radius: 16px; padding: 24px 20px;
                box-shadow: 0 8px 24px rgba(0,0,0,0.18);
            }
            .layout-banner .card { border-top: 6px solid var(--accent); }
            .layout-split .card { border-right: 6px solid var(--accent); }
            .layout-centered .card { border: 1px solid var(--accent); }
            h1 { font-size: 20px; margin: 0 0 6px; color: var(--accent); text-align: center; }
            .welcome { font-size: 14px; color: var(--muted); text-align: center; margin: 0 0 18px; }
            label { display: block; font-size: 13px; color: var(--muted); margin: 14px 0 4px; }
            input[type=text], input[type=password] {
                width: 100%; padding: 12px; border-radius: 10px; border: 1px solid var(--muted);
                background: var(--bg); color: var(--text); font-size: 15px;
            }
            button, .btn {
                display: block; width: 100%; margin-top: 18px; padding: 13px; border: none; border-radius: 10px;
                background: var(--accent); color: var(--card); font-size: 15px; font-weight: bold;
                text-align: center; text-decoration: none; cursor: pointer;
            }
            .error { margin-top: 12px; padding: 10px; border-radius: 8px; background: #b91c1c22; color: #ef4444; font-size: 13px; text-align: center; }
            .error:empty { display: none; }
            .section { margin-top: 20px; padding-top: 16px; border-top: 1px solid var(--muted); }
            .section h2 { font-size: 14px; color: var(--muted); margin: 0 0 8px; }
            .pos-item, .admin-item { font-size: 13px; margin: 4px 0; }
            .pos-item .note { color: var(--muted); }
            .stat-row { display: flex; justify-content: space-between; font-size: 13px; margin: 6px 0; color: var(--muted); }
            .stat-row b { color: var(--text); }
        </style>
    """.trimIndent()
}

private fun shell(skin: HotspotSkin, title: String, body: String): String = """
    <!doctype html>
    <html dir="rtl" lang="ar">
    <head>
        <meta charset="utf-8">
        <title>${escapeForHotspotPage(title)}</title>
        ${sharedStyle(skin)}
    </head>
    <body class="${layoutClass(skin.layout)}">
        <div class="page">
            <div class="card">
                $body
            </div>
        </div>
    </body>
    </html>
""".trimIndent()

private fun posSection(data: HotspotTemplateData): String {
    if (data.pos.isEmpty()) return ""
    val items = data.pos.joinToString("") {
        val name = escapeForHotspotPage(it.name)
        val note = escapeForHotspotPage(it.note)
        val noteHtml = if (note.isNotBlank()) " <span class=\"note\">($note)</span>" else ""
        "<div class=\"pos-item\">$name$noteHtml</div>"
    }
    return """<div class="section"><h2>نقاط البيع</h2>$items</div>"""
}

private fun adminSection(data: HotspotTemplateData): String {
    if (data.adminNumbers.isEmpty()) return ""
    val items = data.adminNumbers.joinToString("") {
        val label = escapeForHotspotPage(it.label)
        val number = escapeForHotspotPage(it.number)
        val labelText = if (label.isBlank()) "" else "$label: "
        "<div class=\"admin-item\">$labelText$number</div>"
    }
    return """<div class="section"><h2>الإدارة والصيانة</h2>$items</div>"""
}

private fun networkHeader(data: HotspotTemplateData): String {
    val name = escapeForHotspotPage(data.networkName)
    val welcome = escapeForHotspotPage(data.welcome)
    val welcomeHtml = if (welcome.isNotBlank()) "<p class=\"welcome\">$welcome</p>" else ""
    return "<h1>$name</h1>$welcomeHtml"
}

/**
 * The MD5 implementation RouterOS's own CHAP hotspot login needs, written
 * from the RFC 1321 reference algorithm (standard K[]/S[] tables) rather than
 * adapted from any single vendor's file, and verified byte-for-byte against
 * known MD5 vectors before being embedded here.
 */
private const val MD5_JS = """
function hotspotMd5Bytes(byteStr) {
    var K = [
        0xd76aa478,0xe8c7b756,0x242070db,0xc1bdceee,0xf57c0faf,0x4787c62a,0xa8304613,0xfd469501,
        0x698098d8,0x8b44f7af,0xffff5bb1,0x895cd7be,0x6b901122,0xfd987193,0xa679438e,0x49b40821,
        0xf61e2562,0xc040b340,0x265e5a51,0xe9b6c7aa,0xd62f105d,0x02441453,0xd8a1e681,0xe7d3fbc8,
        0x21e1cde6,0xc33707d6,0xf4d50d87,0x455a14ed,0xa9e3e905,0xfcefa3f8,0x676f02d9,0x8d2a4c8a,
        0xfffa3942,0x8771f681,0x6d9d6122,0xfde5380c,0xa4beea44,0x4bdecfa9,0xf6bb4b60,0xbebfbc70,
        0x289b7ec6,0xeaa127fa,0xd4ef3085,0x04881d05,0xd9d4d039,0xe6db99e5,0x1fa27cf8,0xc4ac5665,
        0xf4292244,0x432aff97,0xab9423a7,0xfc93a039,0x655b59c3,0x8f0ccc92,0xffeff47d,0x85845dd1,
        0x6fa87e4f,0xfe2ce6e0,0xa3014314,0x4e0811a1,0xf7537e82,0xbd3af235,0x2ad7d2bb,0xeb86d391
    ];
    var S = [
        7,12,17,22,7,12,17,22,7,12,17,22,7,12,17,22,
        5,9,14,20,5,9,14,20,5,9,14,20,5,9,14,20,
        4,11,16,23,4,11,16,23,4,11,16,23,4,11,16,23,
        6,10,15,21,6,10,15,21,6,10,15,21,6,10,15,21
    ];
    function rotl(x, c) { return (x << c) | (x >>> (32 - c)); }
    var len = byteStr.length;
    var origLenBits = len * 8;
    var bytes = [];
    for (var i = 0; i < len; i++) bytes.push(byteStr.charCodeAt(i) & 0xff);
    bytes.push(0x80);
    while (bytes.length % 64 !== 56) bytes.push(0);
    var lenLow = origLenBits >>> 0;
    var lenHigh = Math.floor(origLenBits / 4294967296);
    for (var b = 0; b < 4; b++) bytes.push((lenLow >>> (8 * b)) & 0xff);
    for (var b2 = 0; b2 < 4; b2++) bytes.push((lenHigh >>> (8 * b2)) & 0xff);
    var a0 = 0x67452301, b0 = 0xefcdab89 | 0, c0 = 0x98badcfe | 0, d0 = 0x10325476;
    for (var chunkOfs = 0; chunkOfs < bytes.length; chunkOfs += 64) {
        var M = [];
        for (var j = 0; j < 16; j++) {
            M[j] = (bytes[chunkOfs + j*4]) | (bytes[chunkOfs + j*4+1] << 8) |
                   (bytes[chunkOfs + j*4+2] << 16) | (bytes[chunkOfs + j*4+3] << 24);
        }
        var A = a0, B = b0, C = c0, D = d0;
        for (var k = 0; k < 64; k++) {
            var F, g;
            if (k < 16) { F = (B & C) | (~B & D); g = k; }
            else if (k < 32) { F = (D & B) | (~D & C); g = (5*k + 1) % 16; }
            else if (k < 48) { F = B ^ C ^ D; g = (3*k + 5) % 16; }
            else { F = C ^ (B | ~D); g = (7*k) % 16; }
            F = (F + A + K[k] + M[g]) | 0;
            A = D; D = C; C = B;
            B = (B + rotl(F, S[k])) | 0;
        }
        a0 = (a0 + A) | 0; b0 = (b0 + B) | 0; c0 = (c0 + C) | 0; d0 = (d0 + D) | 0;
    }
    function toHexLE(n) {
        var bs = [n & 0xff, (n >>> 8) & 0xff, (n >>> 16) & 0xff, (n >>> 24) & 0xff];
        var s = '';
        for (var i2 = 0; i2 < 4; i2++) { var h = bs[i2].toString(16); s += (h.length < 2 ? '0' + h : h); }
        return s;
    }
    return toHexLE(a0) + toHexLE(b0) + toHexLE(c0) + toHexLE(d0);
}
function hotspotToByteString(str) { return unescape(encodeURIComponent(str)); }
function hotspotHexToByteString(hex) {
    var out = '';
    for (var i = 0; i < hex.length; i += 2) out += String.fromCharCode(parseInt(hex.substr(i, 2), 16));
    return out;
}
function hotspotDoLogin() {
    var f = document.forms['loginForm'];
    var chapId = document.getElementById('chapId').value;
    var chapChallenge = document.getElementById('chapChallenge').value;
    if (chapId) {
        var combined = hotspotHexToByteString(chapId) + hotspotToByteString(f.password.value) + hotspotHexToByteString(chapChallenge);
        f.password.value = hotspotMd5Bytes(combined);
    }
    return true;
}
window.addEventListener('DOMContentLoaded', function () {
    var err = document.querySelector('.error');
    if (err && err.textContent.trim() === '') err.style.display = 'none';
});
"""

fun buildLoginPage(skin: HotspotSkin, data: HotspotTemplateData): String {
    val body = """
        ${networkHeader(data)}
        <form name="loginForm" id="loginForm" action="${'$'}(link-login-only)" method="post" onsubmit="return hotspotDoLogin()">
            <input type="hidden" name="dst" value="${'$'}(dst)">
            <input type="hidden" name="popup" value="${'$'}(popup)">
            <input type="hidden" id="chapId" value="${'$'}(chap-id)">
            <input type="hidden" id="chapChallenge" value="${'$'}(chap-challenge)">
            <label for="username">اسم المستخدم</label>
            <input type="text" id="username" name="username" autocomplete="username" required>
            <label for="password">كلمة المرور</label>
            <input type="password" id="password" name="password" autocomplete="current-password" required>
            <button type="submit">دخول</button>
            <div class="error">${'$'}(error)</div>
        </form>
        ${posSection(data)}
        ${adminSection(data)}
        <script>$MD5_JS</script>
    """.trimIndent()
    return shell(skin, data.networkName.ifBlank { "الشبكة" }, body)
}

fun buildStatusPage(skin: HotspotSkin, data: HotspotTemplateData): String {
    val body = """
        ${networkHeader(data)}
        <div class="stat-row"><span>المستخدم</span><b>${'$'}(username)</b></div>
        <div class="stat-row"><span>الوقت المتبقي</span><b>${'$'}(session-time-left)</b></div>
        <div class="stat-row"><span>التنزيل</span><b>${'$'}(bytes-in-nice)</b></div>
        <div class="stat-row"><span>الرفع</span><b>${'$'}(bytes-out-nice)</b></div>
        <a class="btn" href="${'$'}(link-logout)">تسجيل الخروج</a>
        ${posSection(data)}
        ${adminSection(data)}
    """.trimIndent()
    return shell(skin, data.networkName.ifBlank { "الشبكة" }, body)
}

fun buildLogoutPage(skin: HotspotSkin, data: HotspotTemplateData): String {
    val body = """
        ${networkHeader(data)}
        <p class="welcome">شكراً لاستخدامك شبكتنا</p>
        <a class="btn" href="${'$'}(link-login)">تسجيل الدخول من جديد</a>
        ${adminSection(data)}
    """.trimIndent()
    return shell(skin, data.networkName.ifBlank { "الشبكة" }, body)
}


fun buildHotspotPages(skin: HotspotSkin, data: HotspotTemplateData): Map<String, String> = mapOf(
    "login.html" to buildLoginPage(skin, data),
    "status.html" to buildStatusPage(skin, data),
    "logout.html" to buildLogoutPage(skin, data)
)

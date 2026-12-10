package com.ispmanager.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HotspotPageEngineTest {

    @Test fun `escapes a literal dollar-paren so RouterOS cannot match it as its own placeholder`() {
        val out = escapeForHotspotPage("عرض خاص \$(500 ل.س)")
        assertFalse(out.contains("\$("))
        assertTrue(out.contains("500"))
    }

    @Test fun `escapes angle brackets and ampersand so markup cannot be injected`() {
        val out = escapeForHotspotPage("<script>&\"'")
        assertEquals("&lt;script&gt;&amp;&quot;&#39;", out)
    }

    @Test fun `leaves ordinary Arabic text untouched`() {
        assertEquals("شبكة الأمل - مرحباً بكم", escapeForHotspotPage("شبكة الأمل - مرحباً بكم"))
    }

    private val skin = HOTSPOT_SKINS.first()
    private val data = HotspotTemplateData(
        networkName = "شبكة الأمل", welcome = "أهلاً بك",
        pos = listOf(PosEntry("سوق النور", "مقابل الصيدلية")),
        adminNumbers = listOf(AdminNumber("صيانة", "0933000000")),
        skinId = skin.id
    )

    @Test fun `login page keeps every RouterOS placeholder the login form needs`() {
        val html = buildLoginPage(skin, data)
        for (token in listOf("\$(link-login-only)", "\$(error)", "\$(chap-id)", "\$(chap-challenge)")) {
            assertTrue("missing $token", html.contains(token))
        }
        assertTrue(html.contains("name=\"username\""))
        assertTrue(html.contains("name=\"password\""))
        assertTrue(html.contains("شبكة الأمل"))
    }

    @Test fun `status page keeps the session placeholders and the logout link`() {
        val html = buildStatusPage(skin, data)
        for (token in listOf("\$(username)", "\$(session-time-left)", "\$(bytes-in-nice)", "\$(bytes-out-nice)", "\$(link-logout)")) {
            assertTrue("missing $token", html.contains(token))
        }
    }

    @Test fun `logout page keeps the re-login link`() {
        assertTrue(buildLogoutPage(skin, data).contains("\$(link-login)"))
    }

    @Test fun `every skin produces a page containing that skin's accent color`() {
        HOTSPOT_SKINS.forEach { s ->
            assertTrue(buildLoginPage(s, data).contains(s.palette.accent))
        }
    }

    @Test fun `an unlabeled contact renders only the number`() {
        val html = buildLoginPage(skin, data.copy(adminNumbers = listOf(AdminNumber("", "0933000000"))))
        assertTrue(html.contains("""<div class="admin-item">0933000000</div>"""))
    }

    @Test fun `an empty point-of-sale list omits that section instead of rendering empty`() {
        val html = buildStatusPage(skin, data.copy(pos = emptyList()))
        assertFalse(html.contains("سوق النور"))
    }
}

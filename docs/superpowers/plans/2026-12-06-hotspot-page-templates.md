# Hotspot Login/Status/Logout Page Templates Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Let any ARAM-TEK account pick one of 20 finished visual "skins" and fill in four fields (network name, welcome message, points of sale, admin/maintenance numbers), then push the resulting `login.html` / `status.html` / `logout.html` to their own router's hotspot.

**Architecture:** One pure, framework-free template engine builds all three HTML pages from (skin, fields), sharing a single tested skeleton per page type across all 20 skins. A thin delivery layer pushes the three files to the router over the existing connection (RouterOS REST first, the app's existing jsch SSH/SFTP as fallback), after backing up whatever was there before. One new Compose screen (reached as a new tab inside the existing Hotspot screen) drives skin choice, field editing, a WebView live preview, and the push.

**Tech Stack:** Kotlin, Jetpack Compose, OkHttp (existing `RouterApi.kt`), jsch (existing `com.github.mwiede:jsch:0.2.20`), Android `WebView` (framework class, no new dependency), JUnit 4 (new test dependency, JVM-only, for the pure engine).

**Spec:** `docs/superpowers/specs/2026-12-06-hotspot-page-templates-design.md`

## Global Constraints

- The four fields are exactly: network name, welcome message, point-of-sale list (name + optional note each), admin/maintenance numbers (label + number each). No logo/image field.
- One `HotspotTemplateData` record per account (not per router); pushing to any router uses the same chosen skin and fields.
- RouterOS's own placeholders (`$(link-login-only)`, `$(username)`, `$(password)`, `$(dst)`, `$(popup)`, `$(session-time-left)`, `$(bytes-in-nice)`, `$(bytes-out-nice)`, `$(link-logout)`, `$(error)`, `$(chap-id)`, `$(chap-challenge)`) must appear byte-for-byte, unescaped, in the generated HTML.
- The login page supports both plain (PAP) and CHAP login, the same way RouterOS's own stock `login.html`/`md5.html` do.
- No external resources (fonts, scripts, images) in any generated page — everything inlined.
- All copy is Arabic by default, RTL, readable at phone width (~360–400px), using the existing `tr(...)`/`ArabicStrings.kt` localization pattern.
- Owner-entered free text must never be able to introduce a literal `$(` sequence or break the surrounding HTML/attribute structure (see Task 2's escaping rule).
- 20 skins are delivered together in one pass (no phased subset).

## Review Focus

- A welcome message or point-of-sale note containing the literal text `$(` — must not be re-interpreted by RouterOS as one of its own placeholders once served. (Task 2)
- A welcome message or admin-number label containing `<`, `>`, `&`, or `"` — must not break the page's HTML structure or the login form's fields. (Task 2)
- A hotspot profile using CHAP login (the common RouterOS default) — the generated login page must still authenticate, not just render. The JS is built in Task 2; only a real device log-in against a real router (Task 5, step 4) actually proves it.
- Pushing pages to a router that has no `login.html`/`status.html`/`logout.html` yet (a fresh hotspot setup) — must not crash when there is nothing to back up. `readFile` already returns `null` rather than throwing in that case (Task 3, step 1); the real-router check in Task 3, step 3 exercises this naturally on a hotspot that has never been customized before.
- An account with zero point-of-sale entries or zero admin numbers (both lists are optional, only network name is realistically always set) — the pages must render cleanly with that section simply omitted, not with an empty bullet or broken layout. (Task 2)

---

## Task 1: Data model, skin registry, and on-device storage

**Files:**
- Create: `app/src/main/java/com/ispmanager/app/data/HotspotTemplate.kt`
- Create: `app/src/main/java/com/ispmanager/app/data/HotspotSkins.kt`
- Modify: `app/build.gradle.kts` (add `testImplementation("junit:junit:4.13.2")`)

**Interfaces:**
- Produces (used by Tasks 2–4):
  - `data class PosEntry(val name: String, val note: String = "")`
  - `data class AdminNumber(val label: String, val number: String)`
  - `data class HotspotTemplateData(val networkName: String = "", val welcome: String = "", val pos: List<PosEntry> = emptyList(), val adminNumbers: List<AdminNumber> = emptyList(), val skinId: Int = 1)`
  - `enum class SkinLayout { CENTERED_CARD, FULL_BLEED_BANNER, SPLIT_PANEL }`
  - `data class SkinPalette(val bg: String, val card: String, val accent: String, val text: String, val muted: String)` (each a `"#RRGGBB"` string)
  - `data class HotspotSkin(val id: Int, val name: String, val palette: SkinPalette, val layout: SkinLayout)`
  - `val HOTSPOT_SKINS: List<HotspotSkin>` — exactly 20 entries, `id` 1..20, at least 5 of each `SkinLayout` value, no two skins sharing an identical `palette`.
  - `class HotspotTemplateStore(context: Context) { fun load(): HotspotTemplateData; fun save(data: HotspotTemplateData) }`, following the `SharedPreferences`-backed pattern already used by `CardTemplate.kt` (same file, `android.content.Context`), storing the record as one JSON blob under a single preference key.

- [ ] **Step 1: Add the JUnit dependency**

In `app/build.gradle.kts`, inside `dependencies { ... }`, add:
```kotlin
testImplementation("junit:junit:4.13.2")
```

- [ ] **Step 2: Create `HotspotTemplate.kt` with the data classes above**

`PosEntry`, `AdminNumber`, `HotspotTemplateData`, `SkinLayout`, `SkinPalette`, `HotspotSkin` exactly as specified in Interfaces. Give `HotspotTemplateData` a default (all-empty, `skinId = 1`) so a first-time account has a sensible value.

- [ ] **Step 3: Implement `HotspotTemplateStore` in the same file**

Serialize `HotspotTemplateData` to/from a single JSON string (one `org.json.JSONObject`, with `pos` and `adminNumbers` as nested `JSONArray`s), stored under `context.getSharedPreferences("hotspot_template", Context.MODE_PRIVATE)`. `load()` returns the default `HotspotTemplateData()` if nothing is stored yet or parsing fails.

- [ ] **Step 4: Create `HotspotSkins.kt` with `HOTSPOT_SKINS`**

Design 20 skins, each visually distinct from its neighbors (vary `palette` and `layout`). Example of the shape (the builder picks the actual 20 palettes/names):
```kotlin
val HOTSPOT_SKINS = listOf(
    HotspotSkin(1, "ليلي أزرق", SkinPalette("#0b1320", "#121b2b", "#4f8cff", "#e8edf5", "#8793a6"), SkinLayout.CENTERED_CARD),
    HotspotSkin(2, "شروق", SkinPalette("#fff7ed", "#ffffff", "#ea580c", "#1c1917", "#78716c"), SkinLayout.FULL_BLEED_BANNER),
    // ... 18 more, ids 3..20
)
```

- [ ] **Step 5: Manual verification**

Build the project (`./gradlew :app:compileDebugKotlin` or the project's normal build command) and confirm it compiles. `HOTSPOT_SKINS.size == 20` and `HOTSPOT_SKINS.map { it.id }.toSet().size == 20` can be checked in a quick scratch `main()` or the Task 2 test file's setup; no dedicated test is needed for this static list itself.

- [ ] **Step 6: Commit**

```bash
git add app/build.gradle.kts app/src/main/java/com/ispmanager/app/data/HotspotTemplate.kt app/src/main/java/com/ispmanager/app/data/HotspotSkins.kt
git commit -m "Add hotspot page template data model, 20 skins, and on-device storage"
```

---

## Task 2: Page engine — escaping and the three page builders

**Files:**
- Create: `app/src/main/java/com/ispmanager/app/data/HotspotPageEngine.kt`
- Test: `app/src/test/java/com/ispmanager/app/data/HotspotPageEngineTest.kt`

**Interfaces:**
- Consumes: `HotspotTemplateData`, `PosEntry`, `AdminNumber`, `HotspotSkin`, `SkinPalette`, `SkinLayout` (Task 1).
- Produces (used by Tasks 3–4):
  - `fun escapeForHotspotPage(input: String): String`
  - `fun buildLoginPage(skin: HotspotSkin, data: HotspotTemplateData): String`
  - `fun buildStatusPage(skin: HotspotSkin, data: HotspotTemplateData): String`
  - `fun buildLogoutPage(skin: HotspotSkin, data: HotspotTemplateData): String`

- [ ] **Step 1: Write the failing tests for `escapeForHotspotPage`**

```kotlin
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
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `./gradlew :app:testDebugUnitTest --tests "*HotspotPageEngineTest*"`
Expected: FAIL — `escapeForHotspotPage` is unresolved.

- [ ] **Step 3: Implement `escapeForHotspotPage(input: String): String` in `HotspotPageEngine.kt`**

Order matters: first HTML-escape `&`, `<`, `>`, `"`, `'` (in that order, `&` first) to their named/numeric entities (`&amp;`, `&lt;`, `&gt;`, `&quot;`, `&#39;`); then break up any literal `$(` left in the *escaped* text by inserting a zero-width space (`​`) between `$` and `(`, i.e. replace every `$(` with `$​(`. Doing the dollar-break after HTML-escaping is what keeps the assertion on "ordinary text" exact (no entities introduced where none are needed) while still neutralizing the RouterOS-placeholder risk.

- [ ] **Step 4: Run the tests to verify they pass**

Run: `./gradlew :app:testDebugUnitTest --tests "*HotspotPageEngineTest*"`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/ispmanager/app/data/HotspotPageEngine.kt app/src/test/java/com/ispmanager/app/data/HotspotPageEngineTest.kt
git commit -m "Add input-escaping for hotspot page templates"
```

- [ ] **Step 6: Write the failing tests for the three page builders**

```kotlin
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

@Test fun `an empty point-of-sale list omits that section instead of rendering empty`() {
    val html = buildStatusPage(skin, data.copy(pos = emptyList()))
    assertFalse(html.contains("سوق النور"))
}
```

- [ ] **Step 7: Run the tests to verify they fail**

Run: `./gradlew :app:testDebugUnitTest --tests "*HotspotPageEngineTest*"`
Expected: FAIL — the three `build*Page` functions are unresolved.

- [ ] **Step 8: Implement `buildLoginPage`, `buildStatusPage`, `buildLogoutPage` in `HotspotPageEngine.kt`**

Each returns one complete, self-contained HTML document string (`<!doctype html>...`), with the skin's `palette` colors inlined as CSS custom properties or literal values in a single `<style>` block (no external stylesheet), laid out per `skin.layout`, `dir="rtl" lang="ar"`, and a phone-width-first responsive layout (no fixed pixel widths over ~400px). All four `HotspotTemplateData` fields pass through `escapeForHotspotPage` before being written into the HTML. A list field (`pos`, `adminNumbers`) that is empty renders no heading/section for it at all.

`buildLoginPage` includes:
- A form posting to `$(link-login-only)` with hidden fields including `dst` = `$(dst)` and `popup` = `$(popup)`, and visible `username`/`password` inputs.
- `$(chap-id)`/`$(chap-challenge)` placed as hidden fields exactly as RouterOS's own stock `md5.html` does, plus that same small, well-known inline JavaScript (adapt it verbatim from the router's own default `md5.html`/`login.html` — it is already present on every RouterOS device and is the standard, safe reference implementation): on submit, if `$(chap-id)` is non-empty, compute `hexMD5(chapId + password + chapChallenge)` and submit that as the password instead of the plaintext one.
- `$(error)` rendered visibly when non-empty.

`buildStatusPage` shows `$(username)`, `$(session-time-left)`, `$(bytes-in-nice)`/`$(bytes-out-nice)`, and a `$(link-logout)` link/button, plus the network name/welcome/POS/admin-number fields.

`buildLogoutPage` shows a thank-you message plus a `$(link-login)` link to log in again, and the admin-number field (useful if the subscriber needs help right after disconnecting).

- [ ] **Step 9: Run the tests to verify they pass**

Run: `./gradlew :app:testDebugUnitTest --tests "*HotspotPageEngineTest*"`
Expected: PASS

- [ ] **Step 10: Commit**

```bash
git add app/src/main/java/com/ispmanager/app/data/HotspotPageEngine.kt app/src/test/java/com/ispmanager/app/data/HotspotPageEngineTest.kt
git commit -m "Build login/status/logout hotspot pages from skin and account data"
```

---

## Task 3: Delivery to the router (REST, with SSH/SFTP fallback) and backup-before-overwrite

**Files:**
- Create: `app/src/main/java/com/ispmanager/app/data/HotspotPagePush.kt`
- Modify: `app/src/main/java/com/ispmanager/app/data/RouterApi.kt` (add two methods)

**Interfaces:**
- Consumes: `RouterApi` (existing `call()` and `RouterConn`), `SshCreds`/`SectorSsh.exec` pattern from `data/SectorSsh.kt` and `data/DishSsh.kt` (existing).
- Produces (used by Task 4):
  - `RouterApi.readFile(name: String): String?` (null if the file does not exist)
  - `RouterApi.writeFile(name: String, contents: String)` (throws `RouterException` on failure)
  - `class HotspotPushException(message: String) : Exception(message)`
  - `object HotspotPush { suspend fun pushHotspotPages(api: RouterApi, conn: RouterConn, htmlDirectory: String, pages: Map<String, String>, sshCreds: SshCreds?): Map<String, String?> }` — `pages` keys are `"login.html"`, `"status.html"`, `"logout.html"`; the return value maps each of those same names to its previous contents (or `null` if it did not exist before), for the UI to offer "restore the previous pages" later if ever needed. Throws `HotspotPushException` only if **no** delivery mechanism worked for a given file; a partial success (e.g. 2 of 3 files written) still returns what did get backed up/written and the caller surfaces which file failed.

- [ ] **Step 1: Add `readFile`/`writeFile` to `RouterApi.kt`**

```kotlin
suspend fun readFile(name: String): String? = try {
    val obj = JSONObject(call("GET", "/file/" + enc(name)))
    obj.optString("contents").takeIf { obj.has("contents") }
} catch (e: RouterException) { null }

suspend fun writeFile(name: String, contents: String) {
    call("PUT", "/file/" + enc(name), JSONObject().put("contents", contents))
}
```
(`enc` is the existing URL-encoding helper already used by `deleteFile`.) Use `name = "$htmlDirectory/login.html"` etc. when calling these — do not special-case the subdirectory here; Step 3 below is where that gets proven against a real router.

- [ ] **Step 2: Implement the SSH/SFTP fallback and the public `pushHotspotPages` in `HotspotPagePush.kt`**

```kotlin
object HotspotPush {
    suspend fun pushHotspotPages(
        api: RouterApi, conn: RouterConn, htmlDirectory: String,
        pages: Map<String, String>, sshCreds: SshCreds?
    ): Map<String, String?> = withContext(Dispatchers.IO) {
        val previous = mutableMapOf<String, String?>()
        for ((name, contents) in pages) {
            val path = "$htmlDirectory/$name"
            previous[name] = api.readFile(path)
            var wrote = false
            try { api.writeFile(path, contents); wrote = true } catch (e: RouterException) { /* fall through to SSH */ }
            if (!wrote && sshCreds != null) {
                SectorSsh.exec(conn.host, sshCreds, null, sftpWriteCommand(path, contents))
                wrote = true
            }
            if (!wrote) throw HotspotPushException("Could not write $name to the router (tried REST${if (sshCreds != null) " and SSH" else ""}).")
        }
        previous
    }
}
```
Replace `sftpWriteCommand` with an actual SFTP put through jsch's `ChannelSftp` (open an `"sftp"` channel on the same session `SectorSsh.exec` builds internally — extract the session-building logic from `SectorSsh.exec` into a small shared `private fun session(host, creds): Session` if needed to avoid duplicating the cipher/kex/host-key-pinning setup) rather than a shell command, since a RouterOS SSH shell does not expose a Linux filesystem to pipe bytes into directly. This is the one piece of genuine new wiring the file-delivery constraint calls for; model it on `ChannelSftp.put(InputStream, path)` writing the UTF-8 bytes of `contents`.

- [ ] **Step 3: Confirm the REST path against a real router (feasibility check named in the spec)**

Manually run the app against the user's own router once `writeFile`/`readFile` exist, targeting a throwaway file inside the hotspot's `html-directory` (do this on a non-production router/profile first if possible, or on a copy of the directory name). Confirm whether `PUT /file/<htmlDirectory>%2Ftest.html` succeeds. If it fails specifically because of the subdirectory (not a credentials/network problem), swap the order in Step 2 so SSH/SFTP is tried first and REST is the fallback, and note the result as a one-line comment in `HotspotPagePush.kt` above `pushHotspotPages`.

- [ ] **Step 4: Commit**

```bash
git add app/src/main/java/com/ispmanager/app/data/RouterApi.kt app/src/main/java/com/ispmanager/app/data/HotspotPagePush.kt
git commit -m "Push hotspot pages to the router over REST, with SSH/SFTP fallback, keeping a backup of what was there"
```

---

## Task 4: ViewModel wiring

**Files:**
- Modify: `app/src/main/java/com/ispmanager/app/ui/AppViewModel.kt`

**Interfaces:**
- Consumes: `HotspotTemplateStore`, `HotspotTemplateData`, `HOTSPOT_SKINS`, `HotspotPageEngine.build*Page`, `HotspotPush.pushHotspotPages` (Tasks 1–3).
- Produces (used by Task 5):
  - `val hotspotTemplate: StateFlow<HotspotTemplateData>`
  - `fun saveHotspotTemplateLocally(data: HotspotTemplateData)` (store only, no router call)
  - `fun pushHotspotTemplate(data: HotspotTemplateData, onDone: (Result<Unit>) -> Unit)` (saves locally, builds the three pages, calls `HotspotPush.pushHotspotPages` via the existing `exec { a -> ... }`/router-connection helper already used elsewhere in this file, e.g. near `loadHotspot()`)

- [ ] **Step 1: Add the state flow and the two methods**

Follow the existing pattern in this file: a `MutableStateFlow` initialized from `HotspotTemplateStore(getApplication()).load()`, a save method that writes through the store and updates the flow, and a push method that reuses whatever existing helper this file uses to get the current `RouterConn`/`RouterApi` and SSH creds for the active router (the same helper `loadHotspot()` and `fetchSectorReport` use), then calls `HotspotPush.pushHotspotPages`, reporting success/`HotspotPushException` through `onDone`.

- [ ] **Step 2: Manual verification**

Build the project and confirm `AppViewModel` compiles with no unresolved references.

- [ ] **Step 3: Commit**

```bash
git add app/src/main/java/com/ispmanager/app/ui/AppViewModel.kt
git commit -m "Wire hotspot page templates into AppViewModel"
```

---

## Task 5: Screen — skin gallery, field editor, live preview, push

**Files:**
- Create: `app/src/main/java/com/ispmanager/app/ui/HotspotPagesScreen.kt`
- Modify: `app/src/main/java/com/ispmanager/app/ui/HotspotScreen.kt` (add a new tab)
- Modify: `app/src/main/java/com/ispmanager/app/data/ArabicStrings.kt` (add translations)

**Interfaces:**
- Consumes: `AppViewModel.hotspotTemplate`/`saveHotspotTemplateLocally`/`pushHotspotTemplate` (Task 4), `HOTSPOT_SKINS`, `HotspotPageEngine.buildLoginPage` (for the preview), `ConfirmDialog`/`SectionCard`/`PickerField`/`Bar`/`SegmentTabs` (existing, from `Components.kt`/`SectorsScreen.kt` usage patterns).
- Produces: `@Composable fun HotspotPagesScreen(vm: AppViewModel)` — no navigation params; it is one tab's content, matching how `CardsTab`/`BypassList`/`DhcpGuardTab` are plugged into `HotspotScreen`'s `when (shown)`.

- [ ] **Step 1: Add the "Pages" tab to `HotspotScreen.kt`**

In `HotspotScreen`, extend `tabs`/`labels` to include a 5th entry (only `when (hasHotspot)`, same guard as the existing tabs) labeled `tr("Pages")`, and extend the `when (shown)` to route to `HotspotPagesScreen(vm)`.

- [ ] **Step 2: Build `HotspotPagesScreen.kt`**

Three sections, following this app's existing `SectionCard`/`LazyColumn` conventions:
1. A skin gallery: a `LazyVerticalGrid` (or `LazyRow` of cards) of all 20 `HOTSPOT_SKINS`, each a small swatch showing `palette.bg`/`palette.accent`/`name`, selectable (updates `skinId` in a local draft state, not yet saved).
2. A field editor: text field for `networkName` and `welcome`, and two add/edit/remove list editors for `pos` (name + note) and `adminNumbers` (label + number), mirroring the add/edit/remove dialog pattern already used for `Binding`s in `HotspotScreen.kt`'s `BypassList`.
3. Actions: a "Preview" button that opens a dialog/full-screen containing an Android `WebView` with `loadDataWithBaseURL(null, buildLoginPage(selectedSkin, draftData), "text/html", "UTF-8", null)`; and a "Push to router" button that opens a `ConfirmDialog` (text explaining the previous pages will be kept, not deleted) and on confirm calls `vm.saveHotspotTemplateLocally(draft)` then `vm.pushHotspotTemplate(draft) { result -> /* show success or the HotspotPushException message via the screen's own message/snackbar pattern */ }`.

- [ ] **Step 3: Add Arabic strings**

Add every new user-facing string from Step 2 to `ArabicStrings.kt`'s map, following the existing `"English" to "العربية"` convention.

- [ ] **Step 4: Manual verification**

Build and run the debug app. Walk through: open Hotspot → Pages tab, pick a skin, fill all four fields including at least one POS entry and one admin number, open the preview and visually confirm it renders correctly at phone width with the typed text showing, confirm an empty POS/admin list renders with that section simply absent, push to a real test router/profile and confirm the three files land in its `html-directory`, and connect a test device to that hotspot to confirm login still works (this is the one step that directly proves the anti-goal was not violated). Repeat the connect-and-log-in check for at least one additional skin of each `SkinLayout` to catch anything a single skin's layout happens to hide.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/ispmanager/app/ui/HotspotPagesScreen.kt app/src/main/java/com/ispmanager/app/ui/HotspotScreen.kt app/src/main/java/com/ispmanager/app/data/ArabicStrings.kt
git commit -m "Add the hotspot page template screen: skin gallery, field editor, preview, push"
```

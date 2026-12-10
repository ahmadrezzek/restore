# Hotspot login/status/logout page templates

## Intent and why

Every ARAM-TEK network owner runs a MikroTik hotspot for prepaid-card
subscribers. Today the app manages hotspot *packages* (speed limits, card
expiry) but has nothing to do with the actual pages a subscriber's phone
shows when it joins the Wi-Fi: the login page, the "you are connected"
status page, and the logout page. Those pages currently come from
RouterOS's bare default templates (or whatever was hand-edited on the
router years ago) — generic, with no branding, no way to reach the owner
for support, and no mention of where to buy a new card.

The owner wants to pick a finished visual design and fill in his own
network's details, from inside the app, and have the three pages pushed
straight to his router — the same way the app already pushes other
router configuration.

## Goals

- A gallery of 20 distinct, finished visual designs ("skins") for the
  hotspot login/status/logout pages, selectable from the app.
- Four fields the owner fills in once and that appear, where relevant on
  each page: network name, a welcome message, a list of point-of-sale
  locations (where a subscriber buys/renews a card), and a list of
  admin/maintenance contact numbers.
- Every skin applied to every router keeps RouterOS's own hotspot
  working exactly as before: login still authenticates, status still
  shows the real session, logout still ends it.
- Each owner using the app designs and uploads only his own templates,
  for his own router(s). This is a per-account, self-service feature,
  not something only this one owner can use.
- Pages read correctly on a phone screen, in Arabic (RTL), and work
  inside a captive portal with no network access yet.

## Non-goals

- No logo/image upload in this first version (text and color only).
  Revisit if asked for later.
- No live WYSIWYG page builder — the 20 skins are fixed designs; the
  owner only fills in the four text fields, he does not move elements
  around or write CSS.
- No change to the hotspot *package* management already in
  `HotspotScreen.kt`/`HotspotCards.kt` (speed limits, card-expiry
  scripts, bypass list, DHCP guard) — this is a separate, additive
  feature.
- Not building `alogin.html`, `rlogin.html`, `md5.html`, `error.html`
  or other RouterOS template files in this pass — only the three the
  owner asked for: login, status, logout.

## Anti-goals (would make this a failure even if it "works")

- A skin that silently breaks RouterOS's hotspot variables (login stops
  authenticating, status shows blank/wrong data, logout doesn't end the
  session). This is the one failure mode that must never happen for any
  of the 20 skins.
- Pages that only look right on a desktop browser preview and break or
  overflow on an actual phone inside the captive portal webview.
- A design system so bespoke per-skin that fixing one bug later means
  touching 60 hand-written files instead of one shared template.

## Constraints

- **RouterOS hotspot templating.** The three files live under the
  hotspot server profile's `html-directory` (default `hotspot`) on the
  router: `login.html`, `status.html`, `logout.html`. RouterOS replaces
  `$(...)` placeholders at serve time (e.g. `$(link-login-only)`,
  `$(username)`, `$(session-time-left)`, `$(bytes-in-nice)`,
  `$(link-logout)`, `$(error)`, `$(chap-id)`, `$(chap-challenge)` for
  CHAP login forms). These placeholders, and the form field names
  RouterOS expects (`username`, `password`, `dst`, `popup`), must be
  preserved byte-for-byte in every skin regardless of its visual style.
- **Captive portal, no network yet.** The login page in particular is
  served before the subscriber has any internet access. No external
  fonts, CDN scripts, or remote images — everything (CSS, any small
  inline SVG icons) must be inlined in the file itself. Status/logout
  pages are served after login so are slightly less constrained, but
  for consistency and simplicity all three skins of a template stay
  fully self-contained.
- **Existing connection pattern.** The app already talks to the
  customer's own router directly (not through the hub/licensing
  server) via RouterOS's REST API (`RouterApi.kt`) for everything in
  the Hotspot/Sectors/Dishes screens. This feature follows the same
  pattern — no server-side work, no change to the licensing/hub
  server.
- **File delivery.** RouterOS REST API v7 supports writing a file's
  contents via `PUT /file/<name>`, which is the preferred way to place
  three small text files into the hotspot's html-directory. The
  Dish/Sector SSH code (`DishSsh.kt`/`SectorSsh.kt`) already carries a
  working SFTP-capable SSH client (jsch) as a fallback for routers or
  RouterOS versions where the REST file-write isn't available. The
  builder should try the REST path first against the owner's own
  router during implementation and keep the SSH/SFTP path only as a
  fallback if needed — this is a small, cheap feasibility check, not an
  open design question.
- **RTL and phone width.** All text is Arabic by default (the app is
  Arabic-first); every skin must read correctly right-to-left at phone
  width (~360–400px), matching the rest of the app's localization
  pattern (`tr(...)`/`ArabicStrings.kt`).

## Approaches considered

- **(A) 20 fully independent hand-authored designs** (60 standalone
  HTML files). Maximum visual distinctiveness per design, but any fix
  to the RouterOS-variable wiring or a phone-layout bug has to be
  re-applied 20 times, and correctness (anti-goal above) has to be
  re-verified 20 times.
- **(B) One shared template engine + 20 skins.** A single, well-tested
  HTML/CSS skeleton per page type (login/status/logout) handles the
  RouterOS variables, the form, and the responsive/RTL layout once.
  Each of the 20 "templates" is a skin: a palette, a type choice, and a
  small set of layout variants (e.g. centered card vs. full-bleed
  banner vs. split panel) layered on the shared skeleton via CSS custom
  properties and a few structural class toggles. The owner still picks
  from 20 visually distinct, finished options — the reuse is invisible
  to him. Bugs and RouterOS-variable correctness are fixed and verified
  once, not 20 times.

**Chosen: (B)**, confirmed by the user. Full set of 20 skins is to be
designed and delivered together, before any on-router testing (per the
user's explicit instruction — no phased rollout of a smaller first
batch).

## What's decided

- **Login method**: the shared login skeleton supports both plain
  (PAP) and RouterOS's CHAP login, the same way RouterOS's own stock
  `login.html`/`md5.html` do (the small, self-contained MD5
  challenge-response JS, keyed off whether `$(chap-id)` is present).
  This is decided now rather than guessed per owner, because which
  method a given hotspot profile uses is a per-router fact, not a
  product choice, and the anti-goal (login must never silently break)
  means the shared skeleton has to handle both regardless.
- **Input sanitization is in scope for the initial build, not a later
  pass.** Because all 20 skins share one engine, the four free-text
  fields (especially the welcome message and the point-of-sale/contact
  labels) are escaped before being baked into the pushed HTML, so owner
  text can never break RouterOS's own `$(...)` substitution or corrupt
  the page's HTML/form structure. One shared, tested escaping step,
  not per-skin.
- **REST file-write priority is conditional, not fixed.** The doc's
  "REST first, SSH/SFTP fallback" ordering assumed RouterOS's REST
  `PUT /file/<name>` can address a file inside the hotspot's
  `html-directory` subfolder. If, on checking a real router, it turns
  out REST can only write root-level files (not subdirectories), the
  SSH/SFTP (jsch) path becomes the primary delivery mechanism instead
  of a fallback. Either way the owner-facing behavior is identical;
  this only changes which internal path does the work.
- Fields (exactly these four, no more for v1): network name, welcome
  message, point-of-sale list (one or more entries: a name and
  optionally a short note, e.g. "Al-Noor Market — مقابل الصيدلية"),
  admin/maintenance numbers (one or more phone numbers, each optionally
  labeled, e.g. "صيانة", "استفسارات").
- 20 skins, approach (B), built as one shared engine + 20 skin
  definitions (palette + layout variant), all 20 delivered together.
- Self-service: any account can design/select/edit their own set and
  push it to their own router(s) from the app; this is not a one-off
  job done for a single owner.
- **One skin + one set of fields per account, applied to every router
  on that account.** A single `HotspotPageTemplate`-style record per
  account, not one per router. Pushing to a second or third router
  reuses the same chosen skin and fields; there is no per-router
  picker.
- No logo upload, no free-form CSS editing, in this version.
- Delivery to the router via the existing router connection
  (`RouterApi.kt`'s REST client preferred; the already-proven jsch
  SSH/SFTP path as fallback) — no hub/server involvement.

## What's left to the builder

- The exact on-device data model for the four fields and the chosen
  skin (new `HotspotPageTemplate`-style data class + storage; follows
  the existing pattern used for other router-attached settings in
  `AppViewModel.kt`).
- The new screen(s): a skin gallery (20 thumbnails/previews), a field
  editor, a live preview (rendered in-app, e.g. a WebView, before
  anything is pushed to the router), and a "push to router" action with
  a confirmation step — mirroring the confirm/preview patterns already
  used elsewhere in the app (e.g. `ConfirmDialog`, `AlertDialog` usage
  in `HotspotScreen.kt`).
- The 20 skins' actual palettes/layout variants (concrete design work,
  not an open product question — the builder designs these to be
  visually distinct from each other and consistent with the app's own
  "networking world" look wherever that doesn't conflict with needing
  broad, generic appeal for the owner's own end customers).
- Confirming, against a real router during implementation, whether REST
  `PUT /file/<name>` is available on the user's RouterOS version, and
  wiring the SSH/SFTP fallback only if it isn't.
- Keeping a copy of whatever `login.html`/`status.html`/`logout.html`
  existed before the first push (so a mistake can be undone), the same
  safety spirit as the existing stage/confirm/rollback pattern in
  `DishSsh.kt`, adapted to "push once, keep the previous files" since
  these pages don't need a connectivity-based rollback the way a
  wireless config change does.

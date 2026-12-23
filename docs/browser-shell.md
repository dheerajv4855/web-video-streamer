# Browser Shell (`:app-mobile`)

Phase 3 adds the WebView-based browser shell on top of the Phase 2 ad blocking
stack.

## Screens and navigation

- `BrowserApp` hosts a persistent `BrowserScreen` (so the WebView and tab state
  survive opening overlays) plus full-screen routes: tabs, history, bookmarks,
  downloads, cookies/site data, settings, and shields.
- `BrowserViewModel` (Android `ViewModel`) owns:
  - tab metadata (`BrowserTab` list + active tab),
  - persisted settings (`BrowserSettingsStore`),
  - history (`HistoryStore`, max 500 entries),
  - bookmarks (`BookmarksStore`),
  - downloads (`DownloadRepository`).

## Browser UI and WebView integration

- `BrowserScreen` builds a single `WebView` and wires:
  - `BrowserWebViewClient` (extends `AdBlockWebViewClient`): ad blocking
    interception, navigation guards, JS adblock bridge, page title/loading/error
    callbacks, history recording.
  - `BrowserWebChromeClient`: progress updates and fullscreen video custom
    views.
  - Download listener: forwards downloads to `DownloadWorker`.
  - CookieManager: accepts first- and third-party cookies for authenticated
    streams.
- Toolbar: back/forward/home/address field/stop-reload/bookmark star/menu.
  The address bar uses `AddressParser` (URL vs host vs search query with the
  selected `SearchEngine`).
- Tabs: `TabsScreen` lists open tabs with title/URL/private badge and supports
  new tab, new private tab, select, and close. Switching tabs saves/restores
  each tab's WebView `Bundle` state.
- Menu actions: new tab/private tab, find in page, share, desktop site toggle,
  download link, downloads, history, bookmarks, site shields, cookies/site
  data, clear current site's data, settings.
- Find in page: WebView `findAllAsync` + `FindListener` with next/prev and
  match count; cleared on close.
- Media playback: `WebChromeClient.onShowCustomView` renders video fullscreen
  in a black overlay with orientation lock (`SENSOR_LANDSCAPE`), keep-screen-on,
  hidden system bars, an exit button, and a PiP button. On Android 12+ PiP auto
  enter is enabled while fullscreen video is active; older versions enter PiP
  from `onUserLeaveHint`. Manifest declares `supportsPictureInPicture` and
  `configChanges` to avoid recreation on rotation/PiP.

## Private/incognito tabs

- Private tabs are flagged on `BrowserTab`; they are not written to history,
  and private tabs use the same WebView instance/profile.
- Closing the last private tab clears cookies, WebStorage, form data, and HTTP
  auth credentials via `SiteDataManager.clearPrivateBrowsingData()`.
- Limitation: because Android WebView exposes one shared cookie/storage profile
  per process, cookies are not isolated while normal and private tabs are open
  together; the cleanup happens when the private session ends.

## Downloads

- `DownloadWorker` (WorkManager `CoroutineWorker`) downloads direct links in a
  foreground dataSync service with a progress notification, following
  redirects and honoring the captured user agent.
- Files are stored in the app-specific external downloads directory
  (`getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)`), so no storage
  permission is needed on any supported API level. Duplicate names are suffixed
  with ` (1)`, etc.
- `DownloadRepository` exposes WorkManager state/progress as a `StateFlow` for
  `DownloadsScreen`; running/queued downloads can be cancelled.
- Downloads can be started from the WebView `DownloadListener`, the browser
  menu ("Download link"), or any triggered download event.

## Deep links

- Manifest registers `VIEW` filters for `http`/`https` (all web/m3u/m3u8/mpd
  links) and for playlist/media MIME types with `DEFAULT` + `BROWSABLE`.
- `MainActivity` is `singleTask`; `onCreate`/`onNewIntent` extract HTTP(S) URLs
  with `DeepLinkParser` into a Compose state; `BrowserApp` opens them in a new
  tab and returns to the browser route.

## Settings

- `SettingsScreen`:
  - Home page URL.
  - Search engine (DuckDuckGo/Google/Bing).
  - User agent mode: Default (device WebView), Desktop (desktop UA), Custom
    with a custom UA string; applied immediately and reloads the page on
    change.
  - Site settings list: per-site shields switch and clear-data action; links to
    Shields and Cookies & site data screens.
  - Ad blocking filter list controls (shared `FilterListsSection` with the
    Shields screen).

## Cookies and site data

- `SiteDataScreen` lists the current site and sites with saved shields
  settings, showing cookie counts and providing per-site **Clear data**
  (expires cookies for host/www/domain variants and deletes WebStorage origins
  for http/https/www) and **Clear all site data**.
- Cookies and storage are preserved by default across sessions so
  authenticated streams retain session cookies for upcoming cast/proxy phases.

## Tests

- `AddressParserTest` covers URL normalization, host detection, search query
  encoding, unsupported schemes, `about:` URLs, and deep-link parsing.

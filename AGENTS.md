# UpSlop: the contract

This file is the living contract for UpSlop. Read it before changing
anything. A change that goes against a decision starts as a new or amended
decision here (with the date and the reason), in the same change as the
code. Code comments cite decisions by number.

## Mission

A modern, native Android Reddit client that you connect with your own
Reddit API key. It shows the content of the subreddits you follow, with
satisfying motion and haptics, and nothing else: no ads, no
subscriptions, no tracking, no algorithmic feed.

## Module map

| Module | What it is |
|---|---|
| `reddit/` | Pure Kotlin JVM. OAuth (`OAuth`, `ClientConfig`, `TokenApi`), the API client (`RedditClient`, `RedditApi`), models, JSON parsing and media resolution (`Parse`), the merged feed (`MergedFeed`). No Android imports. |
| `app/.../data/` | `Auth` (accounts.json, sealed refresh tokens, 38), `Session` (one account's stores, 38), `SignInFlow`, `Following` (subscriptions + multis cache), `Interactions` (optimistic votes and saves), `PostCache` (memory), `ContentCache` (feeds and threads on disk, 29), `Unavailable` (skipped subscriptions, 4), `SettingsStore`, `ConfigBackup`. |
| `app/.../media/` | `Playback`: the one ExoPlayer, its cache, ownership rules and viewer speed. `SavePlan` (what saving means, DASH audio lookup, pure) and `Downloads` (fetch, join, write). |
| `app/.../security/` | `SecretBox` (Keystore AES-GCM). |
| `app/.../notify/` | Inbox alerts (33): `SystemInboxNotifier` and the periodic `InboxJob`. `InboxWatch` in `data/` holds the unread count and what was announced. |
| `app/.../ui/` | `Root` (Navigation 3 keys), `connect/`, `feed/` (feed screen, sheets), `post/` (cards, media, vote pill), `comments/`, `viewer/` (full-screen media, zoom), `markdown/`, `settings/`, `theme/`, `common/`, `you/` (Saved, History, Inbox, 33), `reply/` (34). |
| `docker/`, `Makefile` | The only supported build (decision 20). |

## Decisions

1. **Name, license, tone (2026-12-13).** UpSlop, AGPL-3.0-or-later from the
   first commit. Plain American English in the UI, no jargon in the main
   path, no em dashes.

2. **Bring your own key (2026-12-13).** UpSlop ships no Reddit client id.
   You create an "installed app" at reddit.com/prefs/apps and paste its
   client id on the Connect screen; it is stored on the phone and in the
   config backup (16). Changing the client id starts a new account
   record, because a grant belongs to the app that got it. Reddit has
   reviewed new API apps case by case since late 2025; existing apps keep
   working, which is the owner's situation.

3. **OAuth flow (2026-12-13).** Authorization code grant for installed
   apps (Basic auth with the client id and an empty secret),
   `duration=permanent`, opened in your browser through a Custom Tab
   (extras set by hand, no androidx.browser), never a WebView. The
   redirect is a custom scheme, default `upslop://auth`; any redirect that
   starts with `upslop://` may be entered (only our own scheme can come
   back to us). `MainActivity` is `singleTask` so the redirect returns to
   the window that started it. A pending sign-in stores a 32-byte random
   state nonce in `pending-sign-in.json`, single use, ten minutes; a
   redirect without that exact state (constant-time compare) is ignored
   silently. Every scope the roadmap needs through M3 is asked for once
   (`OAuth.SCOPES`), so later milestones do not send you back through the
   consent screen. A redirect registered for another app (for example
   `infinity://localhost`) cannot work: edit the app's redirect uri on
   Reddit.

4. **Your subreddits, merged on the phone (2026-12-13).** Home is the
   posts of what you follow and nothing else. Reddit's own front page
   mixes in recommendations, so UpSlop builds the feed from your
   subscription list: names are joined into `/r/a+b+c` paths (at most 80
   names and 1800 characters each; the real Reddit limit is unverified),
   each path is a listing, and several listings are merged by always
   taking the best head by the sort's key (hot score with Reddit's
   published formula, time, score). Each listing's own order is kept.
   The merged feed offers Hot, New and Top; Rising and Controversial
   have no comparable key across listings and are offered only on single
   subreddits and multireddits. Reddit's "home" and "popular" feeds may
   come later as separate, clearly named feeds (M4), never as the
   default. The subscription list is cached in `following.json`,
   refreshed when older than six hours or on pull to refresh; a failed
   refresh keeps the last good copy. Amended 2026-12-14 (owner report: home
   showed "Not found on Reddit."): Reddit fails a whole `/r/a+b+c`
   listing with 404 or 403 when one name in it is gone, private or
   banned, and subscriptions to such subreddits or to deleted accounts'
   profiles linger. A combined path that fails that way is split in
   halves and retried until each bad name stands alone (about
   2 * log2(n) extra requests per bad name); those are skipped and named
   in a dismissable card at the top of home. Amended again 2026-12-14
   (owner report: home slow to load): the skipped names are kept in
   `unavailable.json` (`noBackupFilesDir`) for a day, and forgotten at
   once when the subscription list changes, so the search isn't paid on
   every launch. The subscription list itself is refreshed beside the
   posts, never in front of them (only a list never fetched is waited
   for), so a change on Reddit shows on the next load. Rate limits,
   sign-in and server errors are never treated as a gone subreddit. Only
   when every name fails does home show the error. A single subreddit or
   a multireddit still shows Reddit's own answer. Amended 2026-12-15
   (decision 30): a listing that fails for a passing reason no longer
   fails home; the others show, with a note, and it is tried again on
   the next page or pull. Amended 2026-12-15 (decision 32): this merged
   feed is no longer the default home, only the "Merged" choice in
   Settings.

5. **Feeds and multireddits (2026-12-13).** The title of the home feed
   opens the feed sheet: your subreddits, your multireddits
   (`/api/multi/mine`) and every followed subreddit and profile, filtered
   as you type. A subreddit or multireddit opens as its own screen on top
   of home; home stays your merged feed. Every feed goes through
   `MergedFeed`; a single subreddit or multi is one path. Amended
   2026-12-15 (decision 32): home is the front page or the merged feed,
   as Settings say, and the sheet fetches the subscription list itself
   when nothing has yet.

6. **No DI framework; a pure Reddit module (2026-12-13).** `AppGraph` in
   the Application builds the long-lived objects once. Everything that
   speaks Reddit lives in `:reddit`, free of Android, tested on the plain
   JVM against MockWebServer.

7. **Navigation 3 (2026-12-13).** The back stack is plain state with
   typed, serializable keys; predictive back, per-entry ViewModels and
   saved scroll positions come from the entry decorators. Signing in
   resets the stack to home; signing out (or Reddit revoking the grant)
   resets it to Connect. Amended 2026-12-21 (decision 38): each account
   has its own back stack and ViewModel store; showing another account
   starts from its home and clears every screen of the one before.

8. **Latest Android only (2026-12-13).** minSdk = targetSdk = 37
   (Android 17), compileSdk 37.2. New platform and Compose APIs are used
   where they simplify code, without compat shims. Raising the floor
   needs no discussion; lowering it does.

9. **Security model (2026-12-13).**
   - The refresh token is sealed with AES-256-GCM under a non-exportable
     Keystore key (StrongBox when present, `setUnlockedDeviceRequired`),
     bound to the account id as associated data, in `account.json` in
     `noBackupFilesDir`. The access token lives in memory only and is
     refreshed under a lock. If the Keystore key is gone you sign in
     again; nothing falls back to plaintext. `toString` hides tokens.
     Amended 2026-12-21 (decision 37): the key works from the first
     unlock after a restart, not only while unlocked, and only a key that
     is truly gone ends a sign-in. Since decision 38 there is one sealed
     token per account, in `accounts.json`.
   - The client id is stored plainly: for an installed app it is an
     identifier, printed in every authorization URL.
   - API calls go only to `oauth.reddit.com` (checked per request), the
     token endpoint only to `www.reddit.com`. API redirects are never
     followed (Reddit answers a missing subreddit with one; a redirect
     could carry the bearer elsewhere). Media uses a separate client
     derived from the same pool: redirects allowed, never a token.
   - HTTPS only and the system trust store only
     (`network_security_config.xml`); no user CAs.
   - Permissions: `INTERNET` and `ACCESS_NETWORK_STATE` (metered check for
     autoplay). Media3's `WAKE_LOCK` is removed from the manifest; no
     storage permission (backups go through the system file picker,
     saved media through MediaStore or a folder you pick, 28). Amended
     2026-12-15 (decision 33): `POST_NOTIFICATIONS`, asked once at
     runtime, and `RECEIVE_BOOT_COMPLETED` (install time) for the inbox
     check; the app works fully without the first.
   - `allowBackup=false` and the extraction rules exclude everything.
   - No WebView anywhere. Markdown is never rendered as HTML (19).
   - Links leave the app only as http, https or mailto (`webUrl`, added
     2026-12-23): they come from strangers, and any other scheme could
     reach into another app.
   - Signing out revokes the refresh token at Reddit, best effort.

10. **Rate limits (2026-12-13).** `RedditClient` reads
    `x-ratelimit-remaining` and `-reset`; when the window is spent, calls
    wait for the reset instead of being refused. A 429 is shown as
    "slow down", never retried in a loop. The User-Agent follows Reddit's
    format: `android:<package>:v<version> (by /u/<name>)`. Amended
    2026-12-15 (decision 30): only waits of up to 30 seconds are waited
    out, with a countdown under the spinner; a longer one fails at once
    with the time it ends. A 429 marks the budget spent, so the next
    calls wait instead of hitting Reddit again.

11. **Card layout (2026-12-13).** The default (and for now only) layout
    is cards: media on top, inset 6 dp with concentric corners (card 20,
    media 14); then the meta line (subreddit icon and name, age, author,
    tags), the title, a text preview for self posts; then the actions:
    the vote pill (up, score, down), comments, save, share. Cards show
    media between 4:5 and 2.4:1; the viewer shows all of it.

12. **Media resolution (2026-12-13).** `Parse.media` decides once per
    post, in this order: gallery (`media_metadata` in `gallery_data`
    order, failed items skipped, animated items as mp4), Reddit video
    (HLS preferred, it carries audio; DASH and the mp4 fallback kept),
    `reddit_video_preview`, a gif's mp4 variant, imgur `.gifv` as `.mp4`,
    direct https `.mp4`, an image, a link with its preview, nothing. A
    crosspost without its own media uses its parent's. Redgifs,
    Streamable, imgur albums and YouTube are M3.

13. **Pictures (2026-12-13).** Coil 3 over the shared OkHttp (own
    dispatcher, no whole-call timeout since decision 30), 25% memory
    cache, 512 MB disk cache. Cards load the smallest Reddit preview at
    least as wide as the screen (two thirds with data saver), never the
    original. The viewer shows the card's copy at once (placeholder
    memory key) while loading the original at up to twice the screen
    size. NSFW posts are blurred (default), shown or hidden; spoilers are
    blurred by default; the first tap on a veil reveals, the next opens.

14. **Video (2026-12-13).** One ExoPlayer for the whole app, created on
    first use. Screens claim it with an owner name; claiming the video
    that is already loaded keeps its position (the feed hands a playing
    video to the viewer and back without a restart); releasing pauses
    only if the releaser still owns it. Muted playback never takes audio
    focus, so scrolling past a video does not pause your music. The feed
    plays the video card that is at least 60% visible and nearest the
    middle, per the autoplay setting (always, Wi-Fi only via the metered
    check, never). Feed videos loop. TextureView surfaces in cards and
    viewer: they clip to rounded corners and move with the shared
    element. 256 MB LRU video cache. Data saver caps adaptive video at
    1280 on the long side. The app pauses video when it leaves the
    screen. While a video plays or buffers toward playing, the window
    keeps the screen on (`FLAG_KEEP_SCREEN_ON`, no wake lock, so no
    permission); pausing, stopping or leaving clears it (2026-12-13: the
    screen used to dim and sleep mid-video). Amended 2026-12-14 (owner
    report: previews run muted, so opening one skipped its first
    seconds): opening a video in the viewer while its card was playing it
    muted starts it over, now with sound. A preview you were already
    hearing (unmuted on the card, or "Start muted" off), a video without
    sound and a gif continue where they were. The rule follows what you
    heard at the tap, not the setting, so unmuting a card by hand counts
    too. Decided once as the viewer opens.

15. **Look (2026-12-13).** Own palette, no Material You: quiet neutrals
    so media carries the color. Orange means up and is the brand,
    periwinkle means down, amber means saved, in every theme. Light,
    dark, or following the phone; optional true black for OLED, where
    every surface is #000 and cards get a hairline edge instead of a
    lighter fill. Figtree (OFL, bundled) for everything.

16. **Config backup (2026-12-13).** Settings are one `@Serializable`
    value; the backup is readable JSON (`upslop-config`, version 1) with
    the settings and your app's client id, saved and opened through the
    system file picker. It never holds a token. Import checks format,
    version and client id, caps the file at 256 KiB, and asks before
    replacing settings. On the Connect screen an import fills in the
    client id, so a new phone is one tap from signed in. What you follow
    lives on Reddit and comes back by itself.

17. **Motion and haptics (2026-12-13).** Springs everywhere,
    interruptible. Layout moves without bounce; only a tap's own reward
    (a vote arrow, the save mark) overshoots a little. The score rolls up
    or down to its new value. Pictures fly from card to viewer and back
    (shared elements); the viewer follows the finger on drag to dismiss
    and ticks when letting go will close it. Haptics have one vocabulary
    (`Haptics`): toggle on/off for votes and saves, segment tick for
    choices, threshold for gestures, confirm/reject for results. A
    setting turns them all off.

18. **Optimistic votes and saves (2026-12-13).** The tap changes the
    screen at once; the request follows; a failure puts it back with a
    message. Each thing has its own Compose state, so a vote recomposes
    one card. Rapid taps coalesce to the last wanted state. Archived and
    locked posts refuse votes with a reject haptic. Amended 2026-12-15
    (decision 30): fresh data from Reddit no longer clears a mark
    outright, because Reddit's reads lag behind its writes.

19. **Markdown and comments (2026-12-13).** Reddit Markdown parsed with
    commonmark (GFM tables, strikethrough) plus Reddit spoilers (`>!x!<`,
    tap to reveal) and superscript, in the ViewModel, off the main
    thread, once per comment, so rows have their final height on first
    layout. Nesting stops at 30 levels (2026-12-23): a line of a thousand
    ">" would otherwise overflow the stack. Drawn with our own composables, never HTML; pictures Reddit
    hosts for the text are drawn (22), other inline images become links. Reddit links (subreddits, posts, multireddits, redd.it)
    open inside UpSlop; others in your browser. Comments are a flattened
    tree with colored rails per depth; tapping a comment folds its
    thread; "N more replies" uses `/api/morechildren` (100 ids per call),
    "Continue this thread" refetches the parent's subtree.

20. **Containerized build (2026-12-13).** Docker + Makefile is the only
    supported build; CI runs the same Gradle tasks. Same stack as
    SlopBuddy: Kotlin 2.5, AGP 9.5, Compose BOM 2026.12, Navigation 3,
    Media3 1.11, Coil 3.6, JDK 21, Gradle 9.8 (SHA-pinned wrapper). Two
    build types only: debug (`.debug` id) for development, release (R8,
    own key) for daily use.

21. **No Google services, no telemetry (2026-12-13).** No Firebase, no
    Play Services, no analytics, no crash reporting. Works on GrapheneOS.
    Release builds strip `android.util.Log`.

22. **Pictures, gifs and emotes in comments (2026-12-13).** Comments and
    self posts carry `media_metadata`; `Parse.inlineMedia` keeps the
    finished items (`Image`, `AnimatedImage`) as `InlineMedia` by media
    id. The Markdown parser takes that map: `![gif](id)`, a link to a
    known preview.redd.it / i.redd.it upload, or such a bare link standing
    alone becomes a picture block that splits its paragraph; an emote
    (`emote|...`) is drawn at text size in the line. Unknown ids stay
    links. Picture blocks size from Reddit's numbers (at most 260 dp
    tall), so rows keep their final height on first layout. Gifs decode
    with Coil's platform `AnimatedImageDecoder` (coil-gif), not the one
    ExoPlayer (14), because a thread can hold several; data saver shows
    their still until opened. Tap opens `PictureKey`: the same viewer,
    zoom and drag to dismiss as post media, with only close and open in
    browser. Comments get the save button beside the vote pill (18).

23. **Next-thread button (2026-12-13).** A round button on the post page:
    tap scrolls to the next top-level comment below the top of the
    screen, a long press to the start of the thread you are in or the
    one above (then the post). Drag it anywhere; it stays where you let
    go on every post, stored as fractions of the free area (settings
    `jumpButtonX`/`Y`, default bottom right, 16 dp from the edges and
    above the navigation bar), so it keeps its corner when the phone
    turns. A setting turns it off. The list gets extra bottom room while
    it shows.

24. **License notices from the first commit (2026-12-13).** UpSlop is
    AGPL-3.0-or-later, Copyright (C) 2026 xblackbytesx. Every source file
    starts with an SPDX line and that copyright line (a test checks the
    Kotlin files). The app carries its own notices, as AGPL sections 5
    and 6 ask of a distributed binary: Settings > About shows the
    copyright, the license and that there is no warranty, with buttons
    for the source code (`Legal.SOURCE_URL`) and the Licenses screen.
    That screen repeats the full notice, opens the complete AGPL text, and
    lists every third-party component shipped in the APK with its license
    text and any NOTICE it requires (today only kotlinx.coroutines'). The
    texts live in `assets/licenses/`; `AGPL-3.0.txt` is a byte copy of
    `LICENSE`, guarded by a test. A dependency added to the APK gets an
    entry in `Legal.components` in the same change, and its license text
    if it is a new one. Only licenses compatible with AGPL-3.0 may ship
    (Apache-2.0, MIT, BSD, OFL for fonts, GPL-3.0, LGPL); anything else is
    a new decision first.

25. **Card picture shape (2026-12-14).** Owner request: cards of equal or
    capped height, as a setting with sensible presets only. Only the
    media is shaped, never the whole card: cutting a card would cut its
    title or buttons, and a card without media can't grow to match
    anyway. Presets (`CardMediaShape`): Natural (default, as decision 11:
    4:5 to 2.4:1), Capped (tall media cropped to a square, wide media
    unchanged, so no card fills the screen) and Equal (every picture,
    video and gallery 4:3, so cards line up). Media is cropped from the
    center to fill; gallery pages still fit whole inside the frame; link
    previews keep their 1.4:1 floor except in Equal. The post page always
    shows media at its natural shape, and the viewer shows all of it.
    Free-form sizes were left out on purpose: a ratio scales with the
    screen, a height in dp would not.

26. **Full screen (2026-12-14).** Owner request, on by default: the status
    bar is hidden for a little more room; the navigation bar stays, so
    gestures and the home handle work as everywhere else. A swipe down
    from the top shows the status bar for a moment
    (`BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE`). Top bars pad with
    `safeDrawing` (`TopBarInsets`), which keeps the camera cutout clear
    when the status bar is gone; with it shown nothing moves. The viewer
    hides both bars while its controls are hidden and puts back the app's
    choice when it closes (`applySystemBars`). A setting turns it off.

27. **Playback speed (2026-12-14).** Owner request: tiered speeds from
    very slow to very fast. Eight steps (`Playback.SPEEDS`): 0.25, 0.5,
    0.75, 1, 1.25, 1.5, 2 and 3x. Below a quarter the picture stutters
    and the sound is noise; above 3x speech can't be followed, so five a
    side would only add steps nobody picks. The speed is a pill in the
    viewer's video controls, beside the length; tapping it opens a row
    of all steps just above, and picking one closes it. Both are part of
    the chrome, so they hide and show with the other controls. The pill
    is filled whenever the speed isn't 1x, so a changed speed is never a
    surprise. Pitch stays natural (Media3's default). The speed belongs
    to the viewer for the session: the next video you open plays at it
    too; feed previews always play at 1x, and leaving the viewer puts
    the player back to 1x. Not a saved setting: a slow or fast speed is
    for one kind of clip, not a preference.

28. **Save media to the phone (2026-12-14).** Owner request, moved up from
    M3. A save button in the viewer's top bar (post media and comment
    pictures) saves what is on screen: a picture at its full size, a
    gallery's current item, a gif's mp4, a video. Reddit's own videos
    keep the sound in a separate file: the audio is found in the DASH
    playlist (highest bandwidth, https or relative only) and joined with
    the mp4 fallback through `MediaExtractor`/`MediaMuxer`, copying
    samples without re-encoding. Other mp4s (imgur, direct links) carry
    their own sound and are saved as they are. Default folder
    `Pictures/UpSlop` through MediaStore: no permission, and the gallery
    lists it. Settings > Downloads can pick any folder through Android's
    folder picker (a persisted grant on that folder only) and go back to
    the default. The pick lives in `noBackupFilesDir`, outside settings
    and config exports, because the grant belongs to this phone; if
    access is lost, the save goes to the default and says so. Saves run
    on the app scope (leaving the viewer doesn't cancel them), the
    button spins meanwhile, and a short message says where the file went
    or why it didn't. Names are `subreddit_postid` (plus `_n` in a
    gallery); a name already taken gets Android's own suffix.

29. **Feeds and threads on disk (2026-12-14).** Owner report: feeds slow
    to open, Reddit timing out with nothing on screen, API calls spent on
    the same posts again. What made it slow was waiting, not volume: no
    copy survived a launch, the subscription list was refetched in front
    of the posts, and skipped subscriptions were searched for again every
    launch (4). Deltas don't help: Reddit's limits count requests, not
    posts, and only the New sort can ask for "newer than".
    - `ContentCache` keeps the first 100 posts of every feed you open
      (per feed, sort and time range) and every thread you open (per
      comment sort), as gzipped JSON in `cacheDir/content`. The models in
      `:reddit` are `@Serializable` for this; a file that no longer reads
      (`VERSION` bump, cut-off write) is a miss and is deleted. Your
      local votes and saves are applied before a copy is written.
    - Opening shows the copy at once. Opened within two minutes of the
      last fetch (`FRESH_MS`), Reddit isn't asked at all. Older, the
      first page is fetched in the background: at the top of the list it
      takes the list's place; further down it waits behind a "New posts"
      pill (tap: the new posts on top, then what you had, no repeats),
      so nothing moves under your finger. Loading more under a cached
      list continues from Reddit past the posts already shown. A failed
      background fetch keeps the list and says so once. Threads refresh
      the same way, without the pill: comment rows are keyed, so the
      list keeps your place.
    - Rolling retention: feeds not opened for 7 days and threads for 3
      are dropped, then the least recently opened until it fits 30 MB;
      trimmed at launch and every 25 writes. Android may also empty the
      cache folder when storage runs low. Settings > Storage shows the
      size and clears it; signing out clears it.
    - Home asks without `sr_detail`; the icons come from your
      subscription list, so each answer is far smaller. Later pages take
      100 posts per request (one request covers up to 80 subreddits);
      the first takes 25 per listing (decision 30), which is all the
      first page can use.
    - No background prefetching: that would spend requests on feeds you
      may never open.

30. **Network resilience (2026-12-15).** Owner report: first loads of
    home and of new subreddits spun for a long time with no message and
    failed again and again until tried much later; votes and saves made
    on a card were gone when the post was opened.
    - Votes and saves: Reddit's reads lag seconds behind its writes, so
      the thread fetched on opening a post still said "not voted" and
      cleared the mark (18). Now a mark stays until Reddit's data agrees
      with it, or for 10 minutes after the tap (`HOLD_MS`), after which
      Reddit's answer wins (you may have changed it elsewhere).
    - Retries: `RedditClient` tries a call up to four times (pauses 1, 3
      and 7 seconds) when there's no connection, it times out, or Reddit
      answers 500, 502, 503 or 504. Safe to repeat are reads, and votes,
      saves and edits, which set a state. 404, 403,
      401 and 429 are never retried. A vote that still fails is put back
      with a message, as before. Amended 2026-12-15 (decision 34): a new
      comment or message is not safe to repeat, so it is sent once
      (`post(retry = false)`). Amended 2026-12-23: a token refresh that
      fails for a passing reason is retried like any call.
    - Timeouts are per attempt: connect 10 s, read 15 s, whole call 25 s.
    - Rate limit: see 10. The old rule waited out any reset, up to ten
      minutes, behind a silent spinner; the likely cause of "spins, then
      works later".
    - Saying so: `RedditClient.waiting` names the current wait; spinners
      on feeds, the load-more footer and threads show it ("Reddit is
      slow. Trying again (2 of 4)", the rate limit countdown, or after
      6 seconds "Still waiting for Reddit"). Settings > Storage shows the
      requests left in Reddit's window.
    - Home with one listing down (4): the other listings show, with a
      note; the failed one is tried once per page, not in a loop.
    - The first request on home asks 25 posts per listing (29).
    - Media has its own OkHttp dispatcher, so pictures and video never
      queue the API, and no whole-call timeout, so a long video can
      finish saving on a slow connection.

31. **Fit or fill in the viewer (2026-12-15).** Owner report: viewer videos
    looked cropped top and bottom, like CSS `cover`, and stayed cropped
    with the controls hidden. The layout already asked for fit, and
    Robolectric measurements confirm it fits every shape from 0.4 to
    16:9; the crop couldn't be reproduced without a decoder. So the page
    now sizes the video from the decoded picture
    (`PresentationState.videoSizeDp`) instead of Reddit's width and
    height, which only stand in until the first frame.
    - Fit is the default every time the viewer opens: the whole frame,
      black bars where the shapes differ.
    - Fill is asked for: an icon after the speed pill, or a double tap on
      the video. It covers the screen and crops the overflow (the poster
      too). It lasts while the viewer is open, so swiping to the next
      video keeps it; closing the viewer goes back to fit. Not a saved
      setting, for the same reason as speed (27).
    - Pictures keep fit plus pinch and double-tap zoom, which already
      does what fill would.
    - A double tap waits out the double-tap timeout before a single tap
      toggles the chrome, as on pictures.

32. **Home from Reddit's front page by default (2026-12-15).** Owner
    report: home still slow, the spinner running for a long time, while
    Infinity for Reddit feels instant. Infinity's home is Reddit's front
    page: one listing Reddit has already put together for the account.
    The merged home (4) waits for its slowest combined `/r/a+b+c` path,
    each up to 80 names that Reddit assembles on every request, plus
    retries (30) and, the first time, the subscription list. Decision 4
    avoided the front page because it was believed to mix in
    recommendations; that was never verified, and as far as known the
    API's front page holds only what you follow (recommendations are the
    official app's own feed). Not yet confirmed on the owner's account.
    - Settings > Content > Home: "Front page" (default) or "Merged". A
      setting, not an automatic fallback: switching sources behind your
      back would change what home holds without saying so, and a front
      page that fails usually means Reddit is failing the merged paths
      too.
    - The front page is `Feed.FrontPage`: one path (`/best`, `/hot`, ...)
      through `MergedFeed`, 25 posts a page with `sr_detail`, cached on
      its own key (29). It offers every sort plus Best, which only the
      front page has; subreddits and multis don't list Best. Its title is
      "Home"; the merged feed keeps "Your subreddits".
    - The subscription list still feeds the feeds sheet (5): the front
      page refreshes it beside the posts when stale, never in front of
      them, and the sheet fetches it on open when nothing has yet.
    - The merged feed is unchanged: Hot, New and Top across your
      subscriptions, skipped names, partial home.

33. **Saved, History and Inbox (2026-12-15).** Owner request: a page for
    saved posts, one for history, and an inbox with notifications for
    messages, replies and upvotes. All three are lists Reddit keeps for
    the account (scopes `history` and `privatemessages`, already asked
    for, 3), paged like a feed and never cached on the phone. They open
    from the feed sheet; the inbox also from a badged icon on home.
    - Saved: `/user/<you>/saved`, All, Posts or Comments (Reddit's `type`).
      Saved comments are cards with their post's title on top; a tap
      opens the thread at that comment.
    - History: the owner chose posts you voted on, which Reddit records
      itself (`/upvoted`, `/downvoted`), so votes from other apps show
      too. Reddit has no record of posts you only viewed.
    - Inbox: replies to your posts and comments, mentions and messages
      (`/message/inbox`, always `mark=false`). Opening an entry marks it
      read; "Mark all read" in the top bar. A reply or mention opens its
      thread at that comment with three parents (`PostKey.comment`,
      `context=3`), with "Show all comments" above; such a branch is
      never written to the thread cache (29). Messages expand in place.
      Replying is M2.
    - Upvotes: Reddit's API reports none. The owner chose scores without
      alerts: an inbox tab "Your scores" lists your posts and comments
      (`/user/<you>/overview`, newest first) with their current scores.
    - Notifications: no push exists for third-party apps and the phone
      has no Google services (21), so a platform `JobScheduler` job (no
      library) asks `/message/unread` about every 30 minutes with a
      network, while signed in and Settings > Inbox > "Notify me" is on
      (default). One notification, updated in place, names who and what;
      tapping it opens the inbox. `InboxWatch` remembers the last 300
      announced entries in `noBackupFilesDir/inbox.json`, so nothing is
      announced twice, and what the app already showed (badge, inbox
      page) is never announced later. Home refreshes the badge on resume,
      at most once in two minutes. The permission is asked once on home,
      again from Settings, which links to Android's notification settings
      when it's off. Signing out cancels the job and forgets the file.
    - Settings > Storage now says "Feeds and threads on this phone", so it
      isn't mistaken for Saved.

34. **Replies (2026-12-15).** Owner request: reply to comments and
    messages. `/api/comment` with the parent's full name answers a post
    (t3), a comment (t1) or a message (t4); scopes `submit` and
    `privatemessages` were asked for at sign-in (3).
    - Where: a reply icon on every comment, beside save, and in the
      post's action row (a top-level comment); on inbox entries from a
      person (replies, mentions, messages). Locked and archived threads
      show none.
    - The reply screen (`ReplyKey`): what you answer on top, your text
      with Write and Preview (our own Markdown, 19), Send in the top bar,
      Reddit's 10,000-character limit counted near the end. The draft is
      kept in memory per parent while the app runs: closing the screen
      keeps it, sending clears it.
    - Sent once: a new comment is not safe to repeat, so it is never
      retried (amends 30). Without a connection the error says nothing
      was sent; after a timeout or a 5xx it says the reply may have gone
      through and to check before sending again. Reddit's own refusal
      (rate limit, locked, deleted) is shown in its words. Amended
      2026-12-23: OkHttp resends a request itself when a reused
      connection breaks, so the comment is a one-shot body, which forbids
      that. "May have gone through" is said only once the request itself
      was on its way, not when the token could not be had. The send runs
      on the account's scope (38), so leaving mid-send never cuts a request Reddit
      may already have.
    - After sending: in a thread, your comment appears at once under its
      parent (on top for the post), the list scrolls to it, and it stays
      through refreshes that don't have it yet (Reddit's reads lag its
      writes, 30) for as long as the thread is open; the cached copy
      (29) includes it. From the inbox, the entry is marked read and
      "Reply sent" shows. The inbox isn't composed under the reply
      screen (Navigation 3 keeps only the top entry), so `Replies.last`
      holds the latest reply until it comes back.
    - Not yet: new messages and new posts (M2). Editing and deleting came
      with decision 35.

35. **Your comments, and anyone's profile (2026-12-15).** Owner request:
    edit and delete your own comments; tap a username to see that user's
    posts.
    - Edit and delete: your own comments (author is the signed-in name)
      get a "More" menu beside the vote pill, in threads, on your profile
      and in the inbox's "Your scores". Edit reuses the reply screen
      (`ReplyKey.edit`), starting from the comment's text, with its draft
      kept apart from a reply's; Save is off until the text changes.
      `/api/editusertext` returns the comment, which takes the old one's
      place, marked edited. Delete asks first (Reddit has no undo), then
      `/api/del`; like Reddit, a comment with replies stays as
      "[deleted]" so they keep their place, one without goes. Both set a
      state, so both are retried like a vote (30), unlike a new reply
      (34). Lists that aren't composed under the edit screen read
      `Replies.lastEdit` when they come back, as the inbox does for
      replies.
    - Profiles (`UserKey`): the author on cards, the post page and
      comments opens it, as do `/u/name` and `reddit.com/user/name` links
      (multireddit links still open the multi). Posts
      (`/user/<name>/submitted`, New, Hot or Top of all time; profiles
      sort with a `sort` parameter, not a path) and Comments
      (`/user/<name>/comments`, newest first) tabs, under a line with
      karma and the year the account was made (`/about`; left out if it
      fails, "suspended" when it is). "[deleted]" opens nothing.
    - Tapping a comment's author opens the profile; tapping anywhere else
      on the comment still folds its thread (19).
    - Mentions: `u/name` and `r/name` in comments and posts link as on
      Reddit (with or without the leading slash, not inside a word, a
      path or another link).

36. **Find and join subreddits, follow people (2026-12-15).** Owner
    request: search for subreddits and subscribe; follow a user so their
    posts show in home.
    - Search: typing in the feeds sheet (5) still filters what you
      follow, and after a 400 ms pause also asks Reddit
      (`/subreddits/search`, NSFW results only unless NSFW is hidden,
      13). Results not already listed show under "On Reddit" with
      members and a Join button; a tap opens the subreddit. Typing
      `u/name` offers that profile.
    - Join and leave: a pill button (`JoinButton`) on a subreddit's own
      feed and on search results; Follow on a profile (35), except your
      own. `/api/subscribe` (scope `subscribe`, asked for at sign-in, 3)
      with `sr_name`, where a person is `u_<name>`, as Reddit lists them.
      Joining sets a state, so it is retried like a vote (30). Leaving
      doesn't ask: joining again is one tap. On success `Following`
      changes its list (and `following.json`) at once, so the button,
      the sheet and the next home load agree without a refresh.
    - What following a person brings: Reddit's follow only adds what
      they post on their own profile to your front page, and most people
      post in subreddits. So home adds each followed person's whole post
      list (`/user/<name>/submitted`) as its own listing: merged home
      (4) in place of the `u_name` entry in `/r/a+b` paths, the front
      page (32) beside Reddit's listing, merged by the sort's key and
      without repeats. Profiles have no Best or Rising, so those ask for
      Hot. One request per followed person per page; a person whose
      account is gone is skipped and named like a gone subreddit (4).
      The front page knows who you follow from the kept list, so on a
      fresh install they join from the second load.
    - The feeds sheet lists followed people under "People"; they open
      the profile, not the profile-only feed.

37. **Sign-ins that last (2026-12-21).** Owner report: Reddit asked to
    approve the app again daily or several times a day. Cause, found in
    the code (not seen in a log): the refresh token was sealed under a
    Keystore key usable only while the phone is unlocked (9), the inbox
    check (33) runs every 30 minutes mostly while it is locked, and any
    failure to open the token was taken for a lost key, which signed you
    out. So every hour-old access token refreshed in your pocket ended
    the sign-in. Reddit's own refresh tokens (`duration=permanent`) do
    not expire.
    - The key (`upslop.secrets.v2`) drops `setUnlockedDeviceRequired`. It
      works from the first unlock after a restart, which is when the
      app's own files (credential-encrypted storage) can be read anyway;
      it is still non-exportable, in StrongBox or the TEE, and bound to
      the account. Tokens sealed under the v1 key open while the phone is
      unlocked and are sealed again under v2 at their next refresh.
    - `SecretBox` tells apart a key that is gone (missing, permanently
      invalidated, tag mismatch: sign in again) from one that refuses
      for now (locked v1 key, a Keystore hiccup: "Unlock your phone to
      reach Reddit.", the sign-in stays). Only Reddit's `invalid_grant`
      or a gone key ends a sign-in.
    - A refresh token Reddit rotates is sealed and kept, as before.

38. **More than one account (2026-12-21).** Owner request: two accounts in
    one app, quick to switch, content strictly apart: nothing of one
    shown while the other is in use. Saved media and settings are shared.
    - `accounts.json` lists the accounts (each its own client id,
      redirect, name and sealed token) and the one in use; 0.5.0's
      `account.json` becomes its first account, and its
      `following.json`, `inbox.json` and `unavailable.json` move into that
      account's folder (the old shared feed cache is dropped).
    - `Session` holds one account's stores: its own `RedditClient` (own
      token and rate limit), following, votes and saves, post cache,
      inbox, drafts, skipped subscriptions and the feed and thread cache,
      under `accounts/<id>/` in noBackupFilesDir and cacheDir. `AppGraph`
      builds it when the account in use changes; the old one is dropped
      from memory. A request keeps the token of the account that started
      it, so an answer for one account never lands in the other's.
    - Screens: each account has its own back stack and ViewModel store
      (`AccountScreens`); switching opens the other account's home and
      clears every screen of the one before. Playback stops; the other
      account's inbox notification is cleared. Only the account in use is
      checked for new messages.
    - Switching: "Accounts" at the top of the feeds sheet (tap the home
      title), one tap per account, or Settings > Accounts ("Use"). With
      more than one account, home's subtitle names the one in use.
    - Adding: "Add an account" signs in beside the account in use, which
      stays shown until Reddit sends the new one back; the result is said
      on home. Reddit signs in whoever the browser is signed in as, and
      UpSlop has no WebView of its own (9), so the tab asks the browser
      for ephemeral browsing (no cookies; browsers that don't know the
      extra ignore it). Signing in as an account already here keeps one
      entry and says how to sign in as the other.
    - Signing out (Settings, per account) revokes that account's token
      and deletes its folders; another signed-in account is shown next.
      An account whose sign-in Reddit ended stays listed, to sign in
      again; the Connect screen offers the other accounts meanwhile.
    - Amended 2026-12-23: a screen or job that outlives a suspension keeps
      the `Session` it started with (`val session = graph.session`) and
      never asks `AppGraph` again; a feed left by a switch used to save
      its posts in the other account's cache. Work that outlives a screen
      runs in `Session.scope`: a switch lets it finish, signing out ends
      it (`Session.end`) before the folders go, so nothing is written
      back. The data goes before Reddit is told, which may take a while.
      A check of an account no longer in use notifies nothing.

## Milestones

- **M1 Read (built 2026-12-13, device-untested).** Connect with your own
  key, merged home feed, subreddits, multireddits, sorts, cards, votes
  and saves, images, galleries, inline Reddit video and gifs, full-screen
  viewer with zoom and drag to dismiss, post page with comments and
  Markdown, light/dark/true black, settings, config backup and import.
- **M2 Take part.** Reply, edit and delete comments; submit posts; inbox
  with unread count; subscribe and unsubscribe; create and edit
  multireddits; saved and history lists; user profiles. (Saved, history
  as votes, the inbox with alerts and your scores came early, decision
  33; replying to posts, comments and messages, decision 34; editing
  and deleting your comments and user profiles, decision 35; joining
  subreddits and following people, decision 36.)
- **M3 Media breadth.** Redgifs, Streamable, imgur albums, YouTube handoff,
  picture in picture. (Saving media to the phone came early, decision 28.)
- **M4 Find and filter.** Search (subreddit search came early,
  decision 36); keyword, subreddit and flair filters;
  hide read posts; Reddit's home and popular feeds as opt-in extras.
- **M5 Polish and release.** Baseline profile module, more than one
  account (came early, decision 38), tablets and foldables, public
  GitHub release.

## Verification so far

- 2026-12-13: zoom in the viewer no longer turns black. Lifting the last
  finger while zoomed gave `calculateCentroid` no finger to average
  (`Offset.Unspecified`, NaN), and the NaN offset moved the picture out
  of sight; events without a centroid are now skipped and `snap` refuses
  non-finite values. Checked against the Compose 1.13 bytecode, not yet
  on the phone.

- 2026-12-23: full review (0.6.1). Each fix that a JVM test can reach has
  one that fails on 0.6.0. By reading only, not yet seen on a phone: the
  player touched from a background thread (data saver, account switch),
  viewer videos playing on after a swipe to a picture, feed autoplay with
  the "skipped" notice showing.

- `:reddit` tests (OAuth, tokens, client, parsing, merged feed) and app
  tests (startup and manifest, auth, config backup, links, and an
  end-to-end Robolectric screenshot test against `FakeReddit`) pass.
- Not yet verified on a phone or against real Reddit: the sign-in
  round trip, the subreddit-count limit of joined paths, HLS playback,
  shared element transitions, haptics feel.

## Working notes

- Tests: Robolectric with native graphics; Coil must use software bitmaps
  there (`allowHardware(false)`), or the render thread aborts.
- `ScreenshotTest` touches NIO buffers on the test thread first: when a
  Coil decode thread made Robolectric's first `java.nio` lookup, the JVM
  aborted ("Class not found: java/nio/ShortBuffer") about one run in
  four. Its `@After` also stops Coil, the graph scope and OkHttp. Test
  JVMs get a 2 GB heap.
- Release builds strip `android.util.Log` including `isLoggable`,
  `println` and `wtf`, so library logging goes too (check with dexdump).
- Use `waitForApp` (idle between checks), not `rule.waitUntil`, for state
  that needs main-thread work.
- Never commit, tag or push for the owner; hand over a commit message.

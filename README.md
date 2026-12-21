# UpSlop

A modern Reddit client for Android that you connect with your own API key.
Your subscriptions, beautifully, and nothing else.

## Features

- **Bring your own key.** Paste the client id of your own Reddit "installed
  app" and sign in through your browser. No key baked into the app, no
  recompiling after updates.
- **Opens instantly**: feeds and threads you've seen are kept on the phone
  and shown at once, then refreshed in the background with a "New posts"
  pill instead of a jumping list. Fewer API calls, and something to read
  when Reddit is slow.
- **Patient with Reddit**: slow or failed requests are retried and the
  wait is spelled out under the spinner; your votes and saves stick even
  when Reddit is slow to catch up.
- **Only what you follow.** Home is Reddit's front page, one quick request.
  Or switch to Merged in Settings: your subscriptions merged on the phone
  and sorted there, never anything Reddit picks for you.
- **Multireddits** and every subreddit you follow, one tap away.
- **Saved, History and Inbox.** Everything you saved, the posts you voted
  on, and replies, mentions and messages with a notification, checked
  in the background without Google services. Your posts' scores too.
- **Reply** to posts, comments and messages, with a Markdown preview.
  Drafts are kept until you send. Edit or delete your own comments.
- **Profiles.** Tap any username, or a u/name in a comment, for that
  user's posts and comments. Follow them and everything they post shows
  in your home feed.
- **More than one account.** Switch with one tap from the feeds list;
  each account keeps its own feeds, inbox, votes and history.
- **Find subreddits.** Search Reddit from the feeds list and join with
  one tap; leave from the subreddit's own page.
- **Cards** with media on top: pictures, galleries and video play inside
  the app, Reddit video and gifs inline in the feed.
- **Full-screen viewer** with pinch and double-tap zoom, gallery paging,
  video controls with playback speed (0.25x to 3x), fit or fill the
  screen (double tap), and drag to dismiss.
- **Save to your phone**: pictures, gifs and videos (with their sound), to
  Pictures/UpSlop or a folder you choose. No storage permission.
- **Full screen** by default, and card pictures at their natural shape,
  capped at square, or all the same.
- **Comments** with Markdown, spoilers, colored thread rails and tap to fold;
  pictures, gifs and emotes in the text; save a comment; a next-thread
  button you can drag anywhere.
- **Light, dark and true black** for OLED.
- **Smooth and tactile**: springs, shared element transitions, a rolling
  score and haptics that mean something.
- **Config backup**: export your settings and client id to a file, import
  it on a new phone.
- **No ads, no subscriptions, no tracking.** No Google services; works on
  GrapheneOS.

## Getting a Reddit client id

1. Signed in to Reddit, open https://www.reddit.com/prefs/apps.
2. Create an app of type **installed app** with redirect uri `upslop://auth`.
3. Copy the code under the app's name into UpSlop and press Connect.

An existing app works too: edit its redirect uri to `upslop://auth`.
Reddit reviews new API apps before they work (since late 2025).

## Building

Docker is the only requirement. The `Makefile` lists every target:

```
make test       # unit and screenshot tests
make keystore   # once: your release signing key
make release    # build-output/upslop-release.apk
```

Requires Android 17 (API 37). The design and its decisions live in
[AGENTS.md](AGENTS.md).

## License

UpSlop, a Reddit client for Android that you connect with your own API key.
Copyright (C) 2026 xblackbytesx

This program is free software: you can redistribute it and/or modify it under
the terms of the GNU Affero General Public License as published by the Free
Software Foundation, either version 3 of the License, or (at your option) any
later version. It is distributed WITHOUT ANY WARRANTY. See [LICENSE](LICENSE).

Built on:

- Android Jetpack (Compose, Material 3, Navigation 3, Lifecycle), Media3
  ExoPlayer, Accompanist and Guava (Apache-2.0)
- Kotlin, kotlinx.coroutines and kotlinx.serialization by JetBrains (Apache-2.0)
- OkHttp and Okio by Square, and Coil (Apache-2.0)
- [commonmark-java](https://github.com/commonmark/commonmark-java) (BSD-2-Clause)
- [Figtree](https://github.com/erikdkennedy/figtree) font (SIL Open Font License 1.1)

The app shows these notices and the full license texts under Settings >
About > Licenses.

UpSlop is not affiliated with or endorsed by Reddit, Inc. Reddit is a trademark
of Reddit, Inc.

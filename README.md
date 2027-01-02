# TV Launcher

A custom home screen for Jon's Google TV devices (TCL 65C835K, Thomson Streaming Box 270, Nebula Mars 3 Air).

- Kotlin + Jetpack Compose, one APK for every device (Android 11+).
- Every push to `main` is built by GitHub Actions into a signed APK (see the **Actions** tab → latest run → `tv-launcher-apk`).
- The signing key lives in the repository's secrets and in a backup on Jon's Mac. It is never committed here.

## Version 0.1
- Big clock and date over a wallpaper that changes with the time of day: landscape photos from Unsplash (needs an Unsplash access key, sent from the Mac with `scripts/set-keys.sh`), or a drawn landscape until then.
- App dock: Stremio, YouTube, Netflix, iPlayer (whichever are installed), All apps, Settings.
- All apps grid.
- Shows up as a normal app too, so it can be tried before it becomes the home screen.

Design: "TV Launcher – Design Directions" canvas, revision 3.

## Self-update (0.1.19)
- After each build, GitHub Actions publishes the APK and `latest.json` to **tv.buildlog.fyi** (a static-files Cloudflare Worker, config in `updates/wrangler.jsonc`). Needs the repository secrets `CLOUDFLARE_API_TOKEN` and `CLOUDFLARE_ACCOUNT_ID`; without them the step is skipped.
- The launcher checks at most every 6 hours. When a newer build is there, "Update ready" shows bottom right and a gold dot on the shelf's Settings tile; Settings → Updates downloads it, checks the SHA-256, package name and signing key, and Android asks for one press of Install.
- The first time, Android may ask to allow installs from TV Launcher (or from the Mac: `adb shell appops set uk.jon.launcher REQUEST_INSTALL_PACKAGES allow`).

## Tonight
Choosing what to watch, with everyone in the room. The same idea as the Tonight page in Multi-Story, rebuilt for a remote.
- **Pick:** hold OK (or press Menu) on a film or series tile on the home screen, in Search or in See more, or use "Add to Tonight" on a details page. Up to five; a number on the tile shows it's picked. The list is kept on the device for 18 hours.
- **Doors:** Apps → Tonight. The door you're on opens wider, OK fills the screen, Back returns to the doors. Hold OK on a door to take it off the list.
- **Vote:** side by side with the scores. Each person presses OK on one and passes the remote. A tie can be voted on again or left to the TV. The winner opens in Stremio.
- **From Multi-Story:** "Send to TV" there replaces the list here, and opens the doors if the home screen is showing. Each TV makes its own code (Apps → Tonight, or Settings), typed into Multi-Story once; it can only read the sent list (`TvLink.kt`).
- Stills and finer genres come from TMDB (`TonightLogic.kt` holds the genre list, the same as Multi-Story's). Letterboxd averages and friends' ratings come from the Stremboxd add-on in the Stremio account when it's set up to give them. Its address and answers are private: only the scores are saved, and neither is logged.
- Tests: `app/src/test` presses the remote through these screens. They run on branches named `check/…`, which build without publishing.
- Code: `Tonight.kt` (the list and the data), `TonightScreen.kt` (the screens), `TonightLogic.kt` (sums and text reading, no Android).

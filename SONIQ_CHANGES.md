# SONIQ licence, shutdown and Discord changes (28 Dec 2026)

## Build and test status
- **The Android app has not been built or run.** The environment had no Android SDK and no package downloads.
  Run `./gradlew :app:assembleDebug :app:testDebugUnitTest` before shipping. Compose screens were never compiled or rendered.
- Licence rules: 6 unit tests pass (`app/src/test/.../soniq/LicencePolicyTest.kt`).
- `SoniqAccount.kt`, `Licence.kt`, `LicencePolicy.kt` ran against the real backend with stand-ins for Android,
  OkHttp, org.json, the Keystore and the players: 44 end-to-end checks pass.
- Backend: unchanged; its own tests pass.

## Modified files (under app/src/main/java/com/itzfallenme/katmusic unless noted)
- KatMusicApplication.kt: removed the 30-second licence poll; restores the stored activation; holds network jobs after a swipe-away
- data/soniq/SoniqAccount.kt: server answers change state, failures do not; encrypted session and activation
- data/soniq/Licence.kt: finish-the-current-song behaviour
- data/soniq/LicencePolicy.kt, SecureStore.kt (new)
- ui/LicenceGate.kt (rewritten), ui/LicenceUi.kt (new): the screens
- playback/MusicPlaybackService.kt: full shutdown on swipe-away; no "resume" card
- playback/MusicPlayer.kt: save before exit; no crossfade into the next song while a licence is ending
- playback/AppExit.kt (new)
- MainActivity.kt, ui/shared/SharedShellActivity.kt: mark the app as reopened
- data/presence/DiscordPresence.kt: button removed
- app/src/main/res/xml/backup_rules.xml, data_extraction_rules.xml: session not backed up
- app/src/test: DiscordPresenceTest.kt updated, soniq/LicencePolicyTest.kt added

## Licence policy
- Opens from the stored activation with no network.
- The server is asked when the app is opened or a song changes, at most once an hour.
- Offline use is allowed until expiry, for up to 30 days without contact.
- Expiry or revocation during a song lets the song finish.

## Device checklist
1. Upgrade over the installed app: still signed in, no key prompt.
2. Activate, force stop, reboot, reopen in aeroplane mode: opens directly.
3. Play 30+ minutes with the screen off, switching network off and on.
4. Swipe away while playing: sound, notification and Discord card go; headset play button does nothing.
5. Press Home while playing: music continues.
6. Revoke the key in the admin panel, then change song or reopen the app.

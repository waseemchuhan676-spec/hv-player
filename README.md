# HV Player — Lightweight Video Player

**Website / Download:** https://waseemchuhan676-spec.github.io/hv-player/

Offline-first Android video player. **Playback mein zero ads**, Urdu
subtitles (Nastaliq + RTL + Windows-1256 auto-encoding), dual-audio
language memory, chhota size (<20MB target), low-RAM phones par smooth.
No account, no tracking, sirf media permission. Videos phone se bahar
nahi jatin.

Positioning research: MX Player ads-overload + Prime migration se local
player ki jagah khali hai; VLC bharosa lekin purani UI. HV = VLC bharosa
+ MX asani + Urdu. (Research reports workspace mein hain.)

## MVP features (v0.1.0)

- **Library:** MediaStore scan, All / Folders / WhatsApp (alag section) /
  Continue Watching, search, sort (date/name/size/duration), thumbnails,
  resume progress bar.
- **Resume:** position save har 5s + pause par; app kill ke baad bhi
  resume; khatam video Continue se hat jati hai.
- **Player gestures:** right side volume, left side brightness,
  horizontal seek, double-tap ±10s, long-press 2x speed, tap controls.
- **Controls:** play/pause, seek bar, speed 0.25–3x, aspect Fit/Fill/Zoom,
  screen lock, PiP mini player, background audio (media session +
  notification), online URL/HLS play.
- **Audio:** track picker (language naam ke saath), preferred language
  yaad (dual-audio memory — agli video par khud select).
- **Subtitles:** embedded track picker, external .srt/.vtt file,
  **encoding auto-detect (UTF-8 / Windows-1256 Urdu legacy)**,
  Nastaliq font + RTL rendering, per-file delay ±0.5s yaad.
- **UI:** dark theme, English + Urdu strings, sirf `READ_MEDIA_VIDEO`
  permission (All Files Access nahi).

## Kya NAHI hai (jaaan boojh kar)

- Ads bilkul nahi (MVP). Baad mein sirf library banner + Pro one-time —
  playback/pause/exit par kabhi nahi.
- Video downloader, OTT content, built-in IPTV channels — Play policy /
  copyright risk, kabhi nahi.
- Account/login, tracking, analytics.

## Formats + FFmpeg audio plan (AC3/EAC3/DTS)

Media3 ExoPlayer platform decoders use karta hai: MP4/MKV/WebM/MOV/TS,
H.264/HEVC/VP9/AV1 (device par munhasir), AAC/MP3/Opus/FLAC.
**AC3/EAC3/DTS audio** aksar phones par platform decoder nahi deta —
dual-audio MKV mein yehi "picture hai awaz nahi" wala masla hai.

Hal: Media3 `decoder_ffmpeg` extension. Ye Maven Central par publish
nahi hota — manually build karna parta hai:
1. media3 repo se `libraries/decoder_ffmpeg` build karein sirf audio
   decoders ke saath (ac3, eac3, dca/dts, mp3, aac, flac, opus, vorbis).
2. **Sirf LGPL build** (`--enable-gpl` / `--enable-nonfree` NAHI),
   licence notices + source offer app/README mein.
3. AAR ko `app/libs/` mein rakh kar `implementation(files(...))` +
   `RenderersFactory` mein `FfmpegAudioRenderer` pehle rakhein.
4. Codec patents (Dolby/DTS) FFmpeg licence se cover nahi hote — baray
   scale se pehle legal review lazmi.
5. 16KB page size (1 Feb 2027 Play rule) native .so par check karein.

Tab tak MVP saaf error + audio-track switch deta hai, khamosh video nahi.

## Build / test

Local Android SDK nahi chahiye — CI build karta hai:

1. GitHub repo `hv-player` (waseemchuhan676-spec) mein code push karein.
2. Actions → **Build APK** → Run workflow → tag `v0.1.0`
   (tag versionName se match lazmi hai).
3. Release se `hvplayer.apk` download karke phone par install karein
   (debug-signed test build hai).
4. Font (Noto Nastaliq Urdu, OFL) CI Google Fonts se download karta hai;
   local build ke liye wahi file `app/src/main/res/font/` mein rakhein.

Local build (agar SDK ho): `gradle assembleDebug`
(Gradle 8.7, JDK 17, AGP 8.5.2, Kotlin 2.0.21, Media3 1.3.1.)

### Phone test checklist
- [ ] Permission de kar library aaye, WhatsApp videos alag tab mein
- [ ] MKV dual-audio: audio track badlein, dusri video par wahi language auto
- [ ] Urdu .srt (purani Windows-1256 wali) lagayein — Nastaliq sahi, ulta nahi
- [ ] Gestures: volume/brightness/seek/double-tap/long-press 2x
- [ ] Video adha chhor kar app band karein, dobara kholein — resume wahi se
- [ ] Background audio + notification controls, PiP
- [ ] Online link (direct mp4/HLS) chale
- [ ] APK size note karein (target <20MB)

## Local build (VM) — verified 16 Dec 2026

GitHub repo ke baghair bhi isi VM mein test APK ban jata hai. Toolchain
`~/workspace/tools/` mein persistent hai (LiteTube/HV dono ke liye reusable):

- JDK: `~/workspace/tools/jdk17` (Temurin 17, Adoptium)
- Android SDK: `~/workspace/tools/android-sdk` (platform-tools,
  platforms;android-34, build-tools;34.0.0; licences accepted)
- Gradle: `~/workspace/tools/gradle/gradle-8.7`
- `local.properties` mein `sdk.dir` set hai.

Ek command se build:

```
python3 ~/workspace/tools/build-hv.py assembleDebug
# APK: app/build/outputs/apk/debug/app-universal-debug.apk
```

VM quirks (script in sab sambhalta hai): Java ki direct TCP is VM mein
denied hai, is liye Gradle daemon + online dependency download nahi chalta.
Dependencies `~/workspace/tools/fetch-deps.py` se (approved HTTP proxy se)
`~/workspace/tools/local-maven/` mein pre-fetch hain aur Gradle
`--offline --no-daemon` in-process chalta hai
(`~/workspace/tools/gradle-home/init.gradle` local repo lagata hai).
Nayi dependency add ho to pehle `fetch-deps.py` ke SEEDS mein daal kar
chalayein, ya `python3 ~/workspace/tools/resolve-loop.py assembleDebug`
khud missing artifacts fetch kar leta hai.
Nastaliq font CI wala hi step: Google Fonts se
`app/src/main/res/font/noto_nastaliq_urdu.ttf` (OFL).

Pehla local build 16 Dec 2026: **BUILD SUCCESSFUL**, koi compile error
nahi (sirf `onBackPressed` deprecation warnings, MainActivity.kt:176/181).
Universal debug APK **9.16 MB** (<20MB target), versionName 0.1.0 /
versionCode 1, minSdk 24, font APK ke andar verified.

## Play Store se pehle

- targetSdk 36 (31 Aug 2026 rule) + AGP bump, edge-to-edge test.
- Release keystore + signing secrets; keystore hamesha sambhal kar.
- Privacy policy + Data Safety form (koi data collect nahi hota).
- Foreground service media-playback declaration + demo video.
- Listing draft: `PLAY_LISTING.md` (English + Urdu).
- Pehle installs LiteTube audience se; har negative review ka personal jawab.

## v0.2.0 — MX-level functional parity (16 Dec 2026)

Functional parity only; HV identity/branding, zero ads in playback,
Urdu Nastaliq subtitles, universal debug APK 9.3 MB (<20MB).

Library: tabs All/Folders/WhatsApp/Continue/Recent/Favorites/Audio/
Private (PIN), folder thumbnails+count+size, list/grid toggle, sort,
search, hide folder, favorites, private folder, rename/delete/share,
multi-select, video info, audio section, network stream URL,
resume prompt.
Player: HW decoding + SW-prefer fallback toggle (applies on service
restart), gestures volume (to 200% boost)/brightness/seek, pinch
zoom+pan, configurable double-tap, long-press speed, speed+pitch,
A-B repeat, sleep timer, aspect Fit/Fill/Zoom/16:9/4:3, rotation,
screen/Kids lock, PiP, background play, next/prev queue,
shuffle/repeat, screenshot to Pictures/HVPlayer, equalizer presets +
volume boost, audio/subtitle track menus, subtitle styling
(size/color/background/position), subtitle delay (external .srt/.vtt),
frame step, mirror/flip.
Settings: decoder, gesture toggles, double-tap seconds, subtitle
defaults, theme dark/light/system, app language EN/UR, preferred
audio/subtitle language, resume prompt, autoplay next, private PIN.

Not yet: AC3/EAC3/DTS (FFmpeg LGPL extension plan above — clear error
+ track switch meanwhile), online subtitle search (OpenSubtitles API
key needed), chapters (Media3 1.3.1 has no chapter metadata; needs
manual MP4/MKV parsing), deinterlace, SMB/DLNA network shares,
Chromecast. EQ/boost drop in pure background after activity destroyed.


## v0.3.0 clean home
- First open: clean permission screen + system prompt only; after Allow, all folders show automatically (no per-folder permission).
- Folders home, bottom navigation Local / Music / Me, search, all-videos, grid/list, sort.
- Clean light theme default: white background, navy text, grey folders, blue accent, red new-videos badge.

## v0.3.1 review fixes
- Android 14 partial (limited) media access supported; permanently-denied
  permission opens app Settings; granting in Settings auto-loads library.
- Folders grouped by relative path (duplicate names like WhatsApp Video in
  two locations stay separate); folder sort works; search clears on tab change.
- Double resume prompt fixed; embedded Urdu/Arabic subtitles use Nastaliq;
  VTT subtitle delay keeps '.' timestamps; player top bar audio/subtitle/speed.
- Large-library performance: thumbnail cache capped ~8MB, queue capped,
  resume/favorite lookups cached per render. Private locks when leaving tab.

## v0.3.2 splash flow

- Beautiful logo splash (~1.2s, no buttons), then only system permission prompt if needed, then clean Folders. Returning users go splash → folders directly.

## v0.3.3 video detection
One media permission, maximum Android-allowed detection: all external
volumes (phone + SD card), Video collection + Files collection by video
extension (mp4/mkv/avi/mov/webm/3gp/m4v/ts/m2ts/flv/wmv/rmvb/mpg/mpeg/
vob/asf/f4v...), deduped, auto-refresh via ContentObserver + on resume.
No All Files Access. Android-hidden folders (.nomedia, other apps'
private folders) cannot be detected with media permission — by design.

## v0.3.4 permission fix
Permission ka matlab tamam mobile videos: app sirf READ_MEDIA_VIDEO
(Android 13+) / READ_EXTERNAL_STORAGE (purana Android) request karta hai.
READ_MEDIA_VISUAL_USER_SELECTED kabhi request nahi hota (one-by-one selected
picker). Manifest mein sirf purani limited grant detect karne ke liye hai taake
user ko Settings > Permissions > Videos > Allow all ki rahnumai milay.
Permission screen par saaf likha hai: Allow all select karein, Select videos nahi.


## v0.3.5 permission choices + English UI
- In-app permission screen: **Allow all** collects every video folder; **Choose files** shows selected videos only. No trip to Settings in the normal flow (small last-resort link only if Android blocks the prompt).
- App UI is English by default; Urdu subtitle support remains.

## v0.3.6 compact video list
- Folder video list uses compact rows: 120x68 rounded thumbnail with
  duration badge, title up to 3 lines, size/date subtitle, overflow menu.
  Grid toggle keeps card layout. No ads.

## v0.3.7 clean player
- Player: top icons, round quick buttons (equalizer/1X/screenshot/audio/
  subtitles), blue seek bar, lock/prev/play/next/aspect/PiP icons.
  Text-button clutter removed; controls auto-hide.

## v0.3.8 decoder + audio output + Music player + minimize
- **Select decoder** dialog (player HW button + Settings), exactly:
  **HW decoder** (platform hardware, default), **HW+ decoder**,
  **SW decoder** (software codecs first, hardware fallback). Choice
  persists; player label shows HW / HW+ / SW. Changing it in the
  player restarts playback at the same position; in Settings it
  applies from the next playback.
- Honest HW+ meaning in Media3 terms: hardware decoders first +
  `EXTENSION_RENDERER_MODE_PREFER` + tunneling requested + decoder
  fallback. No extension renderer (e.g. FFmpeg) is bundled yet, so
  that part only helps once one ships. Tunneling is device-dependent,
  can bypass audio processing/subtitles on some devices, and falls
  back automatically when unsupported. It is not a different codec.
- **Audio output:** Stereo (default) / Mono / Left channel / Right
  channel in player More + Settings, persisted, applied immediately
  via a Media3 `AudioProcessor` channel mapping on decoded PCM
  (16-bit/float). HW+ tunneling may bypass it on some devices.
- **Music tab:** tapping a song plays immediately in a dedicated
  audio player screen (album art/title/artist, seek, prev/play/next,
  shuffle/repeat, queue from the visible music list). Background
  notification controls keep working via the media session.
- **Minimize:** Back/Home while a video is playing enters the PiP
  mini player and keeps playing; tapping it returns full-screen.
  Setting "Minimize on back" (default ON) in Settings + player More.
  If PiP is turned off for the app in system Settings, playback
  continues in the background instead of stopping.
- Gestures: center single-tap play/pause with icon feedback, side tap
  controls show/hide, double-tap right +10s / left -10s (configurable)
  with icon + label; volume/brightness/seek swipes retained.
- Clear top-left back arrow (56dp) in player, Music player and folder
  screens. Back from Music keeps music playing with mini bar +
  notification; tap mini bar to reopen without restarting the song.

## v0.3.9 floating resume play button
- Big blue circular floating play button bottom-right on Folders home
  (above the bottom nav). Tap plays the last played video from its
  saved resume position; long-press shows its title and resume time.
- Hidden when there is no last video, the file was deleted, or outside
  Folders home (search, open folder, Music, Me, selection mode).

## v0.3.10 playback auto-retry

Fixes `ERROR_CODE_FAILED_RUNTIME_CHECK` on normal MP4 files. The stereo
channel processor is now inactive/bypassed in Stereo mode (default), so
normal playback uses the untouched audio sink; its configure step only
claims PCM 16-bit/float with a valid sample rate and 1–8 channels, and
output format always equals input format. On any playback error the app
auto-retries, preserving queue and position: (1) custom audio processor
disabled, (2) software decoder with tunneling off, (3) plain ExoPlayer
defaults. The error dialog (with HW/HW+/SW switch options) only appears
after all retries fail. Saved decoder preference is never overwritten.


## v0.3.11
Permanent signing key for local + CI builds; updates install over the old app (one last uninstall when switching from debug-signed builds).

## v0.4.0
- AC3/EAC3/DTS audio via Jellyfin Media3 FFmpeg decoder extension
  (org.jellyfin.media3:media3-ffmpeg-decoder:1.3.1+2, GPL-3.0;
  source https://github.com/jellyfin/jellyfin-androidx-media).
  Extension renderers ON in HW/SW, PREFER in HW+.
- Auto-update: checks GitHub latest release on launch (12h throttle,
  setting default ON, Me > Check for updates), downloads APK with
  progress, launches system installer. Android requires one user
  tap on Install for non-Play apps; unknown-apps permission guided.

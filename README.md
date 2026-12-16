# HV Player — Halka Video Player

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

## Play Store se pehle

- targetSdk 36 (31 Aug 2026 rule) + AGP bump, edge-to-edge test.
- Release keystore + signing secrets; keystore hamesha sambhal kar.
- Privacy policy + Data Safety form (koi data collect nahi hota).
- Foreground service media-playback declaration + demo video.
- Listing draft: `PLAY_LISTING.md` (English + Urdu).
- Pehle installs LiteTube audience se; har negative review ka personal jawab.

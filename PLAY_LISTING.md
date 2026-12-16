# HV Player — Play Store listing draft

## English (en-US / en-GB)

**Title (30 char max):** `HV Player — Video Player`
(24 chars. Brand + keyword, koi "best/#1/free" claim nahi.)

**Short description (80 char max):**
`Offline video player with Urdu subtitles — no ads in playback`
(63 chars)

**Long description:**
HV Player is a halka (lightweight) offline video player built for
budget phones. No ads interrupt your playback — no ads on pause, no ads
on exit, no ads before your own files. No account, no tracking: your
videos never leave your phone.

• 100% offline library — folders, WhatsApp videos in their own section,
  Continue Watching with reliable resume
• Urdu subtitles done right: Nastaliq font, correct RTL, and automatic
  detection of legacy Windows-1256 subtitle files that show as boxes in
  other players
• Dual audio memory: pick Urdu/Hindi/English once, HV Player selects it
  automatically in the next episode
• Gestures: volume, brightness, seek, double-tap ±10s, long-press 2x
• Speed 0.25x–3x, aspect ratio, screen lock, mini player (PiP),
  background audio with notification controls
• Play online links (direct video / HLS) when you need to
• Small size, smooth on 2–3GB RAM phones, only media permission

Formats: MP4, MKV, WebM, MOV, TS and more via hardware decoding.
Subtitles: embedded tracks + external SRT/VTT with per-file delay.

## Urdu (ur — RTL, Nastaliq screenshots alag)

**Title:** `HV Player — Video Player`
**Short description:** `آف لائن ویڈیو پلیئر، اردو سب ٹائٹلز — پلے بیک میں اشتہار نہیں`

**Long description (draft — publish se pehle native review lazmi,
machine translation par na chhorein):**
HV Player ہلکا آف لائن ویڈیو پلیئر ہے، خاص طور پر کم ریم والے فونز کے
لیے۔ پلے بیک کے دوران کوئی اشتہار نہیں — نہ وقفے پر، نہ بند کرتے وقت۔
کوئی اکاؤنٹ نہیں، کوئی ٹریکنگ نہیں، ویڈیوز فون سے باہر نہیں جاتیں۔

• آف لائن لائبریری: فولڈرز، واٹس ایپ ویڈیوز الگ، جاری رکھیں (resume)
• اردو سب ٹائٹلز: نستعلیق فونٹ، صحیح سمت، پرانی انکوڈنگ خودکار شناخت
• ڈوئل آڈیو یاد: زبان ایک بار چنیں، اگلی ویڈیو میں خود منتخب
• اشارے: آواز، روشنی، آگے پیچھے، ڈبل ٹیپ، لمبا دباؤ 2x رفتار
• منی پلیئر، پس منظر آڈیو، اسکرین لاک، آن لائن لنک

## Screenshots plan (pehle 3 sab se ahem)
1. Player asal UI + bara text: "No ads in playback"
2. Library/WhatsApp section + "Offline • Resume hamesha save"
3. Urdu subtitle Nastaliq screenshot + "Urdu subtitles — sahi Nastaliq"
4. Audio track picker "Dual audio yaad rakhta hai"
5. Gestures diagram
Urdu captions walay screenshots alag set (ur listing ke liye).

## Rules yaad rakhein
- Title/description mein MX/VLC/MAX brand terms kabhi nahi (trademark).
- Jo feature nahi, wo na likhein (4K/all-format/downloader waaday nahi).
- Fake reviews kabhi nahi.

## v0.2.0 update notes (draft)
MX-level features, HV style: folders/grid/favorites/private PIN/audio
library, pinch zoom, A-B repeat, sleep timer, equalizer + 200% volume
boost, screenshot, shuffle/repeat queue, subtitle styling — still zero
ads in playback, Urdu subtitles, under 10 MB.


## v0.3.0 clean home
- First open: clean permission screen + system prompt only; after Allow, all folders show automatically (no per-folder permission).
- Folders home, bottom navigation Local / Music / Me, search, all-videos, grid/list, sort.
- Clean light theme default: white background, navy text, grey folders, blue accent, red new-videos badge.

## v0.3.1 review fixes
Partial media access, duplicate folder names, double resume prompt,
embedded Urdu Nastaliq, large-library performance.


## v0.3.5 permission choices + English UI
- In-app permission screen: **Allow all** collects every video folder; **Choose files** shows selected videos only. No trip to Settings in the normal flow (small last-resort link only if Android blocks the prompt).
- App UI is English by default; Urdu subtitle support remains.

## v0.3.6 compact video list
Compact folder rows with thumbnail, duration, size/date and menu.
Grid view remains available. No ads.

## v0.3.8 update notes (draft)
Select decoder HW / HW+ / SW, audio output Stereo/Mono/Left/Right,
Music player screen (tap a song, it plays), minimize to mini player
on Back/Home. Still zero ads in playback, under 10 MB.

## v0.3.9 update notes (draft)
Floating play button on the Folders home screen resumes your last
video from where it stopped. Still zero ads in playback, under 10 MB.

## v0.3.10 update notes (draft)

- Playback fix: videos that failed with a runtime-check error now retry
  automatically with simpler audio/decoder settings.


## v0.3.11
Permanent signing key for local + CI builds; updates install over the old app (one last uninstall when switching from debug-signed builds).

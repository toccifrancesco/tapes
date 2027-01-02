<p align="center"><img src="docs/icon.png" width="96" alt="Tapes icon: a thin tape of coloured bars, from the bottom edge to the top one, crossed by a white line, with a red light all round"></p>

# Tapes

**An audio recorder for Android that draws your sound as a tape.** Press REC and the tape
runs, a bar for every moment, wider and hotter the louder it gets. Put a finger on it while it plays
and it stops, like a hand on a reel. Recordings are normal files, in a folder you choose, and speech
can become text on the phone itself.

Tapes is part of **claudio**, a suite of vibe-coded Android apps with a black
theme and a bold look inspired by [Teenage Engineering](https://teenage.engineering)
hardware. All claudio apps are open source and free.

**Private.** No accounts, no ads, no analytics. Recording, playing and transcribing all
happen on the phone. Tapes goes online only to download the transcription languages you
ask for (from Hugging Face), and for the optional backup described [below](#backup).
It asks for the microphone, for notifications and, only if you turn that option on, for
your location.

<p align="center">
  <img src="docs/screenshots/recorder.png" width="200" alt="The recorder: the time and the tape coming out of an orange line, with a flag on it">
  <img src="docs/screenshots/list.png" width="200" alt="The list of recordings, each with its small tape in its own colour">
  <img src="docs/screenshots/player.png" width="200" alt="The player: the tape running through the white line, the whole recording on the left, speed, trim and text keys">
  <img src="docs/screenshots/text.png" width="200" alt="A transcript, with the word being said highlighted">
</p>

<p align="center"><sub>The recordings in the screenshots are made up.</sub></p>

## Install

Download the APK from the [latest release](../../releases/latest) and open it on
your phone (you may need to allow installs from your browser or file manager).
It needs Android 10 or newer on a 64-bit ARM phone, which is nearly all of them. So far
it has been used on one phone only, a CMF Phone 2 Pro with Android 16.

The release APK is signed with a debug key, so Android may show a warning, and
future versions install over it only if they are signed with the same key.

## What it does

**Three profiles.** Picked before recording:

| | sound | file | per hour |
| --- | --- | --- | --- |
| **VOICE** | mono, rumble cut | AAC | 22 MB |
| **AUDIO** | stereo, 48 kHz | AAC | 86 MB |
| **PRO** | stereo, 48 kHz | FLAC, lossless | about 330 MB in a quiet room, more with louder sound |

**A folder of its own.** Recordings go in `Recordings/Tapes`, or in another folder you choose, on the SD card too.

**Never lose a recording.** Sound reaches the disk every second. At STOP the file goes to
your folder, is read back and compared, and only then the working copy is deleted. After
a crash or a dead battery, the next opening recovers what was recorded. It keeps going
with the screen off, with a notification to pause, flag or stop.

**The tape.** It is drawn by the sound: a bar for each tenth of a second, as wide and as hot as it was
loud, from violet to red. In the player it runs up through a white line, where the sound is now. Pull it to move
through the recording, with a tick at every second; a flick runs on and slows down by itself. The sound
drops in pitch when it stops, like a real tape.

**The player** also has the whole recording along the left edge, to go anywhere, −10 / +10 seconds, speeds from
0.5× to 3× that keep the pitch (or follow it, as on tape), and goes on in the background.

**Flags** mark a moment, while recording or listening. **Trim** saves the part you want as a new
file and never touches the original.

**Text.** Turns speech into text without sending it anywhere, with
[TinyASR](https://github.com/dkaraush/tinyasr). Languages are downloaded once, about 40 MB
for the first, into `Documents/Claudio models`, a folder shared by the claudio apps. Tap a word to hear it, search, copy, share.

**In the list**, hold a recording to colour it, rename it, share it, convert it to MP3 or throw it
away. The trash keeps things for 30 days, and says how many are left.

**In the settings:** record straight to MP3; keep the 5 seconds before you pressed REC; remember
where a recording was made (copies you share leave it out). There's also a tile for the quick
settings, to start recording at once.

## Backup

Tapes can save what it knows about your recordings (names, colours, flags, texts, places, not
the sound) and your settings to your own Dropbox, encrypted before it leaves the phone. It is turned on from the
claudio launcher, which holds the keys and **isn't public yet**: without it, this part stays off
and nothing is sent.

## Build from source

Requirements: JDK 17 or newer and the Android SDK (set `ANDROID_HOME`, or
`sdk.dir` in `local.properties`).

```bash
./gradlew :app:assembleDebug         # debug build
adb install -r app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest :core:sound:testDebugUnitTest
./gradlew :core:cloud:testDebugUnitTest   # needs Python 3
```

`./gradlew :app:assembleRelease` makes a minified release build, signed with the
debug key so it can be sideloaded without a keystore.

The two native libraries are already in the `jniLibs` folders. To make them again you need the
Android NDK and, for the second, Rust with the `aarch64-linux-android` target:

```bash
core/sound/native/build.sh
app/native/build.sh asr
```

## Project layout

```
app/           the Tapes app: Kotlin, Jetpack Compose, Room
app/native/    the C bridge to TinyASR, and the script that builds it
core/design/   the claudio design system: theme, fonts, glyphs, components
core/cloud/    the encrypted backup shared by the suite
core/sound/    playing, decoding, MP3 (with the bridge to LAME) and the drawing of the tape
```

`core/design`, `core/cloud` and `core/sound` are shared by the claudio apps; this repository carries its
own copy so it builds on its own.

## License

Tapes is released under the [MIT License](LICENSE). It includes the work of others:

- **[LAME](https://lame.sourceforge.io) 3.100**, for MP3, under the GNU LGPL. It is in a library of its own,
  `libclaudiomp3.so`, built from the unmodified source by `core/sound/native/build.sh`, and can be replaced.
- **[TinyASR](https://github.com/dkaraush/tinyasr)**, for transcription, under the Apache License 2.0, in `libtapesasr.so`.
  The models it downloads include [Silero VAD](https://github.com/snakers4/silero-vad) (MIT).
- **[Space Mono](https://fonts.google.com/specimen/Space+Mono)** and
  **[Doto](https://fonts.google.com/specimen/Doto)**, two fonts under the SIL Open Font License 1.1.

The license texts are in [`app/native/licenses`](app/native/licenses),
[`core/sound/native/licenses`](core/sound/native/licenses) and
[`core/design/licenses`](core/design/licenses).

Teenage Engineering is named only as a design inspiration. claudio is not
affiliated with or endorsed by Teenage Engineering.

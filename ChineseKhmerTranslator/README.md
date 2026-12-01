# បកប្រែរឿង ចិន → ខ្មែរ (Chinese → Khmer Story Translator)

Android app (Java, minSdk 29) for translating Chinese novels/stories into Khmer.

## មុខងារ / Features
- បិទភ្ជាប់អត្ថបទ, ចែករំលែកពីកម្មវិធីផ្សេង (Share → app), ឬបើកឯកសារ `.txt`
  (ស្គាល់ UTF-8, UTF-16, GBK/GB18030 ដោយស្វ័យប្រវត្តិ)
- ម៉ាស៊ីនបកប្រែ ២:
  - **Google** — ឥតគិតថ្លៃ, គ្មាន key, លឿន ប៉ុន្តែបកប្រែត្រង់ៗ (ឈ្មោះខ្លះនៅជាអក្សរឡាតាំង)
  - **Claude AI** (`claude-opus-5-5`, Anthropic Java SDK) — គុណភាពអក្សរសាស្ត្រ,
    ឈ្មោះតួអង្គសរសេរជាអក្សរខ្មែរ និងស្របគ្នា, ប្រើសទ្ទានុក្រមឈ្មោះ (`林凡=លីន ហ្វាន`)។
    ត្រូវការ API key ផ្ទាល់ខ្លួនពី console.anthropic.com (គិតថ្លៃតាមការប្រើ)
- កាត់រឿងវែងជាផ្នែកៗ តាមកថាខណ្ឌ, បង្ហាញវឌ្ឍនភាព, អាចបញ្ឈប់បាន
- ចម្លង / ចែករំលែក / រក្សាទុកជា `.txt` ក្នុង `Download/KhmerStoryTranslator`

## 🎬 បញ្ចូលសំលេងខ្មែរក្នុងវីដេអូ (v0.2.0)
ចុចប៊ូតុង «🎬 បញ្ចូលសំលេងខ្មែរក្នុងវីដេអូ» នៅទំព័រដើម៖
1. ជ្រើសវីដេអូ MP4 (H.264/H.265) ឬឯកសារសំលេង
2. បើក subtitle ចិន `.srt`/`.vtt` (អាចទាញពីកម្មវិធី Video Saver) → ចុច «បកប្រែ» (Google ឬ Claude)
   — ឬបើក SRT ខ្មែរដែលមានស្រាប់។ អាចកែពាក្យក្នុងប្រអប់មុនបង្កើតសំលេង
3. កំណត់កម្រិតសំលេងដើម (0–50%), ល្បឿន, កម្ពស់សំលេង
4. «🎙 បង្កើតវីដេអូសំលេងខ្មែរ» → រក្សាទុកក្នុង `Movies/KhmerDub`

How it works: Android TextToSpeech (Khmer `km-KH`, Google TTS preferred) synthesizes each line;
lines that would overrun the gap before the next subtitle are re-synthesized faster (max 2×).
Original audio is decoded with MediaCodec, ducked, mixed with the voice clips at their timestamps,
re-encoded to AAC, and muxed with the untouched video stream (no re-encode of video, no FFmpeg).

Requirements / limits:
- Khmer TTS voice must be installed (Google Speech Services → Khmer). The screen shows an install button if missing.
- Needs subtitles; it does not do speech recognition of the Chinese audio.
- MP4 output only accepts H.264/H.265/MPEG-4 video (WebM/VP9 videos are rejected with a message).
- Single voice for all characters; it sounds like a machine voice.

## Build
GitHub Actions workflow `.github/workflows/build-translator.yml` builds a debug APK on every
push touching this folder (or manually via *Run workflow*). Download it from the run's
**Artifacts** → `ChineseKhmerTranslator-debug-apk`.

## Notes
- The Google engine uses the unofficial `translate.googleapis.com` web endpoint; heavy use may be rate-limited (HTTP 429).
- The API key is stored in the app's private SharedPreferences on the device only.
- Claude requests enable server-side refusal fallback (`server-side-fallback-2026-07-01`, `fallbacks: default`).

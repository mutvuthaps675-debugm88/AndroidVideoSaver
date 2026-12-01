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

## Build
GitHub Actions workflow `.github/workflows/build-translator.yml` builds a debug APK on every
push touching this folder (or manually via *Run workflow*). Download it from the run's
**Artifacts** → `ChineseKhmerTranslator-debug-apk`.

## Notes
- The Google engine uses the unofficial `translate.googleapis.com` web endpoint; heavy use may be rate-limited (HTTP 429).
- The API key is stored in the app's private SharedPreferences on the device only.
- Claude requests enable server-side refusal fallback (`server-side-fallback-2026-07-01`, `fallbacks: default`).

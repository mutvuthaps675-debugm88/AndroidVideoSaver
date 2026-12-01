package com.khmerstory.translator;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.speech.tts.TextToSpeech;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Chinese video + Chinese subtitles → Khmer subtitles → Khmer voice-over mixed into the video. */
public class DubActivity extends Activity {
    private static final int REQ_VIDEO = 51;
    private static final int REQ_SRT_ZH = 52;
    private static final int REQ_SRT_KM = 53;

    private static final float[] BG_LEVELS = {0f, 0.1f, 0.2f, 0.35f, 0.5f};
    private static final float[] RATES = {0.9f, 1.0f, 1.15f, 1.3f};
    private static final float[] PITCHES = {1.0f, 0.8f, 1.2f};

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile boolean busy = false;
    private volatile boolean canceled = false;

    private Uri videoUri;
    private String videoName = "video";
    private List<Srt.Cue> chineseCues = new ArrayList<>();
    private Uri resultUri;
    private String resultMime = "video/mp4";

    private TextView videoLabel, srtLabel, ttsWarning, status;
    private Button installVoiceButton, translateButton, dubButton, cancelButton, playButton, shareButton;
    private Spinner engineSpinner, bgSpinner, rateSpinner, pitchSpinner;
    private EditText khmerSrt;
    private ProgressBar progress;

    private final int bg = Color.rgb(247, 244, 238);
    private final int red = Color.rgb(178, 34, 52);
    private final int blue = Color.rgb(3, 46, 161);
    private final int muted = Color.rgb(110, 110, 120);

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(blue);
        drawUi();
        checkVoice();
    }

    @Override protected void onDestroy() {
        canceled = true;
        worker.shutdownNow();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ UI

    private void drawUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(bg);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(32));
        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText("🎬 បញ្ចូលសំលេងខ្មែរក្នុងវីដេអូ");
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(blue);
        root.addView(title);
        root.addView(label("វីដេអូចិន + subtitle ចិន (.srt) → បកប្រែ → អានជាសំលេងខ្មែរ → វីដេអូថ្មី"));

        ttsWarning = label("");
        ttsWarning.setTextColor(red);
        ttsWarning.setVisibility(View.GONE);
        root.addView(ttsWarning);
        installVoiceButton = button("⬇ ដំឡើងសំលេងខ្មែរ (Google TTS)", v -> installVoice());
        installVoiceButton.setVisibility(View.GONE);
        root.addView(installVoiceButton);

        // Step 1: video
        LinearLayout c1 = card();
        c1.addView(heading("១. ជ្រើសវីដេអូ (MP4)"));
        c1.addView(button("📂 ជ្រើសវីដេអូ", v -> pick(REQ_VIDEO, "video/*")));
        videoLabel = label("មិនទាន់ជ្រើស");
        c1.addView(videoLabel);
        root.addView(c1);

        // Step 2: subtitles
        LinearLayout c2 = card();
        c2.addView(heading("២. Subtitle ចិន → ខ្មែរ"));
        c2.addView(label("ទាញ subtitle ចិន (.srt) បានពីកម្មវិធី Video Saver។ បើមាន SRT ខ្មែររួចហើយ អាចបើកវាផ្ទាល់បាន។"));
        LinearLayout row = hRow();
        row.addView(button("📂 SRT ចិន", v -> pick(REQ_SRT_ZH, "*/*")), weight());
        row.addView(button("📂 SRT ខ្មែរ", v -> pick(REQ_SRT_KM, "*/*")), weight());
        c2.addView(row);
        srtLabel = label("មិនទាន់មាន subtitle");
        c2.addView(srtLabel);
        engineSpinner = spinner(new String[] {"Google (ឥតគិតថ្លៃ)", "Claude AI (ល្អជាង • API key ពីទំព័រដើម)"});
        engineSpinner.setSelection(prefs().getInt("engine", 0));
        c2.addView(engineSpinner);
        translateButton = button("🌐 បកប្រែ subtitle → ខ្មែរ", v -> translateSubtitles());
        c2.addView(translateButton);
        c2.addView(label("SRT ខ្មែរ (អាចកែពាក្យបានមុនបង្កើតសំលេង):"));
        khmerSrt = new EditText(this);
        khmerSrt.setMinLines(6);
        khmerSrt.setMaxLines(14);
        khmerSrt.setGravity(Gravity.TOP);
        khmerSrt.setTextSize(14);
        c2.addView(khmerSrt);
        c2.addView(button("💾 រក្សាទុក SRT ខ្មែរ", v -> saveSrt()));
        root.addView(c2);

        // Step 3: voice settings
        LinearLayout c3 = card();
        c3.addView(heading("៣. ការកំណត់សំលេង"));
        c3.addView(label("កម្រិតសំលេងដើម (តន្ត្រី/សំលេងចិន)"));
        bgSpinner = spinner(new String[] {"0% (បិទ)", "10%", "20%", "35%", "50%"});
        bgSpinner.setSelection(2);
        c3.addView(bgSpinner);
        c3.addView(label("ល្បឿននិយាយ"));
        rateSpinner = spinner(new String[] {"យឺត (0.9×)", "ធម្មតា (1.0×)", "លឿន (1.15×)", "លឿនណាស់ (1.3×)"});
        rateSpinner.setSelection(1);
        c3.addView(rateSpinner);
        c3.addView(label("កម្ពស់សំលេង"));
        pitchSpinner = spinner(new String[] {"ធម្មតា", "ទាប (ប្រុស)", "ខ្ពស់ (ស្រី)"});
        c3.addView(pitchSpinner);
        root.addView(c3);

        // Step 4: run
        LinearLayout actions = hRow();
        dubButton = bigButton("🎙 បង្កើតវីដេអូសំលេងខ្មែរ", red);
        dubButton.setOnClickListener(v -> startDub());
        cancelButton = bigButton("បញ្ឈប់", Color.GRAY);
        cancelButton.setEnabled(false);
        cancelButton.setOnClickListener(v -> { canceled = true; status.setText("កំពុងបញ្ឈប់…"); });
        actions.addView(dubButton, weight(2f));
        actions.addView(cancelButton, weight(1f));
        root.addView(actions);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        root.addView(progress);
        status = label("ត្រៀមរួចរាល់");
        root.addView(status);

        LinearLayout done = hRow();
        playButton = button("▶ មើល", v -> play());
        shareButton = button("📤 ចែករំលែក", v -> share());
        playButton.setEnabled(false);
        shareButton.setEnabled(false);
        done.addView(playButton, weight());
        done.addView(shareButton, weight());
        root.addView(done);

        setContentView(scroll);
    }

    private SharedPreferences prefs() { return getSharedPreferences("translator", MODE_PRIVATE); }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable d = new GradientDrawable();
        d.setColor(Color.WHITE);
        d.setCornerRadius(dp(14));
        c.setBackground(d);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(12);
        c.setLayoutParams(lp);
        return c;
    }

    private TextView heading(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(16);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(blue);
        return t;
    }

    private TextView label(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(13);
        t.setTextColor(muted);
        t.setPadding(0, dp(4), 0, dp(4));
        return t;
    }

    private Spinner spinner(String[] items) {
        Spinner s = new Spinner(this);
        s.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, items));
        return s;
    }

    private LinearLayout hRow() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(0, dp(6), 0, dp(6));
        return r;
    }

    private LinearLayout.LayoutParams weight() { return weight(1f); }

    private LinearLayout.LayoutParams weight(float w) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, w);
        lp.setMargins(dp(3), 0, dp(3), 0);
        return lp;
    }

    private Button button(String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(13);
        b.setOnClickListener(l);
        return b;
    }

    private Button bigButton(String text, int color) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTextColor(Color.WHITE);
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(12));
        b.setBackground(d);
        return b;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private void post(String s) { runOnUiThread(() -> status.setText(s)); }

    private void postProgress(int pct, String s) {
        runOnUiThread(() -> { progress.setProgress(pct); status.setText(s); });
    }

    // ------------------------------------------------------------------ voice check

    private void checkVoice() {
        worker.execute(() -> {
            KhmerTts tts = new KhmerTts(getApplicationContext());
            try {
                String problem = tts.checkKhmer();
                runOnUiThread(() -> {
                    boolean bad = problem != null;
                    ttsWarning.setText(bad ? "⚠ " + problem : "");
                    ttsWarning.setVisibility(bad ? View.VISIBLE : View.GONE);
                    installVoiceButton.setVisibility(bad ? View.VISIBLE : View.GONE);
                });
            } catch (InterruptedException ignored) {
            } finally {
                tts.shutdown();
            }
        });
    }

    private void installVoice() {
        try {
            Intent i = new Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA);
            i.setPackage("com.google.android.tts");
            startActivity(i);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW,
                        Uri.parse("market://details?id=com.google.android.tts")));
            } catch (Exception e2) {
                toast("សូមដំឡើង Google Speech Services ពី Play Store");
            }
        }
    }

    // ------------------------------------------------------------------ pick files

    private void pick(int req, String type) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(type);
        startActivityForResult(i, req);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (req == REQ_VIDEO) {
            videoUri = uri;
            String seg = uri.getLastPathSegment();
            videoName = seg == null ? "video" : seg.replaceAll(".*[/:]", "").replaceAll("\\.[^.]*$", "");
            videoLabel.setText("✅ " + videoName);
            return;
        }
        worker.execute(() -> {
            try {
                String text = MainActivity.decode(readAll(uri));
                List<Srt.Cue> cues = Srt.parse(text);
                runOnUiThread(() -> {
                    if (cues.isEmpty()) { toast("រកមិនឃើញ subtitle ក្នុងឯកសារនេះទេ"); return; }
                    if (req == REQ_SRT_ZH) {
                        chineseCues = cues;
                        srtLabel.setText("✅ Subtitle ចិន " + cues.size() + " ឃ្លា • ចុច «បកប្រែ»");
                    } else {
                        khmerSrt.setText(Srt.format(cues));
                        srtLabel.setText("✅ Subtitle ខ្មែរ " + cues.size() + " ឃ្លា");
                    }
                });
            } catch (Exception e) {
                post("អានឯកសារមិនបាន: " + e.getMessage());
            }
        });
    }

    private byte[] readAll(Uri uri) throws Exception {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            int n;
            while ((n = in.read(b)) > 0) buf.write(b, 0, n);
            return buf.toByteArray();
        }
    }

    // ------------------------------------------------------------------ translate

    private void translateSubtitles() {
        if (busy) return;
        if (chineseCues.isEmpty()) { toast("សូមបើក SRT ចិនជាមុនសិន"); return; }
        boolean useClaude = engineSpinner.getSelectedItemPosition() == 1;
        String key = prefs().getString("apiKey", "");
        if (useClaude && key.isEmpty()) { toast("សូមដាក់ Anthropic API key នៅទំព័រដើមជាមុនសិន"); return; }
        String glossary = prefs().getString("glossary", "");
        List<Srt.Cue> source = chineseCues;
        setBusy(true);
        worker.execute(() -> {
            ClaudeEngine claude = null;
            try {
                TranslationEngine engine;
                if (useClaude) { claude = new ClaudeEngine(key, glossary); engine = claude; }
                else engine = new GoogleEngine();
                List<String> lines = new ArrayList<>();
                for (Srt.Cue c : source) lines.add(c.text);
                List<String> km = SubtitleTranslator.translate(engine, lines, new SubtitleTranslator.Progress() {
                    @Override public void update(int done, int total) {
                        postProgress(done * 100 / total, "កំពុងបកប្រែ subtitle " + done + "/" + total);
                    }
                    @Override public boolean canceled() { return canceled; }
                });
                List<Srt.Cue> out = new ArrayList<>();
                for (int i = 0; i < source.size(); i++) {
                    Srt.Cue c = source.get(i);
                    out.add(new Srt.Cue(c.startMs, c.endMs, km.get(i)));
                }
                String srt = Srt.format(out);
                runOnUiThread(() -> {
                    khmerSrt.setText(srt);
                    status.setText("✅ បកប្រែរួច " + out.size() + " ឃ្លា • អាចកែពាក្យ ហើយចុច «បង្កើតវីដេអូ»");
                });
            } catch (InterruptedException e) {
                post("បានបញ្ឈប់");
            } catch (Exception e) {
                post("កំហុស: " + e.getMessage());
            } finally {
                if (claude != null) claude.close();
                runOnUiThread(() -> setBusy(false));
            }
        });
    }

    private void saveSrt() {
        String text = khmerSrt.getText().toString();
        if (text.trim().isEmpty()) { toast("មិនទាន់មាន SRT ខ្មែរ"); return; }
        try {
            String name = videoName + "_khmer.srt";
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, "application/x-subrip");
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/KhmerStoryTranslator");
            Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                os.write(text.getBytes(StandardCharsets.UTF_8));
            }
            status.setText("💾 បានរក្សាទុក Download/KhmerStoryTranslator/" + name);
        } catch (Exception e) {
            status.setText("រក្សាទុកមិនបាន: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ dub

    private void setBusy(boolean b) {
        busy = b;
        if (b) canceled = false;
        translateButton.setEnabled(!b);
        dubButton.setEnabled(!b);
        cancelButton.setEnabled(b);
        if (b) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void startDub() {
        if (busy) return;
        if (videoUri == null) { toast("សូមជ្រើសវីដេអូជាមុនសិន"); return; }
        List<Srt.Cue> cues = Srt.parse(khmerSrt.getText().toString());
        if (cues.isEmpty()) { toast("សូមបកប្រែ ឬបើក SRT ខ្មែរជាមុនសិន"); return; }
        float bgGain = BG_LEVELS[bgSpinner.getSelectedItemPosition()];
        float rate = RATES[rateSpinner.getSelectedItemPosition()];
        float pitch = PITCHES[pitchSpinner.getSelectedItemPosition()];
        Uri video = videoUri;
        String name = videoName;
        setBusy(true);
        playButton.setEnabled(false);
        shareButton.setEnabled(false);
        progress.setProgress(0);

        worker.execute(() -> {
            File work = new File(getCacheDir(), "dub");
            deleteTree(work);
            work.mkdirs();
            KhmerTts tts = new KhmerTts(getApplicationContext());
            try {
                String problem = tts.checkKhmer();
                if (problem != null) throw new Exception(problem);

                VideoDubber.Probe probe = VideoDubber.probe(this, video);
                if (probe.videoTrack < 0 && probe.audioTrack < 0) throw new Exception("ឯកសារនេះមិនមែនជាវីដេអូ/សំលេងទេ");

                // 1) Synthesize every line, fitting it into the time before the next line.
                VoiceTrack voice = new VoiceTrack();
                long prevEnd = 0;
                for (int i = 0; i < cues.size(); i++) {
                    if (canceled) throw new InterruptedException();
                    Srt.Cue c = cues.get(i);
                    long nextStart = i + 1 < cues.size() ? cues.get(i + 1).startMs : c.endMs + 1500;
                    long slot = Math.max(400, nextStart - c.startMs);
                    File wav = new File(work, "c" + i + ".wav");
                    tts.synth(c.text, wav, rate, pitch);
                    long dur = Wav.read(wav).durationMs();
                    if (dur > slot) {
                        float faster = Math.min(2.0f, rate * dur / slot * 1.05f);
                        tts.synth(c.text, wav, faster, pitch);
                        dur = Wav.read(wav).durationMs();
                    }
                    long start = Math.max(c.startMs, prevEnd);
                    voice.add(start, dur, wav);
                    prevEnd = start + dur;
                    postProgress((i + 1) * 45 / cues.size(), "កំពុងបង្កើតសំលេងខ្មែរ " + (i + 1) + "/" + cues.size());
                }

                // 2) Mix with the original audio.
                File audio = new File(work, "mix.m4a");
                VideoDubber.mixAudio(this, video, probe, voice, bgGain, audio, new VideoDubber.Progress() {
                    @Override public void update(int p, String m) { postProgress(45 + p * 45 / 100, m); }
                    @Override public boolean canceled() { return canceled; }
                });

                // 3) Put it back with the video stream.
                File finalFile;
                String mime;
                if (probe.videoTrack >= 0) {
                    postProgress(92, "កំពុងបញ្ចូលទៅក្នុងវីដេអូ…");
                    finalFile = new File(work, "out.mp4");
                    VideoDubber.muxVideo(this, video, probe, audio, finalFile);
                    mime = "video/mp4";
                } else {
                    finalFile = audio;
                    mime = "audio/mp4";
                }
                postProgress(97, "កំពុងរក្សាទុក…");
                Uri saved = publish(finalFile, name, mime);
                resultUri = saved;
                resultMime = mime;
                runOnUiThread(() -> {
                    progress.setProgress(100);
                    status.setText(mime.startsWith("video")
                            ? "✅ រួចរាល់! រក្សាទុកក្នុង Movies/KhmerDub"
                            : "✅ រួចរាល់! រក្សាទុកក្នុង Music/KhmerDub");
                    playButton.setEnabled(true);
                    shareButton.setEnabled(true);
                });
            } catch (InterruptedException e) {
                post("បានបញ្ឈប់");
            } catch (Exception e) {
                post("កំហុស: " + (e.getMessage() == null ? e.toString() : e.getMessage()));
            } finally {
                tts.shutdown();
                deleteTree(work);
                runOnUiThread(() -> setBusy(false));
            }
        });
    }

    private Uri publish(File file, String baseName, String mime) throws Exception {
        boolean isVideo = mime.startsWith("video");
        String stamp = new SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(new Date());
        String name = baseName.replaceAll("[^\\p{L}\\p{N}_-]+", "_") + "_khmer_" + stamp + (isVideo ? ".mp4" : ".m4a");
        ContentResolver cr = getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        v.put(MediaStore.MediaColumns.RELATIVE_PATH,
                (isVideo ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_MUSIC) + "/KhmerDub");
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri collection = isVideo ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        Uri uri = cr.insert(collection, v);
        if (uri == null) throw new Exception("MediaStore insert failed");
        try (InputStream in = new FileInputStream(file); OutputStream os = cr.openOutputStream(uri)) {
            byte[] b = new byte[65536];
            int n;
            while ((n = in.read(b)) > 0) os.write(b, 0, n);
        }
        ContentValues done = new ContentValues();
        done.put(MediaStore.MediaColumns.IS_PENDING, 0);
        cr.update(uri, done, null, null);
        return uri;
    }

    private static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }

    private void play() {
        if (resultUri == null) return;
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(resultUri, resultMime);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(i); } catch (Exception e) { toast("រកមិនឃើញកម្មវិធីចាក់"); }
    }

    private void share() {
        if (resultUri == null) return;
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType(resultMime);
        i.putExtra(Intent.EXTRA_STREAM, resultUri);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(i, "ចែករំលែកវីដេអូ"));
    }
}

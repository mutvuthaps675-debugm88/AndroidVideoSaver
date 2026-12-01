package com.khmerstory.translator;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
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
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int REQ_OPEN = 41;
    private static final int MAX_INLINE_CHARS = 60000;
    private static final String PREFS = "translator";

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile boolean busy = false;
    private volatile boolean canceled = false;

    /** Full source text when a large file is loaded (too big to show in the editor). */
    private String loadedText = null;
    private String loadedName = null;
    private final StringBuilder result = new StringBuilder();

    private Spinner engineSpinner;
    private EditText apiKeyInput;
    private EditText glossaryInput;
    private LinearLayout claudeBox;
    private EditText sourceInput;
    private Button translateButton;
    private Button cancelButton;
    private ProgressBar progress;
    private TextView status;
    private TextView output;

    private final int bg = Color.rgb(247, 244, 238);
    private final int card = Color.WHITE;
    private final int ink = Color.rgb(33, 33, 40);
    private final int muted = Color.rgb(110, 110, 120);
    private final int red = Color.rgb(178, 34, 52);
    private final int blue = Color.rgb(3, 46, 161);

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(red);
        drawUi();
        restorePrefs();
        acceptShared(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        acceptShared(intent);
    }

    @Override protected void onDestroy() {
        canceled = true;
        worker.shutdownNow();
        super.onDestroy();
    }

    // ---------------------------------------------------------------- UI

    private void drawUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(bg);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(32));
        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText("បកប្រែរឿង ចិន → ខ្មែរ");
        title.setTextSize(24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(red);
        root.addView(title);
        TextView subtitle = label("中文小说 → ភាសាខ្មែរ • បិទភ្ជាប់អត្ថបទ ឬបើកឯកសារ .txt");
        root.addView(subtitle);
        Button dub = bigButton("🎬 បញ្ចូលសំលេងខ្មែរក្នុងវីដេអូ", blue);
        dub.setOnClickListener(v -> startActivity(new Intent(this, DubActivity.class)));
        LinearLayout.LayoutParams dubLp = new LinearLayout.LayoutParams(-1, -2);
        dubLp.topMargin = dp(10);
        root.addView(dub, dubLp);

        // --- Engine card
        LinearLayout engineCard = card();
        engineCard.addView(heading("ម៉ាស៊ីនបកប្រែ"));
        engineSpinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[] {"Google (ឥតគិតថ្លៃ • លឿន)", "Claude AI (គុណភាពខ្ពស់ • ត្រូវការ API key)"});
        engineSpinner.setAdapter(adapter);
        engineCard.addView(engineSpinner);

        claudeBox = new LinearLayout(this);
        claudeBox.setOrientation(LinearLayout.VERTICAL);
        apiKeyInput = new EditText(this);
        apiKeyInput.setHint("Anthropic API key (sk-ant-...)");
        apiKeyInput.setSingleLine(true);
        apiKeyInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        claudeBox.addView(apiKeyInput);
        claudeBox.addView(label("សទ្ទានុក្រមឈ្មោះ (មួយបន្ទាត់មួយ) ឧ. 林凡=លីន ហ្វាន"));
        glossaryInput = new EditText(this);
        glossaryInput.setHint("林凡=លីន ហ្វាន\n青云宗=និកាយឈីងយ៉ឺន");
        glossaryInput.setMinLines(2);
        glossaryInput.setGravity(Gravity.TOP);
        claudeBox.addView(glossaryInput);
        engineCard.addView(claudeBox);
        engineSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                claudeBox.setVisibility(pos == 1 ? View.VISIBLE : View.GONE);
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
        root.addView(engineCard);

        // --- Source card
        LinearLayout sourceCard = card();
        sourceCard.addView(heading("អត្ថបទចិន (中文)"));
        LinearLayout row = hRow();
        row.addView(smallButton("📂 បើក .txt", v -> openFile()), weight());
        row.addView(smallButton("📋 បិទភ្ជាប់", v -> pasteSource()), weight());
        row.addView(smallButton("🗑 សម្អាត", v -> clearSource()), weight());
        sourceCard.addView(row);
        sourceInput = new EditText(this);
        sourceInput.setHint("បិទភ្ជាប់អត្ថបទរឿងចិននៅទីនេះ…");
        sourceInput.setMinLines(8);
        sourceInput.setMaxLines(14);
        sourceInput.setGravity(Gravity.TOP);
        sourceInput.setVerticalScrollBarEnabled(true);
        sourceCard.addView(sourceInput);
        root.addView(sourceCard);

        // --- Actions
        LinearLayout actions = hRow();
        translateButton = bigButton("បកប្រែ", red);
        translateButton.setOnClickListener(v -> startTranslation());
        cancelButton = bigButton("បញ្ឈប់", Color.GRAY);
        cancelButton.setEnabled(false);
        cancelButton.setOnClickListener(v -> { canceled = true; status.setText("កំពុងបញ្ឈប់…"); });
        actions.addView(translateButton, weight());
        actions.addView(cancelButton, weight());
        root.addView(actions);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        root.addView(progress);
        status = label("ត្រៀមរួចរាល់");
        root.addView(status);

        // --- Output card
        LinearLayout outCard = card();
        outCard.addView(heading("លទ្ធផល (ខ្មែរ)"));
        output = new TextView(this);
        output.setTextIsSelectable(true);
        output.setTextSize(17);
        output.setTextColor(ink);
        output.setLineSpacing(0, 1.35f);
        output.setPadding(0, dp(8), 0, dp(8));
        outCard.addView(output);
        LinearLayout outRow = hRow();
        outRow.addView(smallButton("📋 ចម្លង", v -> copyResult()), weight());
        outRow.addView(smallButton("📤 ចែករំលែក", v -> shareResult()), weight());
        outRow.addView(smallButton("💾 រក្សាទុក", v -> saveResult()), weight());
        outCard.addView(outRow);
        root.addView(outCard);

        setContentView(scroll);
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable d = new GradientDrawable();
        d.setColor(card);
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

    private LinearLayout hRow() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(0, dp(6), 0, dp(6));
        return r;
    }

    private LinearLayout.LayoutParams weight() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        lp.setMargins(dp(3), 0, dp(3), 0);
        return lp;
    }

    private Button smallButton(String text, View.OnClickListener l) {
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
        b.setTextSize(17);
        b.setTextColor(Color.WHITE);
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(12));
        b.setBackground(d);
        return b;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    // ---------------------------------------------------------------- prefs

    private void restorePrefs() {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        engineSpinner.setSelection(p.getInt("engine", 0));
        apiKeyInput.setText(p.getString("apiKey", ""));
        glossaryInput.setText(p.getString("glossary", ""));
        claudeBox.setVisibility(p.getInt("engine", 0) == 1 ? View.VISIBLE : View.GONE);
    }

    private void savePrefs() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putInt("engine", engineSpinner.getSelectedItemPosition())
                .putString("apiKey", apiKeyInput.getText().toString().trim())
                .putString("glossary", glossaryInput.getText().toString())
                .apply();
    }

    // ---------------------------------------------------------------- input

    private void acceptShared(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return;
        String text = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (!TextUtils.isEmpty(text)) setSource(text, null);
    }

    private void pasteSource() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip().getItemCount() == 0) {
            toast("Clipboard ទទេ");
            return;
        }
        CharSequence t = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
        setSource(t == null ? "" : t.toString(), null);
    }

    private void clearSource() {
        loadedText = null;
        loadedName = null;
        sourceInput.setEnabled(true);
        sourceInput.setText("");
    }

    private void setSource(String text, String name) {
        if (text.length() > MAX_INLINE_CHARS) {
            loadedText = text;
            loadedName = name;
            sourceInput.setText(text.substring(0, 2000) + "\n\n… (អត្ថបទវែង " + text.length()
                    + " តួអក្សរ — បង្ហាញតែផ្នែកខាងដើម ប៉ុន្តែនឹងបកប្រែទាំងអស់)");
            sourceInput.setEnabled(false);
        } else {
            loadedText = null;
            loadedName = name;
            sourceInput.setEnabled(true);
            sourceInput.setText(text);
        }
        status.setText("បានផ្ទុក " + text.length() + " តួអក្សរ" + (name != null ? " • " + name : ""));
    }

    private void openFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("text/*");
        startActivityForResult(i, REQ_OPEN);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_OPEN || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        status.setText("កំពុងអានឯកសារ…");
        worker.execute(() -> {
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] b = new byte[16384];
                int n;
                while ((n = in.read(b)) > 0) buf.write(b, 0, n);
                String text = decode(buf.toByteArray());
                String name = uri.getLastPathSegment();
                runOnUiThread(() -> setSource(text, name));
            } catch (Exception e) {
                runOnUiThread(() -> status.setText("អានឯកសារមិនបាន: " + e.getMessage()));
            }
        });
    }

    /** Chinese .txt novels are often GBK/GB18030, not UTF-8. */
    static String decode(byte[] bytes) {
        if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xFE)
            return new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16LE);
        if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFE && (bytes[1] & 0xFF) == 0xFF)
            return new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16BE);
        int off = (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB
                && (bytes[2] & 0xFF) == 0xBF) ? 3 : 0;
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes, off, bytes.length - off)).toString();
        } catch (CharacterCodingException notUtf8) {
            Charset gb = Charset.isSupported("GB18030") ? Charset.forName("GB18030") : Charset.forName("GBK");
            return new String(bytes, gb);
        }
    }

    // ---------------------------------------------------------------- translate

    private void startTranslation() {
        if (busy) return;
        final String source = loadedText != null ? loadedText : sourceInput.getText().toString();
        if (source.trim().isEmpty()) { toast("សូមបញ្ចូលអត្ថបទចិនជាមុនសិន"); return; }
        final boolean useClaude = engineSpinner.getSelectedItemPosition() == 1;
        final String key = apiKeyInput.getText().toString().trim();
        if (useClaude && key.isEmpty()) { toast("សូមបញ្ចូល Anthropic API key"); return; }
        savePrefs();
        final String glossary = glossaryInput.getText().toString();

        busy = true;
        canceled = false;
        translateButton.setEnabled(false);
        cancelButton.setEnabled(true);
        result.setLength(0);
        output.setText("");
        progress.setProgress(0);

        worker.execute(() -> {
            ClaudeEngine claude = null;
            String error = null;
            int done = 0;
            int total = 0;
            try {
                TranslationEngine engine;
                if (useClaude) { claude = new ClaudeEngine(key, glossary); engine = claude; }
                else engine = new GoogleEngine();

                List<String> chunks = TextChunker.split(source, engine.chunkSize());
                total = chunks.size();
                String previous = "";
                for (String chunk : chunks) {
                    if (canceled) break;
                    final int idx = done + 1;
                    final int tot = total;
                    postStatus("កំពុងបកប្រែ ផ្នែក " + idx + "/" + tot + " …");
                    String khmer = translateWithRetry(engine, chunk, previous);
                    previous = khmer.length() > 600 ? khmer.substring(khmer.length() - 600) : khmer;
                    done++;
                    final String piece = khmer;
                    final int pct = done * 100 / total;
                    runOnUiThread(() -> {
                        if (result.length() > 0) result.append('\n');
                        result.append(piece);
                        output.setText(result);
                        progress.setProgress(pct);
                    });
                    if (!useClaude) Thread.sleep(400); // be gentle with the free endpoint
                }
            } catch (InterruptedException ie) {
                error = "បានបញ្ឈប់";
            } catch (Exception e) {
                error = e.getMessage() == null ? e.toString() : e.getMessage();
            } finally {
                if (claude != null) claude.close();
            }
            final String err = error;
            final int d = done, t = total;
            runOnUiThread(() -> {
                busy = false;
                translateButton.setEnabled(true);
                cancelButton.setEnabled(false);
                if (err != null) status.setText("កំហុស (ផ្នែក " + (d + 1) + "/" + t + "): " + err);
                else if (canceled) status.setText("បានបញ្ឈប់ • បានបកប្រែ " + d + "/" + t + " ផ្នែក");
                else status.setText("✅ រួចរាល់ • " + t + " ផ្នែក • " + result.length() + " តួអក្សរ");
            });
        });
    }

    private String translateWithRetry(TranslationEngine engine, String chunk, String previous) throws Exception {
        Exception last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            if (canceled) throw new InterruptedException();
            try {
                return engine.translate(chunk, previous);
            } catch (Exception e) {
                last = e;
                if (engine instanceof ClaudeEngine) throw e; // SDK already retries transient errors
                Thread.sleep(2000L * (attempt + 1));
            }
        }
        throw last;
    }

    private void postStatus(String s) { runOnUiThread(() -> status.setText(s)); }

    // ---------------------------------------------------------------- output

    private boolean hasResult() {
        if (result.length() == 0) { toast("មិនទាន់មានលទ្ធផល"); return false; }
        return true;
    }

    private void copyResult() {
        if (!hasResult()) return;
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("Khmer translation", result.toString()));
        toast("បានចម្លង");
    }

    private void shareResult() {
        if (!hasResult()) return;
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_TEXT, result.toString());
        startActivity(Intent.createChooser(i, "ចែករំលែកការបកប្រែ"));
    }

    private void saveResult() {
        if (!hasResult()) return;
        String base = loadedName != null ? loadedName.replaceAll("[^\\p{L}\\p{N}_-]+", "_") : "story";
        String name = base + "_khmer_" + new SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(new Date()) + ".txt";
        try {
            ContentResolver cr = getContentResolver();
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/KhmerStoryTranslator");
            Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new Exception("MediaStore insert failed");
            try (OutputStream os = cr.openOutputStream(uri)) {
                os.write(result.toString().getBytes(StandardCharsets.UTF_8));
            }
            status.setText("💾 បានរក្សាទុក: Download/KhmerStoryTranslator/" + name);
        } catch (Exception e) {
            status.setText("រក្សាទុកមិនបាន: " + e.getMessage());
        }
    }
}

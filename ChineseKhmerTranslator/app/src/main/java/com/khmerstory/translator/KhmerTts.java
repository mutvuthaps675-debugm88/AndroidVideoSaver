package com.khmerstory.translator;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.io.File;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Blocking wrapper around Android TextToSpeech for Khmer. Call methods off the main thread. */
final class KhmerTts {
    static final Locale KHMER = new Locale("km", "KH");
    private static final String GOOGLE_TTS = "com.google.android.tts";

    private final TextToSpeech tts;
    private final CountDownLatch ready = new CountDownLatch(1);
    private volatile int initStatus = TextToSpeech.ERROR;
    private final Map<String, CountDownLatch> pending = new ConcurrentHashMap<>();
    private final Map<String, Boolean> failed = new ConcurrentHashMap<>();
    private int counter = 0;

    KhmerTts(Context ctx) {
        TextToSpeech.OnInitListener l = status -> { initStatus = status; ready.countDown(); };
        tts = hasPackage(ctx, GOOGLE_TTS) ? new TextToSpeech(ctx, l, GOOGLE_TTS) : new TextToSpeech(ctx, l);
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) {}
            @Override public void onDone(String id) { release(id, false); }
            @Override public void onError(String id) { release(id, true); }
            @Override public void onError(String id, int code) { release(id, true); }
        });
    }

    private void release(String id, boolean error) {
        if (error) failed.put(id, true);
        CountDownLatch l = pending.remove(id);
        if (l != null) l.countDown();
    }

    private static boolean hasPackage(Context ctx, String pkg) {
        try { ctx.getPackageManager().getPackageInfo(pkg, 0); return true; }
        catch (PackageManager.NameNotFoundException e) { return false; }
    }

    /** @return null when Khmer is usable, otherwise a human-readable (Khmer) problem description. */
    String checkKhmer() throws InterruptedException {
        if (!ready.await(15, TimeUnit.SECONDS) || initStatus != TextToSpeech.SUCCESS)
            return "មិនអាចបើកម៉ាស៊ីន Text-to-Speech បានទេ";
        int r = tts.setLanguage(KHMER);
        if (r == TextToSpeech.LANG_MISSING_DATA) return "ខ្វះទិន្នន័យសំលេងខ្មែរ — សូមដំឡើង";
        if (r == TextToSpeech.LANG_NOT_SUPPORTED) return "ម៉ាស៊ីន TTS នេះមិនគាំទ្រភាសាខ្មែរ — សូមដំឡើង Google Speech Services";
        return null;
    }

    /** Synthesizes {@code text} to a WAV file and waits for it. */
    void synth(String text, File out, float rate, float pitch) throws Exception {
        String id = "u" + (counter++);
        CountDownLatch latch = new CountDownLatch(1);
        pending.put(id, latch);
        tts.setSpeechRate(rate);
        tts.setPitch(pitch);
        int r = tts.synthesizeToFile(text, new Bundle(), out, id);
        if (r != TextToSpeech.SUCCESS) { pending.remove(id); throw new Exception("TTS error"); }
        if (!latch.await(90, TimeUnit.SECONDS)) { pending.remove(id); throw new Exception("TTS timeout"); }
        if (failed.remove(id) != null) throw new Exception("TTS មិនអាចអានឃ្លានេះបាន");
    }

    void shutdown() { tts.shutdown(); }
}

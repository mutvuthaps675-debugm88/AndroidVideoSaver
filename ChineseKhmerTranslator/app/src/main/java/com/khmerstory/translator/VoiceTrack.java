package com.khmerstory.translator;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * The Khmer voice-over: a sorted list of synthesized clips placed on the timeline.
 * Clips stay on disk and are loaded only while the mixer passes over them.
 */
final class VoiceTrack {
    static final class Clip {
        final long startMs;
        final long durationMs;
        final File wav;
        long startFrame;
        short[] data; // resampled to the target rate while active
        Clip(long startMs, long durationMs, File wav) {
            this.startMs = startMs; this.durationMs = durationMs; this.wav = wav;
        }
    }

    private final List<Clip> clips = new ArrayList<>();
    private final List<Clip> active = new ArrayList<>();
    private int targetRate = 0;
    private int next = 0;
    float voiceGain = 1.0f;

    void add(long startMs, long durationMs, File wav) { clips.add(new Clip(startMs, durationMs, wav)); }

    long endMs() {
        long end = 0;
        for (Clip c : clips) end = Math.max(end, c.startMs + c.durationMs);
        return end;
    }

    void prepare(int rate) {
        targetRate = rate;
        clips.sort((a, b) -> Long.compare(a.startMs, b.startMs));
        for (Clip c : clips) c.startFrame = c.startMs * rate / 1000;
        next = 0;
        active.clear();
    }

    long endFrame() { return endMs() * targetRate / 1000 + 1; }

    /**
     * Scales the original audio in {@code pcm} by {@code bgGain} and adds every voice clip
     * that overlaps frames [startFrame, startFrame + frames).
     */
    void mix(short[] pcm, int frames, int channels, long startFrame, float bgGain) throws IOException {
        int samples = frames * channels;
        if (bgGain != 1f) for (int i = 0; i < samples; i++) pcm[i] = (short) (pcm[i] * bgGain);
        long end = startFrame + frames;
        while (next < clips.size() && clips.get(next).startFrame < end) {
            Clip c = clips.get(next++);
            Wav w = Wav.read(c.wav);
            c.data = Wav.resample(w.mono, w.sampleRate, targetRate);
            active.add(c);
        }
        Iterator<Clip> it = active.iterator();
        while (it.hasNext()) {
            Clip c = it.next();
            long cEnd = c.startFrame + c.data.length;
            long from = Math.max(startFrame, c.startFrame);
            long to = Math.min(end, cEnd);
            for (long f = from; f < to; f++) {
                int v = (int) (c.data[(int) (f - c.startFrame)] * voiceGain);
                int base = (int) (f - startFrame) * channels;
                for (int ch = 0; ch < channels; ch++) {
                    int s = pcm[base + ch] + v;
                    pcm[base + ch] = (short) Math.max(-32768, Math.min(32767, s));
                }
            }
            if (cEnd <= end) { c.data = null; it.remove(); }
        }
    }
}

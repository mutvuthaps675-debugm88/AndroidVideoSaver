package com.khmerstory.translator;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;

/** Reads 16-bit PCM WAV files (as written by Android TextToSpeech.synthesizeToFile). */
final class Wav {
    final int sampleRate;
    final short[] mono;

    private Wav(int rate, short[] mono) { this.sampleRate = rate; this.mono = mono; }

    long durationMs() { return sampleRate == 0 ? 0 : mono.length * 1000L / sampleRate; }

    static Wav read(File f) throws IOException {
        byte[] b = new byte[(int) f.length()];
        try (InputStream in = new FileInputStream(f)) {
            int off = 0, n;
            while (off < b.length && (n = in.read(b, off, b.length - off)) > 0) off += n;
        }
        return parse(b);
    }

    static Wav parse(byte[] b) throws IOException {
        if (b.length < 12 || b[0] != 'R' || b[1] != 'I' || b[2] != 'F' || b[3] != 'F')
            throw new IOException("not a WAV file");
        int pos = 12, channels = 1, rate = 0, bits = 16, dataOff = -1, dataLen = 0;
        while (pos + 8 <= b.length) {
            String id = new String(b, pos, 4, java.nio.charset.StandardCharsets.US_ASCII);
            int size = le32(b, pos + 4);
            int body = pos + 8;
            if (id.equals("fmt ")) {
                channels = le16(b, body + 2);
                rate = le32(b, body + 4);
                bits = le16(b, body + 14);
            } else if (id.equals("data")) {
                dataOff = body;
                dataLen = (size <= 0 || body + size > b.length) ? b.length - body : size;
                break;
            }
            if (size < 0) break;
            pos = body + size + (size & 1);
        }
        if (dataOff < 0 || rate <= 0) throw new IOException("WAV has no data");
        if (bits != 16) throw new IOException("unsupported WAV bits: " + bits);
        if (channels < 1) channels = 1;
        int frames = dataLen / (2 * channels);
        short[] mono = new short[frames];
        for (int i = 0; i < frames; i++) {
            int sum = 0;
            for (int c = 0; c < channels; c++) {
                int p = dataOff + (i * channels + c) * 2;
                sum += (short) ((b[p] & 0xFF) | (b[p + 1] << 8));
            }
            mono[i] = (short) (sum / channels);
        }
        return new Wav(rate, mono);
    }

    /** Linear-interpolation resampler. */
    static short[] resample(short[] in, int from, int to) {
        if (from == to || in.length == 0) return in;
        int outLen = (int) ((long) in.length * to / from);
        short[] out = new short[outLen];
        double step = (double) from / to;
        for (int i = 0; i < outLen; i++) {
            double x = i * step;
            int i0 = (int) x;
            int i1 = Math.min(i0 + 1, in.length - 1);
            double frac = x - i0;
            out[i] = (short) Math.round(in[i0] * (1 - frac) + in[i1] * frac);
        }
        return out;
    }

    private static int le16(byte[] b, int p) { return (b[p] & 0xFF) | ((b[p + 1] & 0xFF) << 8); }

    private static int le32(byte[] b, int p) {
        return (b[p] & 0xFF) | ((b[p + 1] & 0xFF) << 8) | ((b[p + 2] & 0xFF) << 16) | ((b[p + 3] & 0xFF) << 24);
    }
}

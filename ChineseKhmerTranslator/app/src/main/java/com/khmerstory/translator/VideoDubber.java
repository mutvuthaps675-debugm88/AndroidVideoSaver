package com.khmerstory.translator;

import android.content.Context;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;

/**
 * Mixes a {@link VoiceTrack} over a video's original audio (ducked) using only
 * MediaExtractor / MediaCodec / MediaMuxer, then muxes it with the untouched video stream.
 */
final class VideoDubber {
    interface Progress {
        void update(int percent, String message);
        boolean canceled();
    }

    static final class Probe {
        int videoTrack = -1;
        int audioTrack = -1;
        long durationUs = 0;
        String videoMime = "";
    }

    private static final long TIMEOUT_US = 10000;

    private VideoDubber() {}

    static Probe probe(Context ctx, Uri uri) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        try {
            ex.setDataSource(ctx, uri, null);
            Probe p = new Probe();
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime == null) continue;
                if (mime.startsWith("video/") && p.videoTrack < 0) { p.videoTrack = i; p.videoMime = mime; }
                if (mime.startsWith("audio/") && p.audioTrack < 0) p.audioTrack = i;
                if (f.containsKey(MediaFormat.KEY_DURATION))
                    p.durationUs = Math.max(p.durationUs, f.getLong(MediaFormat.KEY_DURATION));
            }
            return p;
        } finally {
            ex.release();
        }
    }

    // ------------------------------------------------------------------ step 1: audio

    /** Writes the mixed (original × bgGain + voice) audio as AAC into {@code outM4a}. */
    static void mixAudio(Context ctx, Uri uri, Probe probe, VoiceTrack voice, float bgGain,
                         File outM4a, Progress progress) throws Exception {
        if (probe.audioTrack < 0) {
            mixOverSilence(probe, voice, outM4a, progress);
            return;
        }
        MediaExtractor ex = new MediaExtractor();
        MediaCodec dec = null;
        AacWriter writer = null;
        try {
            ex.setDataSource(ctx, uri, null);
            ex.selectTrack(probe.audioTrack);
            MediaFormat inFmt = ex.getTrackFormat(probe.audioTrack);
            dec = MediaCodec.createDecoderByType(inFmt.getString(MediaFormat.KEY_MIME));
            dec.configure(inFmt, null, null, 0);
            dec.start();

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inEos = false, outEos = false;
            long cursor = 0;
            int decCh = 2, outCh = 2;
            boolean floatPcm = false;
            short[] pcm = new short[0];

            while (!outEos) {
                if (progress.canceled()) throw new InterruptedException();
                if (!inEos) {
                    int i = dec.dequeueInputBuffer(TIMEOUT_US);
                    if (i >= 0) {
                        ByteBuffer b = dec.getInputBuffer(i);
                        int size = ex.readSampleData(b, 0);
                        if (size < 0) {
                            dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inEos = true;
                        } else {
                            dec.queueInputBuffer(i, 0, size, ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }
                int o = dec.dequeueOutputBuffer(info, TIMEOUT_US);
                if (o < 0) continue;
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outEos = true;
                if (writer == null) {
                    // The real PCM format is only known once the decoder produces output
                    // (e.g. HE-AAC doubles the sample rate).
                    MediaFormat of = dec.getOutputFormat();
                    int rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    decCh = Math.max(1, of.getInteger(MediaFormat.KEY_CHANNEL_COUNT));
                    floatPcm = of.containsKey(MediaFormat.KEY_PCM_ENCODING)
                            && of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT;
                    outCh = Math.min(2, decCh);
                    voice.prepare(rate);
                    writer = new AacWriter(outM4a, rate, outCh);
                }
                if (info.size > 0) {
                    ByteBuffer ob = dec.getOutputBuffer(o);
                    ob.position(info.offset);
                    ob.limit(info.offset + info.size);
                    ob.order(ByteOrder.nativeOrder());
                    int bytesPerSample = floatPcm ? 4 : 2;
                    int frames = info.size / (bytesPerSample * decCh);
                    if (pcm.length < frames * outCh) pcm = new short[frames * outCh];
                    readFrames(ob, floatPcm, decCh, outCh, frames, pcm);
                    voice.mix(pcm, frames, outCh, cursor, bgGain);
                    writer.write(pcm, frames * outCh);
                    cursor += frames;
                    if (probe.durationUs > 0)
                        progress.update((int) Math.min(99, info.presentationTimeUs * 100 / probe.durationUs),
                                "កំពុងលាយសំលេង…");
                }
                dec.releaseOutputBuffer(o, false);
            }
            if (writer == null) throw new Exception("មិនអាចអានសំលេងដើមបាន");
            // Voice continues after the original audio ends: pad with silence.
            long end = voice.endFrame();
            short[] silence = new short[4096 * outCh];
            while (cursor < end) {
                int frames = (int) Math.min(4096, end - cursor);
                java.util.Arrays.fill(silence, (short) 0);
                voice.mix(silence, frames, outCh, cursor, 1f);
                writer.write(silence, frames * outCh);
                cursor += frames;
            }
            writer.finish();
            writer = null;
        } finally {
            if (writer != null) writer.abort();
            if (dec != null) { try { dec.stop(); } catch (Exception ignored) {} dec.release(); }
            ex.release();
        }
    }

    private static void readFrames(ByteBuffer ob, boolean floatPcm, int decCh, int outCh, int frames, short[] out) {
        if (floatPcm) {
            java.nio.FloatBuffer fb = ob.asFloatBuffer();
            for (int f = 0; f < frames; f++)
                for (int c = 0; c < outCh; c++) {
                    float v = fb.get(f * decCh + c);
                    out[f * outCh + c] = (short) Math.max(-32768, Math.min(32767, Math.round(v * 32767f)));
                }
        } else {
            ShortBuffer sb = ob.asShortBuffer();
            for (int f = 0; f < frames; f++)
                for (int c = 0; c < outCh; c++) out[f * outCh + c] = sb.get(f * decCh + c);
        }
    }

    private static void mixOverSilence(Probe probe, VoiceTrack voice, File outM4a, Progress progress) throws Exception {
        int rate = 44100;
        voice.prepare(rate);
        long total = Math.max(probe.durationUs * rate / 1_000_000L, voice.endFrame());
        AacWriter w = new AacWriter(outM4a, rate, 1);
        try {
            short[] buf = new short[4096];
            for (long cur = 0; cur < total; cur += 4096) {
                if (progress.canceled()) throw new InterruptedException();
                int frames = (int) Math.min(4096, total - cur);
                java.util.Arrays.fill(buf, (short) 0);
                voice.mix(buf, frames, 1, cur, 1f);
                w.write(buf, frames);
                progress.update((int) (cur * 100 / Math.max(1, total)), "កំពុងបង្កើតសំលេង…");
            }
            w.finish();
            w = null;
        } finally {
            if (w != null) w.abort();
        }
    }

    /** PCM16 → AAC-LC → .m4a */
    private static final class AacWriter {
        private final MediaCodec enc;
        private final MediaMuxer mux;
        private final int rate, channels;
        private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        private int track = -1;
        private boolean started = false;
        private long framesQueued = 0;

        AacWriter(File out, int rate, int channels) throws Exception {
            this.rate = rate;
            this.channels = channels;
            MediaFormat f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, channels);
            f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            f.setInteger(MediaFormat.KEY_BIT_RATE, channels == 1 ? 96000 : 160000);
            f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 65536);
            enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            enc.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            enc.start();
            mux = new MediaMuxer(out.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        }

        void write(short[] pcm, int count) throws Exception {
            int off = 0;
            while (off < count) {
                int i = enc.dequeueInputBuffer(TIMEOUT_US);
                if (i >= 0) {
                    ByteBuffer ib = enc.getInputBuffer(i);
                    ib.clear();
                    ib.order(ByteOrder.LITTLE_ENDIAN);
                    int n = Math.min(ib.remaining() / 2, count - off);
                    n -= n % channels;
                    ib.asShortBuffer().put(pcm, off, n);
                    long pts = framesQueued * 1_000_000L / rate;
                    enc.queueInputBuffer(i, 0, n * 2, pts, 0);
                    framesQueued += n / channels;
                    off += n;
                }
                drain(false);
            }
        }

        void finish() throws Exception {
            while (true) {
                int i = enc.dequeueInputBuffer(TIMEOUT_US);
                if (i >= 0) {
                    enc.queueInputBuffer(i, 0, 0, framesQueued * 1_000_000L / rate,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                    break;
                }
                drain(false);
            }
            drain(true);
            enc.stop();
            enc.release();
            if (started) mux.stop();
            mux.release();
        }

        void abort() {
            try { enc.release(); } catch (Exception ignored) {}
            try { if (started) mux.stop(); } catch (Exception ignored) {}
            try { mux.release(); } catch (Exception ignored) {}
        }

        private void drain(boolean untilEos) {
            int idle = 0;
            while (true) {
                int o = enc.dequeueOutputBuffer(info, untilEos ? TIMEOUT_US : 0);
                if (o == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (!untilEos || ++idle > 500) return;
                } else if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = mux.addTrack(enc.getOutputFormat());
                    mux.start();
                    started = true;
                } else if (o >= 0) {
                    idle = 0;
                    ByteBuffer ob = enc.getOutputBuffer(o);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) info.size = 0;
                    if (info.size > 0 && started) {
                        ob.position(info.offset);
                        ob.limit(info.offset + info.size);
                        mux.writeSampleData(track, ob, info);
                    }
                    enc.releaseOutputBuffer(o, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return;
                }
            }
        }
    }

    // ------------------------------------------------------------------ step 2: mux

    /** Copies the original video stream and the new AAC track into {@code outMp4}. */
    static void muxVideo(Context ctx, Uri uri, Probe probe, File audioM4a, File outMp4) throws Exception {
        MediaExtractor v = new MediaExtractor();
        MediaExtractor a = new MediaExtractor();
        MediaMuxer mux = null;
        boolean started = false;
        try {
            v.setDataSource(ctx, uri, null);
            v.selectTrack(probe.videoTrack);
            a.setDataSource(audioM4a.getPath());
            a.selectTrack(0);
            MediaFormat vf = v.getTrackFormat(probe.videoTrack);
            mux = new MediaMuxer(outMp4.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int vt;
            try {
                vt = mux.addTrack(vf);
            } catch (Exception e) {
                throw new Exception("ប្រភេទវីដេអូ " + probe.videoMime
                        + " មិនអាចដាក់ក្នុង MP4 បានទេ។ សូមប្រើវីដេអូ MP4 (H.264/H.265)");
            }
            int at = mux.addTrack(a.getTrackFormat(0));
            if (vf.containsKey(MediaFormat.KEY_ROTATION)) mux.setOrientationHint(vf.getInteger(MediaFormat.KEY_ROTATION));
            mux.start();
            started = true;

            int cap = 4 * 1024 * 1024;
            if (vf.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) cap = Math.max(cap, vf.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE));
            ByteBuffer buf = ByteBuffer.allocateDirect(cap);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            while (true) {
                long vtUs = v.getSampleTime();
                long atUs = a.getSampleTime();
                if (vtUs < 0 && atUs < 0) break;
                boolean useVideo = atUs < 0 || (vtUs >= 0 && vtUs <= atUs);
                MediaExtractor src = useVideo ? v : a;
                buf.clear();
                int size = src.readSampleData(buf, 0);
                if (size < 0) { src.unselectTrack(useVideo ? probe.videoTrack : 0); continue; }
                int flags = (src.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                        ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                info.set(0, size, src.getSampleTime(), flags);
                mux.writeSampleData(useVideo ? vt : at, buf, info);
                src.advance();
            }
            mux.stop();
            started = false;
        } finally {
            if (mux != null) {
                if (started) { try { mux.stop(); } catch (Exception ignored) {} }
                mux.release();
            }
            v.release();
            a.release();
        }
    }
}

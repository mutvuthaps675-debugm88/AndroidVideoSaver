package com.khmerstory.translator;

import java.util.ArrayList;
import java.util.List;

/** Translates subtitle lines one-to-one, in batches, with per-line fallback. */
final class SubtitleTranslator {
    interface Progress {
        void update(int done, int total);
        boolean canceled();
    }

    private SubtitleTranslator() {}

    static List<String> translate(TranslationEngine engine, List<String> lines, Progress progress) throws Exception {
        List<String> out = new ArrayList<>();
        int i = 0;
        while (i < lines.size()) {
            if (progress.canceled()) throw new InterruptedException();
            List<String> batch = nextBatch(engine, lines, i);
            List<String> result = translateBatch(engine, batch, context(out));
            for (int k = 0; k < batch.size(); k++) {
                String r = result.get(k);
                if (r == null || r.trim().isEmpty()) r = engine.translate(batch.get(k), "").trim();
                out.add(r);
            }
            i += batch.size();
            progress.update(i, lines.size());
            if (!(engine instanceof ClaudeEngine)) Thread.sleep(300);
        }
        return out;
    }

    private static List<String> nextBatch(TranslationEngine engine, List<String> lines, int from) {
        boolean claude = engine instanceof ClaudeEngine;
        int maxLines = claude ? 80 : 40;
        int maxChars = claude ? 3000 : 1400;
        List<String> batch = new ArrayList<>();
        int chars = 0;
        for (int i = from; i < lines.size() && batch.size() < maxLines; i++) {
            String l = lines.get(i);
            if (!batch.isEmpty() && chars + l.length() + 1 > maxChars) break;
            batch.add(l);
            chars += l.length() + 1;
        }
        return batch;
    }

    private static List<String> translateBatch(TranslationEngine engine, List<String> batch, String context)
            throws Exception {
        if (engine instanceof ClaudeEngine) return ((ClaudeEngine) engine).translateLines(batch, context);
        // Google keeps line breaks, so a joined batch normally splits back 1:1.
        String joined = String.join("\n", batch);
        String[] parts = engine.translate(joined, "").split("\n", -1);
        List<String> out = new ArrayList<>();
        if (parts.length == batch.size()) {
            for (String p : parts) out.add(p.trim());
        } else {
            for (int k = 0; k < batch.size(); k++) out.add(null); // fall back line by line
        }
        return out;
    }

    private static String context(List<String> done) {
        int from = Math.max(0, done.size() - 5);
        return String.join("\n", done.subList(from, done.size()));
    }
}

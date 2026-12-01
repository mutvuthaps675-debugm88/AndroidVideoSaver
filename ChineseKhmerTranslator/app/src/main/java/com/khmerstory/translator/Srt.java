package com.khmerstory.translator;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Minimal SRT / WebVTT reader and SRT writer. */
final class Srt {
    static final class Cue {
        long startMs;
        long endMs;
        String text;
        Cue(long s, long e, String t) { startMs = s; endMs = e; text = t; }
    }

    private static final String T = "(?:(\\d{1,2}):)?(\\d{1,2}):(\\d{2})[,.](\\d{1,3})";
    private static final Pattern TIME = Pattern.compile(T + "\\s*-->\\s*" + T);

    private Srt() {}

    static List<Cue> parse(String raw) {
        List<Cue> cues = new ArrayList<>();
        if (raw == null) return cues;
        String s = raw.replace("﻿", "").replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = s.split("\n", -1);
        Cue current = null;
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            Matcher m = TIME.matcher(line);
            if (m.find()) {
                finish(current, text, cues);
                current = new Cue(ms(m, 1), ms(m, 5), "");
                text.setLength(0);
                continue;
            }
            if (current == null) continue;
            if (line.isEmpty()) { finish(current, text, cues); current = null; text.setLength(0); continue; }
            // A bare index number directly followed by a time line belongs to the next cue.
            if (line.matches("\\d+") && i + 1 < lines.length && TIME.matcher(lines[i + 1].trim()).find()) continue;
            if (text.length() > 0) text.append(' ');
            text.append(line);
        }
        finish(current, text, cues);
        return cues;
    }

    private static void finish(Cue c, StringBuilder text, List<Cue> out) {
        if (c == null) return;
        String t = clean(text.toString());
        if (!t.isEmpty()) { c.text = t; out.add(c); }
    }

    static String clean(String t) {
        return t.replaceAll("<[^>]+>", "").replaceAll("\\{[^}]*\\}", "").replaceAll("\\s+", " ").trim();
    }

    private static long ms(Matcher m, int g) {
        long h = m.group(g) == null ? 0 : Long.parseLong(m.group(g));
        long min = Long.parseLong(m.group(g + 1));
        long sec = Long.parseLong(m.group(g + 2));
        String f = m.group(g + 3);
        while (f.length() < 3) f = f + "0";
        return ((h * 60 + min) * 60 + sec) * 1000 + Long.parseLong(f);
    }

    static String format(List<Cue> cues) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cues.size(); i++) {
            Cue c = cues.get(i);
            sb.append(i + 1).append('\n')
              .append(time(c.startMs)).append(" --> ").append(time(c.endMs)).append('\n')
              .append(c.text).append("\n\n");
        }
        return sb.toString();
    }

    static String time(long ms) {
        return String.format(Locale.US, "%02d:%02d:%02d,%03d",
                ms / 3600000, (ms / 60000) % 60, (ms / 1000) % 60, ms % 1000);
    }
}

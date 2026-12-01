package com.khmerstory.translator;

import java.util.ArrayList;
import java.util.List;

/** Splits a long story into chunks on paragraph / sentence boundaries. */
final class TextChunker {
    private TextChunker() {}

    static List<String> split(String text, int maxChars) {
        List<String> chunks = new ArrayList<>();
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        StringBuilder current = new StringBuilder();
        for (String paragraph : normalized.split("\n", -1)) {
            if (paragraph.length() > maxChars) {
                flush(current, chunks);
                for (String piece : splitLongParagraph(paragraph, maxChars)) chunks.add(piece);
                continue;
            }
            if (current.length() + paragraph.length() + 1 > maxChars) flush(current, chunks);
            if (current.length() > 0) current.append('\n');
            current.append(paragraph);
        }
        flush(current, chunks);
        return chunks;
    }

    private static void flush(StringBuilder current, List<String> chunks) {
        if (current.length() > 0 && current.toString().trim().length() > 0) chunks.add(current.toString());
        current.setLength(0);
    }

    /** Break one huge paragraph after Chinese/Latin sentence punctuation. */
    private static List<String> splitLongParagraph(String paragraph, int maxChars) {
        List<String> out = new ArrayList<>();
        int start = 0;
        while (start < paragraph.length()) {
            int end = Math.min(start + maxChars, paragraph.length());
            if (end < paragraph.length()) {
                int cut = -1;
                for (int i = end - 1; i > start + maxChars / 2; i--) {
                    char c = paragraph.charAt(i);
                    if (c == '。' || c == '！' || c == '？' || c == '；' || c == '…' || c == '”'
                            || c == '.' || c == '!' || c == '?') { cut = i + 1; break; }
                }
                if (cut > 0) end = cut;
            }
            out.add(paragraph.substring(start, end));
            start = end;
        }
        return out;
    }
}

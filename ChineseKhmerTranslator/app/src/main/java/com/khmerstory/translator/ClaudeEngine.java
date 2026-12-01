package com.khmerstory.translator;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.MessageCreateParams;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Literary-quality translation with Claude via the official Anthropic Java SDK.
 * Needs the user's own API key (console.anthropic.com).
 */
final class ClaudeEngine implements TranslationEngine {
    static final String MODEL = "claude-opus-5-5";

    private static final String SYSTEM_PROMPT =
            "You are a professional literary translator who translates Chinese novels and stories "
            + "(including web novels: wuxia, xianxia, romance, modern) into natural, fluent Khmer (ភាសាខ្មែរ) "
            + "for Cambodian readers.\n\n"
            + "Rules:\n"
            + "- Output ONLY the Khmer translation. No notes, no explanations, no Chinese text, no romanization.\n"
            + "- Keep the exact paragraph structure: one translated paragraph per source paragraph, same order, "
            + "same blank lines.\n"
            + "- Translate meaning and tone, not word-for-word. Dialogue should sound like natural spoken Khmer; "
            + "narration should read like a published Khmer novel.\n"
            + "- Use appropriate Khmer register for social rank (king, master, elder, servant) as the context implies.\n"
            + "- Transliterate personal and place names into Khmer script by their Mandarin pronunciation, "
            + "and keep each name spelled the same way every time.\n"
            + "- Cultivation / martial-arts terms (e.g. 修炼, 丹田, 筑基, 宗门) should use a consistent Khmer rendering.\n"
            + "- If a glossary is provided, always use its Khmer spellings exactly.";

    private static final String SUBTITLE_PROMPT =
            "You translate Chinese film / drama subtitles into natural spoken Khmer (ភាសាខ្មែរ) "
            + "that will be read aloud as a Khmer voice-over.\n\n"
            + "Each input line has the form `<number>\\t<Chinese text>`. Reply with exactly one line per "
            + "input line in the form `<number>\\t<Khmer translation>` — same numbers, same order, nothing else.\n"
            + "- Keep each line about as short as the original so it can be spoken in the same time; "
            + "prefer concise, everyday spoken Khmer.\n"
            + "- Never merge or split lines, never add notes or romanization.\n"
            + "- Transliterate names into Khmer script by Mandarin pronunciation, consistently.\n"
            + "- If a glossary is provided, always use its Khmer spellings exactly.";

    private final AnthropicClient client;
    private final String glossary;

    ClaudeEngine(String apiKey, String glossary) {
        this.client = AnthropicOkHttpClient.builder()
                .apiKey(apiKey)
                .timeout(Duration.ofMinutes(5))
                .maxRetries(3)
                .build();
        this.glossary = glossary == null ? "" : glossary.trim();
    }

    @Override public int chunkSize() { return 3000; }

    @Override public String translate(String chunk, String previousKhmer) throws Exception {
        StringBuilder user = new StringBuilder();
        if (!glossary.isEmpty()) {
            user.append("<glossary>\n").append(glossary).append("\n</glossary>\n\n");
        }
        if (previousKhmer != null && !previousKhmer.isEmpty()) {
            user.append("<previous_translation_for_context>\n").append(previousKhmer)
                .append("\n</previous_translation_for_context>\n\n");
        }
        user.append("Translate this Chinese text into Khmer:\n<source>\n").append(chunk).append("\n</source>");

        return call(SYSTEM_PROMPT, user.toString());
    }

    /** Translates subtitle lines one-to-one. Missing lines come back as null. */
    List<String> translateLines(List<String> lines, String previousKhmer) throws Exception {
        StringBuilder user = new StringBuilder();
        if (!glossary.isEmpty()) user.append("<glossary>\n").append(glossary).append("\n</glossary>\n\n");
        if (previousKhmer != null && !previousKhmer.isEmpty()) {
            user.append("<previous_lines_for_context>\n").append(previousKhmer)
                .append("\n</previous_lines_for_context>\n\n");
        }
        user.append("<subtitles>\n");
        for (int i = 0; i < lines.size(); i++) {
            user.append(i + 1).append('\t').append(lines.get(i).replace('\n', ' ')).append('\n');
        }
        user.append("</subtitles>");
        String reply = call(SUBTITLE_PROMPT, user.toString());
        Map<Integer, String> byNumber = new HashMap<>();
        for (String line : reply.split("\n")) {
            String t = line.trim();
            int tab = t.indexOf('\t');
            if (tab <= 0) continue;
            try {
                byNumber.put(Integer.parseInt(t.substring(0, tab).trim()), t.substring(tab + 1).trim());
            } catch (NumberFormatException ignored) {}
        }
        List<String> out = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) out.add(byNumber.get(i + 1));
        return out;
    }

    private String call(String system, String user) throws Exception {
        MessageCreateParams params = MessageCreateParams.builder()
                .model(MODEL)
                .maxTokens(16000L)
                .system(system)
                .outputConfig(BetaOutputConfig.builder().effort(BetaOutputConfig.Effort.MEDIUM).build())
                // Server-side fallback if the model declines a passage
                .addBeta("server-side-fallback-2026-07-01")
                .fallbacksDefault()
                .addUserMessage(user)
                .build();

        BetaMessage response = client.beta().messages().create(params);
        if (response.stopReason().isPresent() && BetaStopReason.REFUSAL.equals(response.stopReason().get())) {
            throw new Exception("Claude បានបដិសេធផ្នែកនេះ (refusal)");
        }
        StringBuilder out = new StringBuilder();
        response.content().forEach(block -> block.text().ifPresent(t -> out.append(t.text())));
        if (response.stopReason().isPresent() && BetaStopReason.MAX_TOKENS.equals(response.stopReason().get())) {
            out.append("\n[…ការបកប្រែត្រូវបានកាត់ខ្លី…]");
        }
        return out.toString().trim();
    }

    void close() { client.close(); }
}

package com.khmerstory.translator;

import org.json.JSONArray;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Free Google Translate web endpoint (no key). Fast but literal; good for a quick draft.
 * The endpoint is unofficial and may rate-limit heavy use.
 */
final class GoogleEngine implements TranslationEngine {
    private static final String ENDPOINT =
            "https://translate.googleapis.com/translate_a/single?client=gtx&sl=zh-CN&tl=km&dt=t";

    @Override public int chunkSize() { return 1500; }

    @Override public String translate(String chunk, String previousKhmer) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(ENDPOINT).openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(60000);
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8");
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android)");
        byte[] body = ("q=" + URLEncoder.encode(chunk, "UTF-8")).getBytes(StandardCharsets.UTF_8);
        try (OutputStream os = conn.getOutputStream()) { os.write(body); }
        int code = conn.getResponseCode();
        if (code != 200) {
            throw new Exception("Google HTTP " + code + (code == 429 ? " (ស្នើច្រើនពេក សូមរង់ចាំបន្តិច)" : ""));
        }
        String json;
        try (InputStream in = conn.getInputStream()) { json = readAll(in); }
        finally { conn.disconnect(); }

        JSONArray sentences = new JSONArray(json).getJSONArray(0);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < sentences.length(); i++) {
            JSONArray s = sentences.optJSONArray(i);
            if (s != null && !s.isNull(0)) out.append(s.optString(0));
        }
        return out.toString();
    }

    private static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) > 0) buf.write(b, 0, n);
        return buf.toString("UTF-8");
    }
}

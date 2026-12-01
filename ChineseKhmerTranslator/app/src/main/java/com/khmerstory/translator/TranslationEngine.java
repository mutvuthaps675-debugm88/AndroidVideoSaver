package com.khmerstory.translator;

/** One translation backend. Implementations are called from a worker thread. */
interface TranslationEngine {
    /** Max source characters per request. */
    int chunkSize();

    /**
     * @param chunk Chinese source text (one or more paragraphs)
     * @param previousKhmer tail of the previous translated chunk, for consistency (may be empty)
     */
    String translate(String chunk, String previousKhmer) throws Exception;
}

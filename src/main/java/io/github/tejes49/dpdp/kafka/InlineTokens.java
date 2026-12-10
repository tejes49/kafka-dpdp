package io.github.tejes49.dpdp.kafka;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.tejes49.dpdp.crypto.FieldEncryptor;

/**
 * Inline tokens: encrypted pieces of personal data inside a longer text (free-text mode).
 *
 * <pre>[[enc:v1:&lt;subjectId&gt;:&lt;base64(iv + ciphertext)&gt;]]</pre>
 *
 * <p>The part between {@code [[} and {@code ]]} is exactly a 0.1.0 encrypted value made by
 * {@link FieldEncryptor}. Only text with this full shape is a token: the subject ID has no
 * {@code [} or {@code ]}, and the data is valid-looking Base64. Anything else, such as
 * {@code [[enc:v1: hello]]}, is ordinary text.
 */
final class InlineTokens {

    static final String OPEN = "[[";
    static final String CLOSE = "]]";

    private static final String START = OPEN + FieldEncryptor.PREFIX;

    /**
     * {@code [[enc:v1:} + subject (no brackets; may contain ":") + {@code :} + Base64 + {@code ]]}.
     * Base64 has no ":" or "]", so the subject ends at the last ":" before the data.
     */
    private static final Pattern TOKEN = Pattern.compile(
            Pattern.quote(START)
            + "[^\\[\\]]+?:"
            + "(?:[A-Za-z0-9+/]{4})+(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?"
            + Pattern.quote(CLOSE));

    /** Where one token is in a text, and the encrypted value inside it. */
    record Token(int start, int end, String encrypted) {
    }

    private InlineTokens() {
    }

    /** Wraps an {@code enc:v1:...} value as an inline token. */
    static String wrap(String encrypted) {
        return OPEN + encrypted + CLOSE;
    }

    /** Tells whether a subject ID can be put inside a token. */
    static boolean isUsableSubject(String subjectId) {
        return subjectId.indexOf('[') < 0 && subjectId.indexOf(']') < 0;
    }

    /** Finds every token in {@code text}, from left to right. */
    static List<Token> find(String text) {
        if (text == null || !text.contains(START)) {
            return List.of(); // fast path: almost every text has no token
        }
        List<Token> tokens = new ArrayList<>();
        Matcher m = TOKEN.matcher(text);
        while (m.find()) {
            tokens.add(new Token(m.start(), m.end(),
                    text.substring(m.start() + OPEN.length(), m.end() - CLOSE.length())));
        }
        return tokens;
    }
}

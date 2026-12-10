package io.github.tejes49.dpdp.kafka;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import javax.crypto.SecretKey;

import org.apache.kafka.common.errors.SerializationException;
import org.apache.kafka.common.serialization.Serializer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;

import io.github.tejes49.dpdp.crypto.FieldEncryptionException;
import io.github.tejes49.dpdp.crypto.FieldEncryptor;
import io.github.tejes49.dpdp.detect.PiiMatch;
import io.github.tejes49.dpdp.detect.PiiScanner;
import io.github.tejes49.dpdp.keys.KeyStore;
import io.github.tejes49.dpdp.keys.SubjectErasedException;

/**
 * A Kafka value serializer that turns a message into JSON bytes and encrypts every field
 * that holds personal data, before the message leaves your application.
 *
 * <p>It walks the whole JSON tree, including nested objects and arrays. Every text value,
 * and every whole number (an Aadhaar or phone number is sometimes sent as a number), is
 * given to the {@link PiiScanner}. Matches are replaced by
 * {@code enc:v1:<subjectId>:<base64>}, encrypted with the subject's key. Numbers that are
 * encrypted become strings. Everything else is left as it is.
 *
 * <p><b>Free-text mode</b> ({@value DpdpConfig#FREETEXT_ENABLED}, off by default): a text
 * that is not personal data as a whole, such as {@code "Call me on 98765 43210"}, is searched
 * for personal data inside it, and only those parts are replaced, by inline tokens:
 * {@code "Call me on [[enc:v1:C-1001:<base64>]]"}. The part inside {@code [[ ]]} is a normal
 * {@code enc:v1} value. Whole-field matches keep the 0.1.0 format, without brackets.
 *
 * <p>Inline tokens already in a text (for example when a message is sent again) are kept, but
 * only if they belong to this message's subject and that subject's key decrypts them;
 * otherwise the send fails. So a fake token typed into a text can never reach consumers.
 *
 * <p>Accepted values:
 * <ul>
 *   <li>{@code String} or {@code byte[]}: parsed as JSON text;</li>
 *   <li>{@link JsonNode}: copied, so your object is not changed;</li>
 *   <li>anything else ({@code Map}, your own classes): converted with Jackson;</li>
 *   <li>{@code null}: stays {@code null} (a Kafka tombstone).</li>
 * </ul>
 *
 * <p>The send fails with {@link SerializationException}, rather than letting personal data
 * through unencrypted, if: the JSON is invalid; it contains personal data but no subject ID;
 * the subject ID is itself personal data; or the subject was erased. In free-text mode also
 * if the subject ID contains {@code [} or {@code ]}, which inline tokens cannot hold.
 *
 * <p>Use it either from properties (Kafka calls {@link #configure}) or by passing an instance
 * built with {@link #DpdpSerializer(KeyStore, PiiScanner, String)} to the producer.
 * It is thread-safe.
 */
public class DpdpSerializer implements Serializer<Object> {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private KeyStore keyStore;
    private boolean ownsKeyStore; // true when we created it, so we must close it
    private PiiScanner scanner;
    private String[] subjectPath;
    private PiiScanner freeTextScanner; // null when free-text mode is off

    /** For Kafka: creates an empty serializer that is set up by {@link #configure}. */
    public DpdpSerializer() {
    }

    /**
     * Creates a ready-to-use serializer, without {@link #configure}.
     *
     * @param keyStore     where subject keys come from
     * @param scanner      which personal data to look for
     * @param subjectField JSON field holding the subject ID; dots for nested fields
     */
    public DpdpSerializer(KeyStore keyStore, PiiScanner scanner, String subjectField) {
        this(keyStore, scanner, subjectField, null);
    }

    /**
     * Creates a ready-to-use serializer with free-text mode, without {@link #configure}.
     *
     * @param keyStore        where subject keys come from
     * @param scanner         which personal data to look for in whole fields
     * @param subjectField    JSON field holding the subject ID; dots for nested fields
     * @param freeTextScanner which personal data to look for inside longer texts, or
     *                        {@code null} to turn free-text mode off
     * @since 0.2.0
     */
    public DpdpSerializer(KeyStore keyStore, PiiScanner scanner, String subjectField,
            PiiScanner freeTextScanner) {
        setUp(keyStore, scanner, subjectField, freeTextScanner);
    }

    @Override
    public void configure(Map<String, ?> configs, boolean isKey) {
        DpdpConfig config = new DpdpConfig(configs);
        String subjectField = config.subjectField(); // check settings before starting a key store
        PiiScanner configuredScanner = config.scanner();
        PiiScanner configuredFreeText = config.freeTextScanner().orElse(null);
        setUp(config.keyStore(), configuredScanner, subjectField, configuredFreeText);
        this.ownsKeyStore = true;
    }

    /** Closes the key store if this serializer created it through {@link #configure}. */
    @Override
    public void close() {
        if (ownsKeyStore && keyStore instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception e) {
                throw new SerializationException("Could not close the key store", e);
            }
        }
    }

    private void setUp(KeyStore keyStore, PiiScanner scanner, String subjectField,
            PiiScanner freeTextScanner) {
        this.keyStore = Objects.requireNonNull(keyStore, "keyStore");
        this.scanner = Objects.requireNonNull(scanner, "scanner");
        this.freeTextScanner = freeTextScanner;
        if (subjectField == null || subjectField.isBlank()) {
            throw new IllegalArgumentException("subjectField must not be empty");
        }
        this.subjectPath = subjectField.split("\\.");
    }

    @Override
    public byte[] serialize(String topic, Object data) {
        if (keyStore == null) {
            throw new IllegalStateException("DpdpSerializer is not configured");
        }
        if (data == null) {
            return null;
        }
        JsonNode root = toTree(data);
        new Walk(root).protect(root);
        try {
            return MAPPER.writeValueAsBytes(root);
        } catch (IOException e) {
            throw new SerializationException("Could not write JSON", e);
        }
    }

    private static JsonNode toTree(Object data) {
        try {
            if (data instanceof String s) {
                return MAPPER.readTree(s);
            }
            if (data instanceof byte[] b) {
                return MAPPER.readTree(b);
            }
            if (data instanceof JsonNode node) {
                return node.deepCopy();
            }
            return MAPPER.valueToTree(data);
        } catch (IOException | IllegalArgumentException e) {
            throw new SerializationException("Value is not valid JSON", e);
        }
    }

    /**
     * One pass over one message. Finds the subject ID and its key only when the first
     * personal-data field is found, so messages without personal data need no subject.
     */
    private final class Walk {
        private final JsonNode root;
        private String subjectId;
        private SecretKey key;

        Walk(JsonNode root) {
            this.root = root;
        }

        void protect(JsonNode node) {
            if (node instanceof ObjectNode object) {
                for (Map.Entry<String, JsonNode> field : object.properties()) {
                    encryptIfPii(field.getValue()).ifPresentOrElse(
                            field::setValue,
                            () -> protect(field.getValue()));
                }
            } else if (node instanceof ArrayNode array) {
                for (int i = 0; i < array.size(); i++) {
                    int index = i;
                    encryptIfPii(array.get(i)).ifPresentOrElse(
                            encrypted -> array.set(index, encrypted),
                            () -> protect(array.get(index)));
                }
            }
        }

        /** Returns the encrypted replacement, or empty if the value needs no change. */
        private Optional<JsonNode> encryptIfPii(JsonNode value) {
            if (!value.isTextual() && !value.isIntegralNumber()) {
                return Optional.empty();
            }
            String text = value.asText();
            if (FieldEncryptor.isEncrypted(text)) {
                return Optional.empty();
            }
            if (scanner.scan(text).isPresent()) { // the whole value: 0.1.0 format
                ensureKey();
                return Optional.of(TextNode.valueOf(FieldEncryptor.encrypt(subjectId, key, text)));
            }
            if (value.isTextual()) {
                String protectedText = protectText(text);
                if (!protectedText.equals(text)) {
                    return Optional.of(TextNode.valueOf(protectedText));
                }
            }
            return Optional.empty();
        }

        /**
         * Checks the inline tokens already in the text, and in free-text mode replaces the
         * personal data between them by new tokens.
         */
        private String protectText(String text) {
            List<InlineTokens.Token> tokens = InlineTokens.find(text);
            for (InlineTokens.Token token : tokens) {
                checkExistingToken(token.encrypted());
            }
            if (freeTextScanner == null) {
                return text;
            }
            StringBuilder out = new StringBuilder(text.length());
            int pos = 0;
            for (InlineTokens.Token token : tokens) {
                appendProtected(out, text.substring(pos, token.start())); // the plain text before it
                out.append(text, token.start(), token.end());            // the token, unchanged
                pos = token.end();
            }
            appendProtected(out, text.substring(pos));
            return out.toString();
        }

        /** Appends plain text (no tokens in it), with each piece of personal data as a token. */
        private void appendProtected(StringBuilder out, String plain) {
            List<PiiMatch> matches = freeTextScanner.findAll(plain);
            if (matches.isEmpty()) {
                out.append(plain);
                return;
            }
            ensureKey();
            if (!InlineTokens.isUsableSubject(subjectId)) {
                throw new SerializationException("Subject ID '" + subjectId
                        + "' contains [ or ], which inline tokens cannot hold");
            }
            int pos = 0;
            for (PiiMatch m : matches) {
                out.append(plain, pos, m.start());
                String piece = plain.substring(m.start(), m.end());
                out.append(InlineTokens.wrap(FieldEncryptor.encrypt(subjectId, key, piece)));
                pos = m.end();
            }
            out.append(plain, pos, plain.length());
        }

        /** A token already in the text must be this subject's and decrypt with its key. */
        private void checkExistingToken(String encrypted) {
            ensureKey();
            String tokenSubject = FieldEncryptor.subjectIdOf(encrypted);
            if (!tokenSubject.equals(subjectId)) {
                throw new SerializationException("Text contains an inline token of another subject ('"
                        + tokenSubject + "'); only this message's subject is allowed");
            }
            try {
                FieldEncryptor.decrypt(encrypted, key);
            } catch (FieldEncryptionException e) {
                throw new SerializationException(
                        "Text contains an inline token that this subject's key cannot decrypt", e);
            }
        }

        private void ensureKey() {
            if (key != null) {
                return;
            }
            subjectId = readSubjectId();
            try {
                key = keyStore.getOrCreate(subjectId);
            } catch (SubjectErasedException e) {
                throw new SerializationException(
                        "Refusing to write personal data for an erased subject", e);
            }
        }

        private String readSubjectId() {
            JsonNode node = root;
            for (String part : subjectPath) {
                node = node == null ? null : node.get(part);
            }
            String field = String.join(".", subjectPath);
            if (node == null || !(node.isTextual() || node.isIntegralNumber()) || node.asText().isEmpty()) {
                throw new SerializationException("Message contains personal data but no subject ID in field '"
                        + field + "' (must be a non-empty string or whole number)");
            }
            String id = node.asText();
            if (scanner.scan(id).isPresent() || FieldEncryptor.isEncrypted(id)
                    || !InlineTokens.find(id).isEmpty()
                    || (freeTextScanner != null && !freeTextScanner.findAll(id).isEmpty())) {
                // The subject ID is stored in plain text inside every encrypted value,
                // so it must not be personal data itself.
                throw new SerializationException("Subject ID in field '" + field
                        + "' looks like personal data; use an opaque ID such as a customer number");
            }
            return id;
        }
    }
}

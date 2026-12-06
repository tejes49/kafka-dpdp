package io.github.tejes49.dpdp.kafka;

import java.io.IOException;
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

import io.github.tejes49.dpdp.crypto.FieldEncryptor;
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
 * the subject ID is itself personal data; or the subject was erased.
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
        setUp(keyStore, scanner, subjectField);
    }

    @Override
    public void configure(Map<String, ?> configs, boolean isKey) {
        DpdpConfig config = new DpdpConfig(configs);
        String subjectField = config.subjectField(); // check settings before starting a key store
        PiiScanner configuredScanner = config.scanner();
        setUp(config.keyStore(), configuredScanner, subjectField);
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

    private void setUp(KeyStore keyStore, PiiScanner scanner, String subjectField) {
        this.keyStore = Objects.requireNonNull(keyStore, "keyStore");
        this.scanner = Objects.requireNonNull(scanner, "scanner");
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

        /** Returns the encrypted replacement, or empty if the value is not personal data. */
        private Optional<JsonNode> encryptIfPii(JsonNode value) {
            if (!value.isTextual() && !value.isIntegralNumber()) {
                return Optional.empty();
            }
            String text = value.asText();
            if (FieldEncryptor.isEncrypted(text) || scanner.scan(text).isEmpty()) {
                return Optional.empty();
            }
            ensureKey();
            return Optional.of(TextNode.valueOf(FieldEncryptor.encrypt(subjectId, key, text)));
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
            if (scanner.scan(id).isPresent() || FieldEncryptor.isEncrypted(id)) {
                // The subject ID is stored in plain text inside every encrypted value,
                // so it must not be personal data itself.
                throw new SerializationException("Subject ID in field '" + field
                        + "' looks like personal data; use an opaque ID such as a customer number");
            }
            return id;
        }
    }
}

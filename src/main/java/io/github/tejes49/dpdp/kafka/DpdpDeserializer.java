package io.github.tejes49.dpdp.kafka;

import java.io.IOException;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import javax.crypto.SecretKey;

import org.apache.kafka.common.errors.SerializationException;
import org.apache.kafka.common.serialization.Deserializer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;

import io.github.tejes49.dpdp.crypto.FieldEncryptionException;
import io.github.tejes49.dpdp.crypto.FieldEncryptor;
import io.github.tejes49.dpdp.keys.KeyStore;

/**
 * A Kafka value deserializer that reads JSON written by {@link DpdpSerializer} and decrypts
 * every {@code enc:v1:...} value, anywhere in the tree (nested objects and arrays included).
 *
 * <p>For each encrypted value, the subject's key is looked up with {@link KeyStore#find}:
 * <ul>
 *   <li>key found: the value is decrypted back to the original text;</li>
 *   <li>no key, and the subject was forgotten: the value becomes {@value #ERASED};</li>
 *   <li>no key, but the subject was <em>not</em> forgotten: {@link SerializationException}.
 *       This means the key store is wrong (for example an {@code InMemoryKeyStore} that was
 *       restarted or is not the one the producer used), and silently showing {@value #ERASED}
 *       would hide that mistake.</li>
 * </ul>
 * Tampered or malformed encrypted values also cause a {@link SerializationException}.
 *
 * <p>Values that were sent as JSON numbers come back as strings. {@code null} stays
 * {@code null}. Only {@value DpdpConfig#KEYSTORE_CLASS} is read from the configuration.
 * It is thread-safe.
 */
public class DpdpDeserializer implements Deserializer<JsonNode> {

    /** Shown in place of a value whose subject was forgotten. */
    public static final String ERASED = "[ERASED]";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private KeyStore keyStore;
    private boolean ownsKeyStore; // true when we created it, so we must close it

    /** For Kafka: creates an empty deserializer that is set up by {@link #configure}. */
    public DpdpDeserializer() {
    }

    /**
     * Creates a ready-to-use deserializer, without {@link #configure}.
     *
     * @param keyStore where subject keys come from; must hold the keys the producer used
     */
    public DpdpDeserializer(KeyStore keyStore) {
        this.keyStore = Objects.requireNonNull(keyStore, "keyStore");
    }

    @Override
    public void configure(Map<String, ?> configs, boolean isKey) {
        this.keyStore = new DpdpConfig(configs).keyStore();
        this.ownsKeyStore = true;
    }

    /** Closes the key store if this deserializer created it through {@link #configure}. */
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

    @Override
    public JsonNode deserialize(String topic, byte[] data) {
        if (keyStore == null) {
            throw new IllegalStateException("DpdpDeserializer is not configured");
        }
        if (data == null) {
            return null;
        }
        JsonNode root;
        try {
            root = MAPPER.readTree(data);
        } catch (IOException e) {
            throw new SerializationException("Value is not valid JSON", e);
        }
        if (root == null || root.isMissingNode()) { // empty byte array
            return null;
        }
        reveal(root);
        return root;
    }

    /** Walks the tree and replaces every encrypted value in place. */
    private void reveal(JsonNode node) {
        if (node instanceof ObjectNode object) {
            for (Map.Entry<String, JsonNode> field : object.properties()) {
                decryptIfEncrypted(field.getValue()).ifPresentOrElse(
                        field::setValue,
                        () -> reveal(field.getValue()));
            }
        } else if (node instanceof ArrayNode array) {
            for (int i = 0; i < array.size(); i++) {
                int index = i;
                decryptIfEncrypted(array.get(i)).ifPresentOrElse(
                        plain -> array.set(index, plain),
                        () -> reveal(array.get(index)));
            }
        }
    }

    /** Returns the replacement for an encrypted value, or empty if it is not encrypted. */
    private Optional<JsonNode> decryptIfEncrypted(JsonNode value) {
        if (!value.isTextual() || !FieldEncryptor.isEncrypted(value.asText())) {
            return Optional.empty();
        }
        String encrypted = value.asText();
        try {
            String subjectId = FieldEncryptor.subjectIdOf(encrypted);
            Optional<SecretKey> key = keyStore.find(subjectId);
            if (key.isPresent()) {
                return Optional.of(TextNode.valueOf(FieldEncryptor.decrypt(encrypted, key.get())));
            }
            if (keyStore.isForgotten(subjectId)) {
                return Optional.of(TextNode.valueOf(ERASED));
            }
            throw new SerializationException("No key for subject '" + subjectId
                    + "' and it was not forgotten: is this the same KeyStore the producer used?");
        } catch (FieldEncryptionException e) {
            throw new SerializationException("Could not decrypt a value (tampered or malformed)", e);
        }
    }
}

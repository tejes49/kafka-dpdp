package io.github.tejes49.dpdp.kafka;

import java.util.Map;

import org.apache.kafka.common.config.AbstractConfig;
import org.apache.kafka.common.config.ConfigDef;
import org.apache.kafka.common.config.ConfigDef.Importance;
import org.apache.kafka.common.config.ConfigDef.Type;
import org.apache.kafka.common.config.ConfigException;

import io.github.tejes49.dpdp.detect.PiiScanner;
import io.github.tejes49.dpdp.keys.InMemoryKeyStore;
import io.github.tejes49.dpdp.keys.KeyStore;

/**
 * The settings for {@link DpdpSerializer} (and later the deserializer). Put them in the same
 * properties you give to the Kafka producer or consumer:
 *
 * <pre>
 * props.put("value.serializer", DpdpSerializer.class.getName());
 * props.put(DpdpConfig.SUBJECT_FIELD, "customerId");
 * props.put(DpdpConfig.DETECT, "AADHAAR,PAN");
 * </pre>
 */
public final class DpdpConfig extends AbstractConfig {

    /**
     * Required. The JSON field that holds the subject (person) ID, for example
     * {@code customerId}. Use dots for nested fields: {@code customer.id}.
     * It must be an opaque ID, not personal data such as a phone number.
     */
    public static final String SUBJECT_FIELD = "dpdp.subject.field";

    /** Which kinds of personal data to encrypt, comma-separated. Default: all of them. */
    public static final String DETECT = "dpdp.detect";

    /**
     * The {@link KeyStore} class to use; it needs a public no-argument constructor.
     * Default: {@link InMemoryKeyStore} (keys are lost on restart, so for tests and demos only).
     */
    public static final String KEYSTORE_CLASS = "dpdp.keystore.class";

    static final String DETECT_DEFAULT = "AADHAAR,PAN,UPI,PHONE";

    private static final ConfigDef DEFINITION = new ConfigDef()
            .define(SUBJECT_FIELD, Type.STRING, ConfigDef.NO_DEFAULT_VALUE,
                    new ConfigDef.NonEmptyString(), Importance.HIGH,
                    "JSON field holding the subject ID; dots for nested fields, e.g. customer.id")
            .define(DETECT, Type.STRING, DETECT_DEFAULT, DpdpConfig::validateDetect,
                    Importance.MEDIUM, "Comma-separated PII types to encrypt: AADHAAR, PAN, UPI, PHONE")
            .define(KEYSTORE_CLASS, Type.CLASS, InMemoryKeyStore.class, Importance.HIGH,
                    "KeyStore implementation with a public no-argument constructor");

    /**
     * @param props the producer or consumer properties; unrelated keys are ignored
     * @throws ConfigException if a setting is missing or invalid
     */
    public DpdpConfig(Map<?, ?> props) {
        super(DEFINITION, props, false); // false = do not print every setting to the log
    }

    /**
     * @return the subject field path, e.g. {@code customer.id}
     */
    public String subjectField() {
        return getString(SUBJECT_FIELD);
    }

    /**
     * @return a scanner for the configured PII types
     */
    public PiiScanner scanner() {
        return PiiScanner.fromConfig(getString(DETECT));
    }

    /**
     * @return a new instance of the configured key store
     * @throws ConfigException if the class is not a {@link KeyStore} or cannot be created
     */
    public KeyStore keyStore() {
        try {
            return getConfiguredInstance(KEYSTORE_CLASS, KeyStore.class);
        } catch (RuntimeException e) {
            throw new ConfigException(KEYSTORE_CLASS, getClass(KEYSTORE_CLASS).getName(),
                    "cannot create a KeyStore from this class: " + e.getMessage());
        }
    }

    /**
     * @return the definition of every setting, for documentation tools
     */
    public static ConfigDef configDef() {
        return new ConfigDef(DEFINITION);
    }

    private static void validateDetect(String name, Object value) {
        try {
            PiiScanner.fromConfig((String) value);
        } catch (IllegalArgumentException e) {
            throw new ConfigException(name, value, e.getMessage());
        }
    }
}

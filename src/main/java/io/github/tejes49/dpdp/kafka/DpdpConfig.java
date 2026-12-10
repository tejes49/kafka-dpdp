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
     * Required by {@link DpdpSerializer}; not used by {@link DpdpDeserializer}, which reads the
     * subject ID from each encrypted value. The JSON field that holds the subject (person) ID, for example
     * {@code customerId}. Use dots for nested fields: {@code customer.id}.
     * It must be an opaque ID, not personal data such as a phone number.
     */
    public static final String SUBJECT_FIELD = "dpdp.subject.field";

    /**
     * Which kinds of personal data to encrypt, comma-separated: AADHAAR, PAN, UPI, PHONE, GSTIN.
     * Default: {@code AADHAAR,PAN,UPI,PHONE}. GSTIN (added in 0.2.0) is opt-in, so upgrading
     * does not change what gets encrypted: {@code dpdp.detect=AADHAAR,PAN,UPI,PHONE,GSTIN}.
     */
    public static final String DETECT = "dpdp.detect";

    /**
     * The {@link KeyStore} class to use; it needs a public no-argument constructor.
     * Default: {@link InMemoryKeyStore} (keys are lost on restart, so for tests and demos only).
     * For production use {@code io.github.tejes49.dpdp.keys.KafkaKeyStore}, which reads
     * {@code bootstrap.servers} from the same properties and the master key from the
     * {@code DPDP_MASTER_KEY} environment variable.
     */
    public static final String KEYSTORE_CLASS = "dpdp.keystore.class";

    static final String DETECT_DEFAULT = "AADHAAR,PAN,UPI,PHONE";

    private static final ConfigDef DEFINITION = new ConfigDef()
            .define(SUBJECT_FIELD, Type.STRING, null,
                    new ConfigDef.NonEmptyString(), Importance.HIGH,
                    "JSON field holding the subject ID; dots for nested fields, e.g. customer.id")
            .define(DETECT, Type.STRING, DETECT_DEFAULT, DpdpConfig::validateDetect,
                    Importance.MEDIUM, "Comma-separated PII types to encrypt: AADHAAR, PAN, UPI, PHONE, GSTIN "
                    + "(GSTIN is not in the default)")
            .define(KEYSTORE_CLASS, Type.CLASS, InMemoryKeyStore.class, Importance.HIGH,
                    "KeyStore implementation with a public no-argument constructor");

    /**
     * Reads and checks the {@code dpdp.*} settings.
     *
     * @param props the producer or consumer properties; unrelated keys are ignored
     * @throws ConfigException if a setting is missing or invalid
     */
    public DpdpConfig(Map<?, ?> props) {
        super(DEFINITION, props, false); // false = do not print every setting to the log
    }

    /**
     * Returns the JSON field that holds the subject ID. Only the serializer needs it.
     *
     * @return the subject field path, e.g. {@code customer.id}
     * @throws ConfigException if {@value #SUBJECT_FIELD} is not set
     */
    public String subjectField() {
        String field = getString(SUBJECT_FIELD);
        if (field == null) {
            throw new ConfigException("Missing required configuration \"" + SUBJECT_FIELD
                    + "\": the JSON field holding the subject ID, e.g. customerId");
        }
        return field;
    }

    /**
     * Creates a scanner for the types listed in {@value #DETECT}.
     *
     * @return a scanner for the configured PII types
     */
    public PiiScanner scanner() {
        return PiiScanner.fromConfig(getString(DETECT));
    }

    /**
     * Creates the configured key store. If the class implements Kafka's {@code Configurable}
     * (like {@code KafkaKeyStore}), its {@code configure} method gets all the properties.
     * The caller owns the result and should close it if it is {@link AutoCloseable}.
     *
     * @return a new instance of the configured key store
     * @throws ConfigException if the class is not a {@link KeyStore} or cannot be created or started
     */
    public KeyStore keyStore() {
        try {
            return getConfiguredInstance(KEYSTORE_CLASS, KeyStore.class);
        } catch (RuntimeException e) {
            ConfigException error = new ConfigException(KEYSTORE_CLASS, getClass(KEYSTORE_CLASS).getName(),
                    "cannot create a KeyStore from this class: " + e.getMessage());
            error.initCause(e); // keep the real reason (e.g. Kafka unreachable, master key missing)
            throw error;
        }
    }

    /**
     * Returns a copy of the definition of every {@code dpdp.*} setting: names, types,
     * defaults and descriptions. Useful for generating documentation.
     *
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

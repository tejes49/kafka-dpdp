package io.github.tejes49.dpdp.kafka;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;

import org.apache.kafka.common.config.ConfigException;
import org.junit.jupiter.api.Test;

import io.github.tejes49.dpdp.detect.PiiType;
import io.github.tejes49.dpdp.keys.InMemoryKeyStore;

class DpdpConfigTest {

    private static Map<String, Object> props(Object... keyValues) {
        Map<String, Object> map = new HashMap<>();
        map.put("bootstrap.servers", "localhost:9092"); // unrelated Kafka settings are ignored
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    @Test
    void configNamesAreStable() {
        // These strings are public API: users put them in their properties files.
        assertEquals("dpdp.subject.field", DpdpConfig.SUBJECT_FIELD);
        assertEquals("dpdp.detect", DpdpConfig.DETECT);
        assertEquals("dpdp.keystore.class", DpdpConfig.KEYSTORE_CLASS);
        assertEquals("dpdp.freetext.enabled", DpdpConfig.FREETEXT_ENABLED);
        assertEquals("dpdp.freetext.detect", DpdpConfig.FREETEXT_DETECT);
    }

    @Test
    void freeTextIsOffByDefault() {
        assertTrue(new DpdpConfig(props()).freeTextScanner().isEmpty());
        assertTrue(new DpdpConfig(props(DpdpConfig.FREETEXT_DETECT, "PAN")).freeTextScanner().isEmpty(),
                "the type list alone does not turn it on");
    }

    @Test
    void freeTextUsesTheDetectListUnlessItHasItsOwn() {
        DpdpConfig same = new DpdpConfig(props(DpdpConfig.FREETEXT_ENABLED, "true", DpdpConfig.DETECT, "AADHAAR,PAN"));
        assertEquals(EnumSet.of(PiiType.AADHAAR, PiiType.PAN), same.freeTextScanner().orElseThrow().enabledTypes());

        DpdpConfig own = new DpdpConfig(props(DpdpConfig.FREETEXT_ENABLED, true,
                DpdpConfig.FREETEXT_DETECT, "aadhaar, pan, upi"));
        assertEquals(EnumSet.of(PiiType.AADHAAR, PiiType.PAN, PiiType.UPI),
                own.freeTextScanner().orElseThrow().enabledTypes());
        // The whole-field list is not affected.
        assertEquals(EnumSet.of(PiiType.AADHAAR, PiiType.PAN, PiiType.UPI, PiiType.PHONE),
                own.scanner().enabledTypes());
    }

    @Test
    void badFreeTextSettingsAreRejected() {
        assertThrows(ConfigException.class, () -> new DpdpConfig(props(DpdpConfig.FREETEXT_DETECT, "PAN,EMAIL")));
        assertThrows(ConfigException.class, () -> new DpdpConfig(props(DpdpConfig.FREETEXT_DETECT, " , ")));
        assertThrows(ConfigException.class, () -> new DpdpConfig(props(DpdpConfig.FREETEXT_ENABLED, "yes please")));
    }

    @Test
    void defaultsDetectEverythingWithAnInMemoryKeyStore() {
        DpdpConfig config = new DpdpConfig(props(DpdpConfig.SUBJECT_FIELD, "customerId"));

        assertEquals("customerId", config.subjectField());
        // Exactly the 0.1.0 types: new types such as GSTIN are opt-in, so upgrading changes nothing.
        assertEquals(EnumSet.of(PiiType.AADHAAR, PiiType.PAN, PiiType.UPI, PiiType.PHONE),
                config.scanner().enabledTypes());
        assertInstanceOf(InMemoryKeyStore.class, config.keyStore());
    }

    @Test
    void readsAllSettings() {
        DpdpConfig config = new DpdpConfig(props(
                DpdpConfig.SUBJECT_FIELD, "customer.id",
                DpdpConfig.DETECT, "aadhaar, pan",
                DpdpConfig.KEYSTORE_CLASS, InMemoryKeyStore.class.getName()));

        assertEquals("customer.id", config.subjectField());
        assertEquals(EnumSet.of(PiiType.AADHAAR, PiiType.PAN), config.scanner().enabledTypes());
        assertInstanceOf(InMemoryKeyStore.class, config.keyStore());
    }

    @Test
    void eachCallMakesANewKeyStore() {
        DpdpConfig config = new DpdpConfig(props(DpdpConfig.SUBJECT_FIELD, "customerId"));

        assertNotSame(config.keyStore(), config.keyStore());
    }

    @Test
    void gstinCanBeEnabled() {
        DpdpConfig config = new DpdpConfig(props(
                DpdpConfig.SUBJECT_FIELD, "customerId",
                DpdpConfig.DETECT, "AADHAAR,PAN,UPI,PHONE,GSTIN"));

        assertEquals(EnumSet.allOf(PiiType.class), config.scanner().enabledTypes());
    }

    @Test
    void subjectFieldIsOptionalUntilItIsAskedFor() {
        DpdpConfig noSubject = new DpdpConfig(props()); // fine for the deserializer

        assertThrows(ConfigException.class, noSubject::subjectField); // what the serializer calls
    }

    @Test
    void emptySubjectFieldIsRejected() {
        assertThrows(ConfigException.class, () -> new DpdpConfig(props(DpdpConfig.SUBJECT_FIELD, "")));
    }

    @Test
    void unknownPiiTypeIsRejected() {
        assertThrows(ConfigException.class, () -> new DpdpConfig(props(
                DpdpConfig.SUBJECT_FIELD, "customerId",
                DpdpConfig.DETECT, "AADHAAR,PASSPORT")));
    }

    @Test
    void keyStoreClassMustBeAKeyStore() {
        DpdpConfig wrongType = new DpdpConfig(props(
                DpdpConfig.SUBJECT_FIELD, "customerId",
                DpdpConfig.KEYSTORE_CLASS, String.class));
        assertThrows(ConfigException.class, wrongType::keyStore);

        assertThrows(ConfigException.class, () -> new DpdpConfig(props(
                DpdpConfig.SUBJECT_FIELD, "customerId",
                DpdpConfig.KEYSTORE_CLASS, "com.example.DoesNotExist")));
    }
}

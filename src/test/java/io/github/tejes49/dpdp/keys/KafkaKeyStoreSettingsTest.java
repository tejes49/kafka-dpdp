package io.github.tejes49.dpdp.keys;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Base64;
import java.util.Map;

import org.apache.kafka.common.config.ConfigException;
import org.apache.kafka.common.config.TopicConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The key topic's settings, checked without a Kafka broker. */
class KafkaKeyStoreSettingsTest {

    private static final long HOUR = 3_600_000L;
    private static final long DAY = 24 * HOUR;

    @Test
    void defaultMinCompactionLagIsSevenDays() {
        assertEquals(7 * DAY, KafkaKeyStore.DEFAULT_MIN_COMPACTION_LAG_MS);
        assertEquals("dpdp.keystore.topic.min.compaction.lag.ms", KafkaKeyStore.MIN_COMPACTION_LAG_MS_CONFIG);
    }

    @Test
    void defaultTopicSettings() {
        Map<String, String> s = KafkaKeyStore.topicSettings(KafkaKeyStore.DEFAULT_MIN_COMPACTION_LAG_MS);

        assertEquals("compact", s.get(TopicConfig.CLEANUP_POLICY_CONFIG));
        assertEquals(String.valueOf(7 * DAY), s.get(TopicConfig.MIN_COMPACTION_LAG_MS_CONFIG));
        assertEquals(String.valueOf(7 * DAY), s.get(TopicConfig.MAX_COMPACTION_LAG_MS_CONFIG));
        assertEquals(String.valueOf(HOUR), s.get(TopicConfig.SEGMENT_MS_CONFIG));
    }

    @ParameterizedTest
    @ValueSource(longs = {0, HOUR, DAY - 1, DAY, 7 * DAY, 30 * DAY})
    void maxCompactionLagIsNeverBelowMinOrBelowOneDay(long minLag) {
        Map<String, String> s = KafkaKeyStore.topicSettings(minLag);
        long min = Long.parseLong(s.get(TopicConfig.MIN_COMPACTION_LAG_MS_CONFIG));
        long max = Long.parseLong(s.get(TopicConfig.MAX_COMPACTION_LAG_MS_CONFIG));

        assertEquals(minLag, min);
        assertTrue(max >= min, "Kafka rejects a topic with max < min");
        assertEquals(Math.max(minLag, DAY), max);
    }

    @Test
    void negativeLagIsRejectedBeforeConnecting() {
        Map<String, Object> config = Map.of(
                "bootstrap.servers", "localhost:1", // never contacted: the settings fail first
                KafkaKeyStore.MIN_COMPACTION_LAG_MS_CONFIG, -1L);
        MasterKey masterKey = MasterKey.fromBase64(Base64.getEncoder().encodeToString(new byte[32]));

        assertThrows(ConfigException.class, () -> new KafkaKeyStore(config, masterKey));
    }
}

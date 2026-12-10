package io.github.tejes49.dpdp.detect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * How fast findAll is on a 10,000-character text, and proof that the speed-up (each built-in
 * detector's {@link TextMatching.Shape}) does not change any result. SAMPLE values only.
 */
class FindAllSpeedTest {

    private static final int TEXT_LENGTH = 10_000;
    /**
     * Average time allowed per call. Locally a call takes a few milliseconds; before the
     * speed-up the CSV-like text took about 140 ms. The budget leaves room for slow CI machines.
     */
    private static final double BUDGET_MS = 50;

    private static final PiiScanner SCANNER = new PiiScanner(EnumSet.allOf(PiiType.class));

    private static final List<PiiDetector> BUILT_IN = List.of(new AadhaarDetector(), new GstinDetector(),
            new PanDetector(), new UpiDetector(), new PhoneDetector());

    /** Repeats {@code unit} until the text is exactly {@value #TEXT_LENGTH} characters. */
    private static String fill(String unit) {
        return unit.repeat(TEXT_LENGTH / unit.length() + 1).substring(0, TEXT_LENGTH);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "The customer called about order 1234 and asked for a refund to the same account. ",
        "PAN ABCPE1234F, Aadhaar 2345 6789 0124, call +91 98765 43210, pay ravi.kumar@okaxis. ",
        "12,ab,34,cd,",          // CSV-like, no spaces: this was the slow case
        "1 2 3 4 5 6 7 8 9 0 ",  // many short numbers separated by single spaces
        "a"                      // one very long word
    })
    void tenThousandCharactersAreScannedQuickly(String unit) {
        String text = fill(unit);
        for (int i = 0; i < 5; i++) {
            SCANNER.findAll(text); // warm up the JIT compiler
        }
        int runs = 10;
        long begin = System.nanoTime();
        for (int i = 0; i < runs; i++) {
            SCANNER.findAll(text);
        }
        double msPerCall = (System.nanoTime() - begin) / 1e6 / runs;
        System.out.printf("findAll on %,d chars of \"%s...\": %.2f ms%n", TEXT_LENGTH,
                unit.substring(0, Math.min(12, unit.length())), msPerCall);
        assertTrue(msPerCall < BUDGET_MS, "took " + msPerCall + " ms per call");
    }

    @Test
    void piiDenseTextStillFindsEverything() {
        String unit = "PAN ABCPE1234F, Aadhaar 2345 6789 0124, call +91 98765 43210, pay ravi.kumar@okaxis. ";
        int units = TEXT_LENGTH / unit.length();
        assertEquals(4 * units, SCANNER.findAll(unit.repeat(units)).size());
    }

    // ---- the shortcut must not change results ----

    /** Wraps a detector so findAll can't recognise it: it then uses the old "try everything" path. */
    private static PiiDetector unrecognised(PiiDetector inner) {
        return new PiiDetector() {
            @Override
            public PiiType type() {
                return inner.type();
            }

            @Override
            public boolean matches(String value) {
                return inner.matches(value);
            }
        };
    }

    private static void assertSameAsTryingEverything(String text) {
        for (PiiDetector detector : BUILT_IN) {
            assertEquals(unrecognised(detector).findAll(text), detector.findAll(text),
                    () -> detector.type() + " differs on: " + text);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "My Aadhaar is 2345 6789 0124, please verify.",
        "Aadhaar 2345-6789-0124 or 2345 6789-0124",
        "GSTIN 27abcpe1234f1zb and 29XYZPA9876K1ZJ, PAN abcpe1234f",
        "Call +91 98765 43210, 091-98765-43210, 0 9876543210 or 98765-43210.",
        "Pay ravi.kumar@okaxis or email ravi.kumar@gmail.com; also r_k-1@ybl, x@y",
        "PAN:ABCPE1234F Phone:9876543210 ORD-9876543210 2349876543210",
        "line1 2345\n6789 0124\ttab 9876543210",
        "+91  98765 43210 and +91 98765  43210"
    })
    void shortcutGivesTheSameMatchesOnSentences(String text) {
        assertSameAsTryingEverything(text);
    }

    @Test
    void shortcutGivesTheSameMatchesOnRandomTexts() {
        // Small alphabet full of characters that matter to the detectors, so matches do happen.
        String alphabet = "0123456789  ABCPEFZKXY abcpez+-._@,:\n";
        String[] seeds = {"234567890124", "9876543210", "ABCPE1234F", "27ABCPE1234F1ZB", "ravi.kumar@okaxis"};
        Random random = new Random(42); // fixed seed: the same texts on every run
        for (int round = 0; round < 3_000; round++) {
            StringBuilder text = new StringBuilder();
            int length = 1 + random.nextInt(60);
            while (text.length() < length) {
                if (random.nextInt(8) == 0) {
                    text.append(seeds[random.nextInt(seeds.length)]);
                } else {
                    text.append(alphabet.charAt(random.nextInt(alphabet.length())));
                }
            }
            assertSameAsTryingEverything(text.toString());
        }
    }

    @Test
    void customDetectorsStillTryEverything() {
        assertEquals(TextMatching.ANY, TextMatching.shapeOf(unrecognised(new PanDetector())));
    }
}

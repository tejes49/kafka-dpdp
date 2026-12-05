package io.github.tejes49.dpdp;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Phase 0 smoke test: proves that Maven compiles for Java 17 and runs JUnit 5 tests.
 */
class ProjectSetupTest {

    @Test
    void runsOnJava17OrNewer() {
        assertTrue(Runtime.version().feature() >= 17,
                "Expected Java 17+, but was " + Runtime.version());
    }
}

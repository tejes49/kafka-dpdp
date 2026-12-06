package io.github.tejes49.dpdp.detect;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Decides which kind of personal data, if any, a field value is.
 *
 * <p>Detectors always run in this fixed order, and the first match wins:
 * <b>Aadhaar &rarr; PAN &rarr; UPI &rarr; Phone</b>. The order matters because one value can
 * look like two types: for example {@code 91} + a mobile number is 12 digits and may also
 * pass the Aadhaar checksum. Aadhaar is checked first because it is the most sensitive.
 *
 * <p>Only the enabled types are checked. The order stays the same no matter in which
 * order the types are given.
 *
 * <p>Instances are immutable and thread-safe.
 */
public final class PiiScanner {

    /** All built-in detectors, in the fixed order they run. */
    private static final List<PiiDetector> ALL_IN_ORDER = List.of(
            new AadhaarDetector(),
            new PanDetector(),
            new UpiDetector(),
            new PhoneDetector());

    private final List<PiiDetector> detectors;
    private final Set<PiiType> enabled;

    /**
     * Creates a scanner that checks only the given types.
     *
     * @param enabledTypes the types to look for; must not be empty
     * @throws IllegalArgumentException if {@code enabledTypes} is empty
     */
    public PiiScanner(Collection<PiiType> enabledTypes) {
        if (enabledTypes == null || enabledTypes.isEmpty()) {
            throw new IllegalArgumentException("At least one PiiType must be enabled");
        }
        this.enabled = Collections.unmodifiableSet(EnumSet.copyOf(enabledTypes));
        this.detectors = ALL_IN_ORDER.stream()
                .filter(d -> enabled.contains(d.type()))
                .collect(Collectors.toUnmodifiableList());
    }

    /**
     * Creates a scanner for Aadhaar, PAN, UPI and phone numbers.
     *
     * @return a scanner that checks every built-in type
     */
    public static PiiScanner allTypes() {
        return new PiiScanner(EnumSet.allOf(PiiType.class));
    }

    /**
     * Creates a scanner from a comma-separated list such as {@code "AADHAAR,PAN"}.
     * Spaces and letter case are ignored, so {@code " aadhaar , pan "} also works.
     *
     * @param commaSeparatedTypes names of {@link PiiType} values
     * @return a scanner for those types
     * @throws IllegalArgumentException if the list is empty or has an unknown name
     */
    public static PiiScanner fromConfig(String commaSeparatedTypes) {
        if (commaSeparatedTypes == null || commaSeparatedTypes.isBlank()) {
            throw new IllegalArgumentException("No PII types given");
        }
        Set<PiiType> types = EnumSet.noneOf(PiiType.class);
        for (String part : commaSeparatedTypes.split(",")) {
            String name = part.strip().toUpperCase(Locale.ROOT);
            if (name.isEmpty()) {
                continue;
            }
            try {
                types.add(PiiType.valueOf(name));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Unknown PII type '" + part.strip()
                        + "'. Allowed: " + EnumSet.allOf(PiiType.class), e);
            }
        }
        return new PiiScanner(types);
    }

    /**
     * Finds which kind of personal data the value is.
     *
     * @param value a field value, may be {@code null}
     * @return the first matching type in the fixed order, or empty if none matches
     */
    public Optional<PiiType> scan(String value) {
        if (value == null) {
            return Optional.empty();
        }
        for (PiiDetector detector : detectors) {
            if (detector.matches(value)) {
                return Optional.of(detector.type());
            }
        }
        return Optional.empty();
    }

    /**
     * Tells which kinds of personal data this scanner looks for.
     *
     * @return the types this scanner checks (read-only)
     */
    public Set<PiiType> enabledTypes() {
        return enabled;
    }
}

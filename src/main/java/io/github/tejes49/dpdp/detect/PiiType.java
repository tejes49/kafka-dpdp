package io.github.tejes49.dpdp.detect;

/**
 * The kinds of Indian personal data this library can find.
 */
public enum PiiType {

    /** 12-digit Aadhaar number issued by UIDAI. */
    AADHAAR,

    /** 10-character Permanent Account Number issued by the Income Tax Department. */
    PAN,

    /** UPI virtual payment address, such as {@code name@bank}. */
    UPI,

    /** Indian mobile phone number. */
    PHONE,

    /**
     * 15-character GST Identification Number, which contains the holder's PAN.
     * Added in 0.2.0. Not in the default {@code dpdp.detect} list: enable it explicitly.
     */
    GSTIN
}

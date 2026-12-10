package io.github.tejes49.dpdp.kafka;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.github.tejes49.dpdp.crypto.FieldEncryptor;

class InlineTokensTest {

    private static final SecretKey KEY = newKey();

    private static SecretKey newKey() {
        try {
            KeyGenerator generator = KeyGenerator.getInstance("AES");
            generator.init(256);
            return generator.generateKey();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String token(String subject, String plain) {
        return InlineTokens.wrap(FieldEncryptor.encrypt(subject, KEY, plain));
    }

    @Test
    void findsTokensWithTheirPositionsAndTheValueInside() {
        String first = token("C-1001", "9876543210");
        String second = token("C-1001", "ABCPE1234F");
        String text = "Call " + first + ", PAN " + second + ".";

        List<InlineTokens.Token> tokens = InlineTokens.find(text);

        assertEquals(2, tokens.size());
        assertEquals(new InlineTokens.Token(5, 5 + first.length(), first.substring(2, first.length() - 2)),
                tokens.get(0));
        assertEquals("ABCPE1234F", FieldEncryptor.decrypt(tokens.get(1).encrypted(), KEY));
    }

    @Test
    void theInsideIsAnOrdinaryEncryptedValue() {
        String encrypted = FieldEncryptor.encrypt("C-1001", KEY, "9876543210");
        assertEquals("[[" + encrypted + "]]", InlineTokens.wrap(encrypted));
    }

    @Test
    void subjectIdsMayContainColons() {
        String text = "x" + token("tenant:42:C-1001", "9876543210") + "y";
        InlineTokens.Token found = InlineTokens.find(text).get(0);
        assertEquals("tenant:42:C-1001", FieldEncryptor.subjectIdOf(found.encrypted()));
    }

    @Test
    void tokensRightNextToEachOtherAreBothFound() {
        String text = token("C-1", "a") + token("C-1", "b") + "]]";
        assertEquals(2, InlineTokens.find(text).size());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "Nothing special here",
        "[[enc:v1: hello]]",                       // no subject and data
        "[[enc:v1:C-1001:not base64!]]",           // data is not Base64
        "[[enc:v1:C-1001:QUJDRA==",                // never closed
        "[enc:v1:C-1001:QUJDRA==]]",               // only one opening bracket
        "[[ENC:V1:C-1001:QUJDRA==]]",              // wrong letter case
        "[[enc:v2:C-1001:QUJDRA==]]",              // unknown version
        "[[enc:v1:C[1]:QUJDRA==]]",                // brackets in the subject
        "[[enc:v1:C-1001:QUJDR]]",                 // Base64 of a wrong length
        "enc:v1:C-1001:QUJDRA=="                   // a whole 0.1.0 value is not an inline token
    })
    void textThatOnlyLooksSimilarIsNotAToken(String text) {
        assertEquals(List.of(), InlineTokens.find(text));
    }

    @Test
    void textBeforeATokenCannotBeGluedToIt() {
        // A half token in the text, then a real one: only the real one is found.
        String real = token("C-1001", "9876543210");
        String text = "[[enc:v1:C-1001:QUJD " + real;
        List<InlineTokens.Token> tokens = InlineTokens.find(text);
        assertEquals(1, tokens.size());
        assertEquals(text.indexOf(real), tokens.get(0).start());
    }

    @Test
    void subjectsWithBracketsCannotBeUsed() {
        assertTrue(InlineTokens.isUsableSubject("C-1001"));
        assertTrue(InlineTokens.isUsableSubject("tenant:42"));
        assertFalse(InlineTokens.isUsableSubject("C[1]"));
        assertFalse(InlineTokens.isUsableSubject("C]"));
    }
}

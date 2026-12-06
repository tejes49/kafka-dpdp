# kafka-dpdp — project context for Claude

## What this project is
A Java library, published to Maven Central, that protects Indian personal data (PII) inside Apache Kafka and supports "right to erasure" under India's DPDP Act.

It does two jobs:
1. **Protect**: before a message goes into Kafka, find Aadhaar / PAN / UPI / phone numbers in the JSON and encrypt them.
2. **Erase (crypto-shredding)**: every person (subject) gets their own AES key. `forget(subjectId)` deletes that key, so all their old data in Kafka becomes unreadable forever.

Data flow:
App -> DpdpSerializer (find + encrypt) -> Kafka -> DpdpDeserializer (decrypt, or "[ERASED]") -> App

## About me (the developer)
- I am a student learning Java, Maven and Kafka through this project.
- Explain every change you make in simple words: what you did, and why.
- Build one small step at a time. Do not write whole phases at once.
- Always add JUnit 5 tests with the code, and run `mvn test` after changes.

## Tech
- Java 17, Maven
- groupId: io.github.tejes49, artifactId: kafka-dpdp
- Base package: io.github.tejes49.dpdp
- Dependencies: kafka-clients (scope provided), jackson-databind, junit-jupiter (test), testcontainers (test)
- Crypto: only Java built-ins (AES/GCM/NoPadding, SecureRandom, KeyGenerator). Never invent crypto.

## Packages
- `detect/`  PiiType enum, PiiDetector interface, AadhaarDetector (12 digits, first 2-9, Verhoeff checksum), PanDetector, UpiDetector, PhoneDetector, PiiScanner
- `crypto/`  FieldEncryptor (AES-256-GCM, random 12-byte IV, Base64). Stored format: `enc:v1:<subjectId>:<base64(iv+ciphertext)>`
- `keys/`    KeyStore interface (getOrCreate, find -> Optional, forget), InMemoryKeyStore, later KafkaKeyStore (compacted topic `dpdp-keys`, tombstone on forget, keys wrapped with a master key)
- `kafka/`   DpdpSerializer, DpdpDeserializer, DpdpConfig (dpdp.subject.field, dpdp.detect, dpdp.keystore.class)

## Build plan (current phase marked)
- [x] Phase 0: Maven project setup, Java 17, JUnit 5, `mvn test` passes
- [x] Phase 1: PII detectors + unit tests
- [x] Phase 2: FieldEncryptor + tests (roundtrip, random IV, wrong key fails, tamper fails)
- [x] Phase 3: KeyStore + InMemoryKeyStore + forget() + ErasureListener + thread-safety test
- [x] Phase 4: DpdpSerializer / DpdpDeserializer for JSON (nested fields too)
- [x] Phase 5: KafkaKeyStore + Testcontainers integration test (*IT.java, failsafe plugin)
- [ ] Phase 6: README, docker-compose demo, GitHub Actions CI, publish 0.1.0 to Maven Central  <-- NEXT

Unit tests: `mvn test`. Integration tests (*IT.java, need Docker running): `mvn verify`.

Minimum version to publish first (0.1.0): Phases 1-4 with Aadhaar + PAN and InMemoryKeyStore.

## Rules
- Never put real Aadhaar/PAN numbers in code, tests or Git. Use checksum-valid sample numbers like 234567890124.
- Keep the public API small and documented with Javadoc.
- Update the checklist above when a phase is done.

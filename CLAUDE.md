# kafka-dpdp — project context for Claude

## What this project is
A Java library, published to Maven Central, that protects Indian personal data (PII) inside Apache Kafka and supports "right to erasure" under India's DPDP Act.

It does two jobs:
1. **Protect**: before a message goes into Kafka, find Aadhaar / PAN / UPI / phone numbers in the JSON and encrypt them.
2. **Erase (crypto-shredding)**: every person (subject) gets their own AES key. `forget(subjectId)` deletes that key, so all their old data in Kafka becomes unreadable forever.

Data flow:
App -> DpdpSerializer (find + encrypt) -> Kafka -> DpdpDeserializer (decrypt, or "[ERASED]") -> App

## Status
- **0.1.0 is released** on Maven Central as `io.github.tejes49:kafka-dpdp:0.1.0`. All phases 0–6 are done (see "0.1.0 history" below).
- **0.2.0 is ready but not published.** The pom version is `0.2.0`. Only the release itself is left (Step 5).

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
- `detect/`  PiiType enum, PiiDetector interface, AadhaarDetector (12 digits, first 2-9, Verhoeff checksum), PanDetector, UpiDetector, PhoneDetector, GstinDetector (0.2.0, opt-in, mod-36 check character, checked before PAN), PiiScanner. `findAll(text)` (0.2.0) finds PII inside free text and returns `PiiMatch` positions
- `crypto/`  FieldEncryptor (AES-256-GCM, random 12-byte IV, Base64). Stored format: `enc:v1:<subjectId>:<base64(iv+ciphertext)>` (must stay readable in every later version)
- `keys/`    KeyStore interface (getOrCreate, find -> Optional, forget, isForgotten), InMemoryKeyStore, KafkaKeyStore (compacted topic `dpdp-keys`, ERASED marker record on forget (not a tombstone), keys wrapped with a master key from `DPDP_MASTER_KEY`)
- `kafka/`   DpdpSerializer, DpdpDeserializer, DpdpConfig (dpdp.subject.field, dpdp.detect, dpdp.keystore.class). `dpdp.detect` also accepts GSTIN since 0.2.0 (not in the default). Since 0.2.0: `dpdp.freetext.enabled` (default false) and `dpdp.freetext.detect` (default = dpdp.detect); InlineTokens (package-private) parses `[[enc:v1:<subjectId>:<base64>]]`

Unit tests: `./mvnw test` (Windows: `mvnw.cmd test`). Integration tests (*IT.java, need Docker running): `./mvnw verify`. The Maven Wrapper pins Maven 3.9.12 (with a SHA-256 check).

## 0.2.0 plan (current step marked)
- [x] Step 1: GstinDetector
  - 15 characters: 2-digit state code, the 10-character PAN inside it, an entity number, usually `Z`, and a mod-36 check character.
  - Ordered before PAN in PiiScanner, because a GSTIN contains a PAN.
  - Decision: GSTIN is opt-in. Default `dpdp.detect` and `PiiScanner.allTypes()` stay the four 0.1.0 types.
- [x] Step 2: `findAll(String text)` as a default method on PiiDetector
  - Returns every match (`PiiMatch`: type, start, end). Uses digit/word boundaries; `-._@/` glue a token together, `:` does not.
  - `PiiScanner.findAll` resolves overlaps: the longest match wins (GSTIN beats the PAN inside it); for equal length, scan order wins.
  - Known limit for Step 3: a plain 10-digit number starting 6-9 (e.g. an order number) is found as PHONE.
- [x] Step 3: `dpdp.freetext.enabled`, default false
  - When on, the serializer encrypts only the PII part of text fields as inline tokens `[[enc:v1:<subjectId>:<base64>]]` (inside = the 0.1.0 value). Whole-field values keep the 0.1.0 format.
  - The deserializer always decrypts tokens (no consumer setting) and shows `[ERASED]` for forgotten subjects.
  - `dpdp.freetext.detect` (default = `dpdp.detect`) lets users leave PHONE out of free text.
  - Tokens already in a text must belong to the message's subject and decrypt with its key, or the send fails (in both modes). Subject IDs used in tokens can't contain `[` or `]`.
- [x] Step 4: Backward-compatibility test
  - `keys/Release010CompatibilityTest`: fixtures made once by the released 0.1.0 jar (whole-field `enc:v1` value, a full serialized message, a wrapped key record, the ERASED marker) with fixed TEST-ONLY keys. Never regenerate or edit them; if it fails, fix the change, not the test.
- [ ] Step 5: Release  <-- NEXT (only publishing is left)
  - [x] Maven Wrapper (CI uses `./mvnw`; `.gitattributes` keeps `mvnw` LF), CHANGELOG.md, README updates (GSTIN, findAll, free-text mode, `dpdp.freetext.detect`, the token and limits), version 0.2.0
  - [ ] Run `./mvnw verify` with Docker, set the 0.2.0 date in CHANGELOG.md, `./mvnw clean`, tag `v0.2.0`, publish to Maven Central (`-P release deploy`), then bump to 0.3.0-SNAPSHOT

## Rules
- Never put real Aadhaar/PAN numbers in code, tests or Git. Use checksum-valid sample numbers like 234567890124.
- Keep the public API small and documented with Javadoc.
- Update the checklist above when a step is done.
- Never add Co-Authored-By or any Claude trailer to commit messages.
- This is Windows: never create files named con, nul, aux or prn, and never redirect output to them.
- Never put secrets (Sonatype token, GPG key or passphrase, master key) in the project.
- Don't break 0.1.0 users: keep public APIs and config names compatible, and keep old encrypted data readable.
- Keep explaining every change to me in simple words, one step at a time.

## 0.1.0 history
- [x] Phase 0: Maven project setup, Java 17, JUnit 5, `mvn test` passes
- [x] Phase 1: PII detectors + unit tests
- [x] Phase 2: FieldEncryptor + tests (roundtrip, random IV, wrong key fails, tamper fails)
- [x] Phase 3: KeyStore + InMemoryKeyStore + forget() + ErasureListener + thread-safety test
- [x] Phase 4: DpdpSerializer / DpdpDeserializer for JSON (nested fields too)
- [x] Phase 5: KafkaKeyStore + Testcontainers integration test (*IT.java, failsafe plugin)
- [x] Phase 6: README, docker-compose demo, GitHub Actions CI, publish 0.1.0 to Maven Central

Minimum version to publish first (0.1.0): Phases 1-4 with Aadhaar + PAN and InMemoryKeyStore.

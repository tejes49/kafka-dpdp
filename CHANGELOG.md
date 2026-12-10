# Changelog

All notable changes to kafka-dpdp. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and versions follow [Semantic Versioning](https://semver.org/).

## [0.2.0] - not yet released

Upgrading from 0.1.0 needs no changes: everything new is opt-in, and data written by 0.1.0
stays readable.

### Added

- **GSTIN detection** (`PiiType.GSTIN`, `GstinDetector`): checks the state code, the PAN inside
  it and the mod-36 check character. **Opt-in**: add it with
  `dpdp.detect=AADHAAR,PAN,UPI,PHONE,GSTIN`. The default and `PiiScanner.allTypes()` still cover
  only the four 0.1.0 types.
- **Finding personal data inside text**: `PiiDetector.findAll(text)` (a default method, so your
  own detectors get it too), `PiiScanner.findAll(text)` and the `PiiMatch` record (type, start,
  end). Matches must stand on their own (not glued to other letters or digits). When matches
  overlap, the longest wins (a GSTIN beats the PAN inside it), then the scan order.
- **Free-text mode** (`dpdp.freetext.enabled`, default `false`): personal data inside longer text
  fields is encrypted on its own, as an inline token `[[enc:v1:<subjectId>:<base64>]]`, and the
  rest of the text stays readable. The deserializer decrypts these tokens, or shows `[ERASED]`.
  Fields that are personal data as a whole keep the 0.1.0 format.
- **`dpdp.freetext.detect`**: which types to look for inside free text (default: the same as
  `dpdp.detect`). Leave `PHONE` out to keep order numbers readable.
- `DpdpConfig.FREETEXT_ENABLED`, `DpdpConfig.FREETEXT_DETECT`, `DpdpConfig.freeTextScanner()` and
  a `DpdpSerializer` constructor with a free-text scanner.
- Maven Wrapper (`./mvnw`, Maven 3.9.12 with a pinned checksum). CI now builds with it.

### Changed

Two small behaviour changes, both only for text that contains a correctly formed
`[[enc:v1:<subjectId>:<base64>]]` token. Normal data never contains one.

- **`DpdpSerializer` checks tokens already in a text, even with free-text mode off.** A token must
  belong to the message's subject, and that subject's key must decrypt it; otherwise the send
  fails with `SerializationException`. In 0.1.0 such text was sent unchanged. This stops a fake
  token typed into a text from making every consumer fail on that message.
- **`DpdpDeserializer` decrypts tokens inside text.** In 0.1.0 such text was returned unchanged.
  Now the token is replaced by the original value or `[ERASED]`. A token that cannot be decrypted
  (tampered, or no key and the subject was not forgotten) causes a `SerializationException`, like
  a whole-field `enc:v1` value always did.

### Compatibility

- The `enc:v1` value format, the wrapped-key format in `dpdp-keys`, the ERASED marker, and all
  0.1.0 setting names and public APIs are unchanged.
- A new test decrypts fixed values made by the released 0.1.0 jar, so this stays true.

## [0.1.0] - 2026-12-06

First release.

### Added

- `DpdpSerializer` / `DpdpDeserializer`: encrypt personal data in JSON message values (nested
  objects and arrays too) before they reach Kafka, and decrypt them in consumers, or show
  `[ERASED]` for forgotten subjects.
- Detection of Aadhaar (Verhoeff checksum), PAN, UPI IDs and Indian mobile numbers, chosen with
  `dpdp.detect`.
- AES-256-GCM field encryption, stored as `enc:v1:<subjectId>:<base64>`, with one key per subject.
- Crypto-shredding: `KeyStore.forget(subjectId)` makes all of a subject's data unreadable.
- `InMemoryKeyStore` for tests and demos, and `KafkaKeyStore`: keys in a compacted topic
  (`dpdp-keys`), wrapped with a master key from `DPDP_MASTER_KEY`, an ERASED marker on forget,
  and safe key creation across instances.
- Settings: `dpdp.subject.field`, `dpdp.detect`, `dpdp.keystore.class`, `dpdp.keystore.*`.

[0.2.0]: https://github.com/tejes49/kafka-dpdp/compare/v0.1.0...v0.2.0
[0.1.0]: https://github.com/tejes49/kafka-dpdp/releases/tag/v0.1.0

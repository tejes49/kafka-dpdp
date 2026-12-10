# kafka-dpdp

Protects Indian personal data (Aadhaar, PAN, UPI IDs, mobile numbers and, optionally, GSTINs) in
Apache Kafka and supports the right to erasure under India's DPDP Act through **crypto-shredding**.

```
App → DpdpSerializer (find + encrypt) → Kafka → DpdpDeserializer (decrypt, or "[ERASED]") → App
```

- **Protect:** before a JSON message is sent, every field that holds personal data is encrypted
  with AES-256-GCM, using a key that belongs to one person (the *subject*).
- **Erase:** `keyStore.forget(subjectId)` deletes that person's key. All their data already in
  Kafka, including copies and old messages, can then never be decrypted again.
- **Free text (optional):** personal data *inside* longer texts, such as a support comment, can be
  encrypted on its own while the rest of the text stays readable.

Requires Java 17+ and `kafka-clients` (your application's own version; it is not pulled in).
See [CHANGELOG.md](CHANGELOG.md) for what changed in each version.

```xml
<dependency>
  <groupId>io.github.tejes49</groupId>
  <artifactId>kafka-dpdp</artifactId>
  <version>0.2.0</version>
</dependency>
```

## Quick start

Producer:

```properties
value.serializer=io.github.tejes49.dpdp.kafka.DpdpSerializer
dpdp.subject.field=customerId
dpdp.detect=AADHAAR,PAN,UPI,PHONE
dpdp.keystore.class=io.github.tejes49.dpdp.keys.KafkaKeyStore
```

Consumer:

```properties
value.deserializer=io.github.tejes49.dpdp.kafka.DpdpDeserializer
dpdp.keystore.class=io.github.tejes49.dpdp.keys.KafkaKeyStore
```

Both need the master key in the environment:

```sh
export DPDP_MASTER_KEY="$(openssl rand -base64 32)"   # create once, store in a secret manager
```

The message `{"customerId":"C-1001","aadhaar":"234567890124"}` is stored in Kafka as
`{"customerId":"C-1001","aadhaar":"enc:v1:C-1001:<base64>"}`.

## What is detected

| Type | Example (sample values) | Checked |
|---|---|---|
| `AADHAAR` | `234567890124`, `2345 6789 0124` | 12 digits, first digit 2–9, Verhoeff checksum |
| `PAN` | `ABCPE1234F` | format and holder type (4th letter) |
| `UPI` | `ravi.kumar@okaxis` | format; the handle has letters only, so e-mail addresses are not matched |
| `PHONE` | `9876543210`, `+91 98765 43210` | Indian mobile: 10 digits starting 6–9, optional `+91`/`91`/`0` |
| `GSTIN` | `27ABCPE1234F1ZB` | state code, the PAN inside it, mod-36 check character. **Opt-in** (since 0.2.0) |

GSTIN is not in the default list, so upgrading from 0.1.0 does not change what gets encrypted.
To add it: `dpdp.detect=AADHAAR,PAN,UPI,PHONE,GSTIN`. While GSTIN is off, a GSTIN is not
encrypted at all, not even the PAN inside it.

## Free-text mode

By default a field is encrypted only when its **whole value** is personal data. A comment like
`"Call me on 9876543210"` is left as it is. Turn on free-text mode in the producer to encrypt
personal data inside such texts too:

```properties
dpdp.freetext.enabled=true
dpdp.freetext.detect=AADHAAR,PAN,UPI     # optional: leave PHONE out, see the limits below
```

```json
{"customerId":"C-1001","comment":"Call me on +91 98765 43210 or pay ravi.kumar@okaxis."}
```

is stored in Kafka as

```json
{"customerId":"C-1001","comment":"Call me on [[enc:v1:C-1001:<base64>]] or pay [[enc:v1:C-1001:<base64>]]."}
```

and after `forget("C-1001")` a consumer reads `"Call me on [ERASED] or pay [ERASED]."`.
Fields that are personal data as a whole are still stored as plain `enc:v1:...` values, as in 0.1.0.

**The inline token** `[[enc:v1:<subjectId>:<base64>]]`:

- The part inside `[[ ]]` is an ordinary `enc:v1` value: the same AES-256-GCM encryption, with
  the subject ID authenticated.
- Only text with exactly this shape is a token: the subject ID has no `[` or `]`, and the data is
  Base64. Something like `[[enc:v1: hello]]` is ordinary text and is left alone.
- Consumers need no setting: `DpdpDeserializer` always decrypts tokens.
- The producer checks tokens that are already in a text (for example when a message is sent
  again): they must belong to the message's subject and decrypt with its key, or the send fails.
  So a fake token typed into a text never reaches consumers.

## Finding personal data in your own code

`PiiScanner` can also be used on its own, for example to check log lines or documents:

```java
PiiScanner scanner = new PiiScanner(EnumSet.allOf(PiiType.class));

scanner.scan("234567890124");          // Optional[AADHAAR]: is the whole value personal data?

for (PiiMatch m : scanner.findAll("GSTIN 27ABCPE1234F1ZB, call 9876543210")) {
    System.out.println(m.type() + " at " + m.start() + ".." + m.end());
}
// GSTIN at 6..21
// PHONE at 28..38
```

`findAll` returns matches from left to right, none overlapping. A match must stand on its own:
not glued to other letters or digits, nor joined to them with `- . _ @ /` (so the number in
`ORD-9876543210` is not a phone, but the PAN in `PAN:ABCPE1234F` is found). When matches overlap,
the **longest** wins (a GSTIN beats the PAN inside it; `+91 98765 43210` beats `98765 43210`);
for equal length, the type checked first wins, in the order Aadhaar, GSTIN, PAN, UPI, Phone.
Your own `PiiDetector` implementations get `findAll` automatically.

## Settings

| Setting | Default | Meaning |
|---|---|---|
| `dpdp.subject.field` | none (required by the serializer) | JSON field with the subject ID; dots for nested fields (`customer.id`). Must be an opaque ID, not personal data. |
| `dpdp.detect` | `AADHAAR,PAN,UPI,PHONE` | Which kinds of personal data to encrypt. Also accepts `GSTIN`. |
| `dpdp.keystore.class` | `InMemoryKeyStore` | Where subject keys are kept. Use `KafkaKeyStore` in production. |
| `dpdp.freetext.enabled` | `false` | Also encrypt personal data found inside longer texts, as inline tokens. Producer only. |
| `dpdp.freetext.detect` | same as `dpdp.detect` | Which kinds to look for inside free text. Producer only. |

`KafkaKeyStore` settings (`bootstrap.servers` and security settings are taken from the same properties):

| Setting | Default | Meaning |
|---|---|---|
| `dpdp.keystore.topic` | `dpdp-keys` | Compacted topic holding the wrapped subject keys. |
| `dpdp.keystore.topic.partitions` | `1` | Partitions when the topic is created. Never change it afterwards. |
| `dpdp.keystore.topic.replication.factor` | `-1` (broker default) | Replication factor when the topic is created. |
| `dpdp.keystore.topic.min.compaction.lag.ms` | `604800000` (7 days) | See [Compaction lag](#compaction-lag-healing-window-vs-erasure-delay) below. |
| `dpdp.keystore.timeout.ms` | `30000` | Max wait for Kafka at start-up and per operation. |

The `dpdp.keystore.topic.*` settings are applied **only when the topic is created**. If the topic
already exists with different values, a warning is logged and the existing values stay.

## Limits

### Compaction lag: healing window vs. erasure delay

`dpdp-keys` is a compacted topic: Kafka keeps only the latest record per subject. Its
`min.compaction.lag.ms` (default **7 days**) is the minimum time every record is kept before
compaction may remove it. This one setting is a trade-off between two things.

**1. Healing window: protects against losing a key.**
If two application instances create a key for the same new subject at the same moment, both
write a key record. All instances agree that the *first* record wins, but compaction keeps the
*last* one. So the winner must be written again. Any running instance does this within
seconds. The compaction lag is how long this can still be repaired if **all** instances are down:
an instance that starts within the window reads both records and writes the winner again.

If every instance stays down for longer than the window, compaction may keep the losing key.
Data encrypted with the winning key then becomes **unreadable**. A shorter lag makes this more
likely.

**2. Erasure delay: how long an erased person's old key stays on disk.**
`forget()` writes an ERASED marker. From that moment, no instance uses or hands out the key, and
the deserializer shows `[ERASED]`. But the old *wrapped* key record is only physically deleted
from the brokers' disks when compaction removes it. With the default settings, that can be up to
about **7 days (plus up to 1 hour for the segment to roll) after the key record was written**.
`max.compaction.lag.ms` is set to `max(min.compaction.lag.ms, 24 hours)`, because Kafka requires
it to be at least the min.

During that time the old key is still encrypted with the master key, so it is useless without
`DPDP_MASTER_KEY`. Someone who has **both** the master key and a copy of the topic data from that
period could still recover it. A longer lag makes this window longer. Check with your compliance
team that the window is acceptable for your erasure timeline.

**Choosing a value**

| Lag | Healing window | Old key may stay on disk |
|---|---|---|
| 1 day | 1 day | ~1 day |
| 7 days (default) | 7 days | ~7 days |
| 30 days | 30 days | ~30 days |

Do not use `0` in production: it removes the healing window completely.

To change an existing topic (max must stay ≥ min):

```sh
kafka-configs.sh --bootstrap-server <broker> --alter --entity-type topics --entity-name dpdp-keys \
  --add-config min.compaction.lag.ms=86400000,max.compaction.lag.ms=86400000
```

Broker backups, disk snapshots and tiered-storage copies are outside Kafka's compaction and keep
old records for as long as you keep them.

### Other limits

- **Protect `dpdp-keys` with ACLs.** Only applications using `KafkaKeyStore` should be able to
  write to it.
- **Never change the partition count of `dpdp-keys`.** The records of one subject must stay in one
  partition, in one order.
- **Do not lose the master key.** Without it, every stored subject key, and so all encrypted data,
  is unreadable. Changing (rotating) the master key is not supported yet.
- **Erasure reaches other instances within milliseconds, not instantly.** An instance that already
  has the key in memory may decrypt for a moment until it has read the ERASED marker.
- **`InMemoryKeyStore` is for tests and demos only.** Keys are lost on restart, and it is not shared
  between processes.
- **Numbers come back as strings.** An Aadhaar sent as the JSON number `234567890124` is returned
  as the string `"234567890124"`.
- **Whole values only, unless free-text mode is on.** Without it, a number inside a text
  (`"call me on 9876543210"`) is not encrypted.
- **Only the types in the table above.** Names, addresses, e-mail addresses, bank account numbers
  and so on are not detected, in whole fields or in free text.
- **Encryption hides the value, not its length.** An encrypted value is always 28 bytes longer
  than the original, before Base64.

### Free-text limits

- **Upgrade consumers first.** A 0.1.0 consumer does not know inline tokens and shows them as they
  are. Move every consumer to 0.2.0 before turning on `dpdp.freetext.enabled` in a producer.
- **False phone matches.** Without context, any 10-digit number starting with 6–9 is a valid
  Indian mobile number, so `"Order 9876543210 shipped"` is encrypted as a phone number. If your
  texts contain such order, invoice or tracking numbers, leave `PHONE` out of
  `dpdp.freetext.detect`. Phone fields on their own are still found by `dpdp.detect`.
- **Values must stand on their own.** Personal data glued to other letters or digits, or joined
  to them with `- . _ @ /` (`ORD-9876543210`, `ravi@okaxis.com`) is not found. A value may contain
  at most three spaces and no line breaks or tabs (`2345\n6789 0124` is not found).
- **Readers learn where personal data was.** Tokens show how many values a text had, where they
  were and roughly how long they were. The words around them stay readable.
- **Subject IDs in free-text mode.** The subject ID is stored readable in every token, so the
  send fails if the subject ID contains personal data anywhere in it (`cust 9876543210`), or
  contains `[` or `]`.
- **Text that looks like a token.** Text that already contains a correctly formed
  `[[enc:v1:...]]` token must belong to the message's subject and decrypt with its key, or the
  send fails, even with free-text mode off. This is checked so that a fake token can never make
  consumers fail.
- **JSON strings only.** Numbers are checked as whole values only, and field names are never
  scanned.
- **Speed.** Scanning costs about 2 ms per 10,000 characters of text with all types enabled.

## Building

No Maven installation needed: the Maven Wrapper downloads the right version (3.9.12) on first use.

```sh
./mvnw test     # unit tests                     (Windows: mvnw.cmd test)
./mvnw verify   # unit + integration tests (needs Docker: starts a real Kafka broker)
```

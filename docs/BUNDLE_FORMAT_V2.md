# DEXLab / DexRunner bundle format v2

This document defines the `.dexs` bundle contract shared by the DEXLab VS Code
extension and DexRunner. Producers and consumers must follow the rules below;
changes to the archive layout, manifest encoding, or signing procedure require
a new bundle format version.

## 1. Archive layout

A `.dexs` file is a ZIP archive. A signed bundle contains:

```text
payload.dexs
├── config.json
├── signature.bin       # exactly 32 raw HMAC-SHA256 bytes
├── classes.dex
├── classes2.dex        # optional
└── ...                 # up to 64 DEX entries total
```

An unsigned bundle has the same layout without `signature.bin` and without the
`signer` object in `config.json`.

The archive may contain only these entries:

- `config.json` — required manifest;
- `signature.bin` — required for signed bundles, forbidden for unsigned bundles;
- DEX entries named `classes.dex`, `classes2.dex`, `classes3.dex`, and so on.

Directory entries, duplicate entry names, nested paths, absolute paths, and
additional files are invalid. The set of DEX entries in the ZIP must exactly
match the set declared in `config.json` `files[]`. ZIP entry order is not
significant. DEXLab currently writes entries using the ZIP `stored` method;
DexRunner reads standard stored/deflated ZIP entries.

### Limits

| Limit | Maximum / rule |
|---|---:|
| Compressed `.dexs` file size | 64 MiB |
| Total uncompressed ZIP entry data | 64 MiB (including manifest and signature) |
| Individual DEX entry | 64 MiB |
| `config.json` | 1 MiB |
| Number of DEX entries | 1–64 |
| Number of ZIP entries | 66 (64 DEX + manifest + signature) |

Every DEX entry must have a non-zero size. The total uncompressed limit is
checked while reading entries, not only against ZIP metadata.

## 2. `config.json`

The manifest is UTF-8 JSON without a BOM. The following is an example of a
signed bundle. `signerName` is optional and is shown only to illustrate the
current optional field accepted by DexRunner. The current DEXLab bundle generator
does not emit this optional field yet.

```json
{
  "version": 2,
  "namePOC": "Example",
  "authorPOC": "DEXLab",
  "entryFile": "classes.dex",
  "entryPoint": "payload.Payload",
  "method": "run",
  "classes": 3,
  "dexCount": 2,
  "date": "2026-12-20T12:00:00.000Z",
  "signer": {
    "id": "sha256:<64 lowercase hex characters>",
    "signerName": "Research signer",
    "kdf": "PBKDF2-HMAC-SHA256",
    "salt": "<standard Base64>",
    "iterations": 600000
  },
  "files": [
    {
      "file": "classes.dex",
      "size": 12345,
      "sha256": "<64 lowercase hex characters>"
    },
    {
      "file": "classes2.dex",
      "size": 6789,
      "sha256": "<64 lowercase hex characters>"
    }
  ]
}
```

### Manifest fields

| Field | Requirement | Meaning |
|---|---|---|
| `version` | Required; exactly `2` | Bundle format version. |
| `namePOC` | Required, non-empty string | Display name of the payload/project. |
| `authorPOC` | Optional string; defaults to `unknown` in DexRunner | Author label. |
| `entryFile` | Required, non-empty string; must appear in `files[]` | DEX file containing the primary entry point. |
| `entryPoint` | Required, non-empty string | Fully qualified entry class, for example `payload.Payload`. |
| `method` | Required, non-empty string | Entry method name, for example `run`. |
| `classes` | Optional non-negative integer; defaults to `0` | Total class count reported by DEXLab. |
| `dexCount` | Required integer from 1 to 64 | Number of DEX descriptors. |
| `date` | Optional string; DEXLab writes an ISO 8601 UTC timestamp | Bundle creation time. |
| `signer` | Required for signed bundles; omitted for unsigned bundles | Signing profile metadata. |
| `files` | Required array with exactly `dexCount` entries | DEX file descriptors. |

Each `files[]` descriptor has these required fields:

| Field | Requirement | Meaning |
|---|---|---|
| `file` | Valid, unique DEX filename | ZIP entry name. Accepted pattern: `classes.dex` or `classesN.dex` where `N` is 2 or greater. |
| `size` | Integer greater than 0 and no greater than 64 MiB | Exact uncompressed byte length of the DEX entry. |
| `sha256` | 64 hexadecimal characters | SHA-256 digest of the exact uncompressed DEX bytes. |

DEXLab emits lowercase hexadecimal SHA-256 values and canonical multidex
filenames: `classes.dex`, `classes2.dex`, `classes3.dex`, etc. DexRunner
rejects duplicate names, invalid names, missing entries, undeclared ZIP entries,
and a mismatch between `dexCount` and `files.length`. The `entryFile` must be
one of the declared DEX files.

The `signer` object contains:

| Field | Requirement | Meaning |
|---|---|---|
| `id` | Required; `sha256:` followed by 64 lowercase hex characters | Deterministic identifier derived from the signer salt. |
| `signerName` | Optional string, maximum 80 characters | Human-readable signer label. It is included in the signed manifest. |
| `kdf` | Required; exactly `PBKDF2-HMAC-SHA256` | Key derivation algorithm. |
| `salt` | Required standard Base64 string; decoded length 16–64 bytes | Public salt for this signing profile. |
| `iterations` | Required integer from 100,000 to 2,000,000 | PBKDF2 iteration count. DEXLab currently uses 600,000. |

The presence of a valid `signer` object identifies a signed bundle. Unsigned
bundles must omit the entire object and must not contain `signature.bin`.

## 3. Signing profile and key derivation

DEXLab creates a random salt (currently 16 bytes) when a signing profile is
created. The same salt, signer ID, and passphrase are reused for all bundles
created with that profile. The salt and KDF parameters are public and appear in
each signed bundle. The passphrase itself and the derived key must never be
written to `config.json`, the `.dexs` archive, or the project configuration.

Derive a 32-byte key as:

```text
key = PBKDF2-HMAC-SHA256(
    password encoded as UTF-8,
    salt decoded from standard Base64,
    iterations,
    32 bytes
)
```

The signer identifier is:

```text
signerId = "sha256:" + lowercase_hex(
    SHA256(UTF8("DEXLAB-SIGNER-V2\0") || salt)
)
```

`signerId` is a stable identifier for the salt/profile. It is not a certificate,
public key, or proof of a real-world publisher identity. Format v2 uses a
symmetric password-derived key; anyone who knows the passphrase can create a
bundle that verifies under that signer profile. HMAC provides integrity and
shared-secret authentication, not confidentiality or non-repudiation.

### Cross-language test vector

Passwords are case-sensitive.

| Input | Value |
|---|---|
| Password | `correct horse battery staple` |
| Salt (Base64) | `MDEyMzQ1Njc4OWFiY2RlZg==` |
| Iterations | `100000` |
| Derived key (hex) | `090105d3788cadab9c12509fa1ba1d46a91a158d7a1779b114322f3fd5a825cb` |
| Signer ID | `sha256:d9bab5dbfed03a7a8112459deb47ab66f0b28fa933d3bd6d804eb9dad6eeecec` |

## 4. Manifest signature

The signature covers the exact bytes of `config.json`:

```text
signature = HMAC-SHA256(key, exact_config_json_bytes)
```

`signature.bin` contains exactly the 32 raw output bytes. It is not hexadecimal
text and is not Base64.

The producer must:

1. Build the complete manifest, including the signer object and all DEX hashes.
2. Encode it once as UTF-8 without a BOM.
3. Calculate HMAC-SHA256 over those exact bytes.
4. Store those same manifest bytes as `config.json` and the raw 32-byte HMAC as
   `signature.bin`.

Do not parse and re-serialize the JSON between signing and writing it. Whitespace,
property order, escaping, and line endings are part of the signed byte sequence.
The signature therefore covers all metadata, optional `signerName`, signer
parameters, DEX filenames, DEX sizes, and DEX hashes.

Node.js / TypeScript example:

```ts
import crypto from "node:crypto";

const salt = crypto.randomBytes(16); // generated once per signing profile
const key = crypto.pbkdf2Sync(password, salt, 600_000, 32, "sha256");
const signerId = "sha256:" + crypto.createHash("sha256")
  .update(Buffer.concat([
    Buffer.from("DEXLAB-SIGNER-V2\0", "utf8"),
    salt,
  ]))
  .digest("hex");

// Build the complete manifest first, including signer and DEX hashes.
const configBytes = Buffer.from(JSON.stringify(manifest, null, 2), "utf8");
const signature = crypto.createHmac("sha256", key)
  .update(configBytes)
  .digest();

// Write configBytes unchanged as config.json and signature as signature.bin.
```

The `salt` is generated once when the local DEXLab signing profile is created,
not once per bundle. DEXLab keeps its signing profile under `~/.dexlab/signing/`
and stores the passphrase in VS Code SecretStorage. Local password-verifier
metadata is not included in bundles.

## 5. DexRunner validation and trust decisions

DexRunner validates a bundle before making it available for execution:

1. Check the compressed archive size and read the ZIP entries under the limits
   in section 1.
2. Reject directories, duplicate names, invalid paths, unexpected entries,
   malformed manifests, invalid DEX names, and mismatches between the manifest
   and ZIP contents.
3. For signed bundles, validate the signer metadata, Base64 salt length, and
   that `id` matches the salt-derived signer ID.
4. Verify the HMAC over the original `config.json` bytes.
5. Verify the exact size and SHA-256 digest of every DEX entry.
6. Only after verification/approval, mark the bundle runnable.

A signed bundle has one of these trust outcomes:

- **Already trusted signer:** DexRunner loads the stored key, verifies HMAC and
  DEX hashes, and marks the bundle trusted.
- **Unknown signer or failed stored-key verification:** the bundle remains
  pending. The user must enter the DEXLab signing passphrase in DexRunner.
  DexRunner derives the key, verifies the HMAC and all DEX hashes, and only then
  stores the key as trusted.

After first successful approval, DexRunner stores the derived 32-byte key
encrypted with AES-GCM using a non-exportable AES-256 master key in Android
Keystore. The signer ID is authenticated as AES-GCM additional data. The
trusted-signer record also stores the optional display name and the date it was
added. Removing a trusted signer deletes its stored key and metadata.

`signerName` is display metadata only. It is covered by the HMAC, but it does
not independently establish publisher identity. If it is absent, DexRunner may
show the signer as unnamed; a later valid bundle from the same signer may fill
an empty stored display name.

### Unsigned bundles

Unsigned bundles contain neither `signer` nor `signature.bin`. DexRunner does
not trust them automatically. The user must explicitly approve each unsigned
bundle in the app. That approval applies only to the current bundle and is not
remembered for future unsigned bundles. DEX size and SHA-256 checks still run
before the bundle becomes runnable.

The signature authenticates the manifest and its DEX hashes; it does not encrypt
the DEX contents. Anyone who obtains a `.dexs` file can inspect its manifest
and DEX entries.

## 6. Loading, persistence, and execution

The main DexRunner process parses the archive, verifies its trust state, and
persists the selected archive privately at:

```text
<dataDir>/files/bundles/active.dexs
```

The active bundle can be restored after the app process restarts. DEX extraction
for execution is performed by the separate `:payload` process into the app's
code-cache directory. The extracted DEX files are loaded with `DexClassLoader`.
The execution process relies on the main process having completed bundle
validation and trust approval; it does not independently re-derive the signing
key or repeat HMAC trust decisions.

The entry-point metadata supplies the class and method to invoke. The current
DexRunner executor supports these public method signatures:

```java
public static void run(Context context)
public void run(Context context)
public void run()
```

The instance forms require a no-argument constructor. `entry_class` and
`entry_method` supplied through the ADB run action can override `entryPoint` and
`method` from the manifest for that invocation.

## 7. ADB deployment and remote control

DEXLab pushes the `.dexs` file into DexRunner's app-specific external files
inbox, normally:

```text
/sdcard/Android/data/com.thr0ttlin.dexrunner/files/
```

The actual location is obtained from Android's `getExternalFilesDir(null)` and
may differ across devices or storage volumes. The inbox is not a `DEXLab/`
subdirectory. No signing secret or signature is sent in ADB extras.

Load the most recently modified `.dexs` file in the inbox:

```bash
adb shell am broadcast \
  -a com.thr0ttlin.dexrunner.action.LOAD_BUNDLE \
  -n com.thr0ttlin.dexrunner/.DEXLabReceiver
```

`LOAD_BUNDLE` accepts no `bundle_path`, `entry_class`, `entry_method`, signature,
or secret extras. DexRunner chooses the newest `.dexs` file from the inbox,
loads it, and applies the trust checks above.

Run the currently loaded and approved bundle:

```bash
adb shell am broadcast \
  -a com.thr0ttlin.dexrunner.action.RUN_BUNDLE \
  -n com.thr0ttlin.dexrunner/.DEXLabReceiver \
  --es entry_class payload.Payload \
  --es entry_method run
```

`entry_class` and `entry_method` are optional overrides. If omitted, DexRunner
uses `entryPoint` and `method` from the loaded manifest. `RUN_BUNDLE` does not
load a file and does not accept a bundle path. A bundle waiting for signer or
unsigned-bundle approval cannot be executed.

## 8. Compatibility requirements

A format-v2 producer must preserve the manifest bytes used for signing and
include exactly the entries described above. A format-v2 consumer must reject
invalid or ambiguous archives and must not treat an unsigned bundle as trusted
without explicit user approval.

Do not silently change any of the following within format v2:

- the JSON field meanings or required/optional status;
- the archive entry names and DEX naming rules;
- size/count limits;
- the PBKDF2 parameters, signer-ID derivation, or HMAC construction;
- the exact-byte signature rule;
- signed/unsigned trust behavior.

Any incompatible change requires a new `version` and a corresponding format
specification.

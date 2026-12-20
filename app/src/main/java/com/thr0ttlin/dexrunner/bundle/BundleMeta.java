package com.thr0ttlin.dexrunner.bundle;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Parsed metadata for the version 2 .dexs bundle format. */
public class BundleMeta {
public static final class DexDescriptor {
    public final String file;
    public final long size;
    public final String sha256;

    DexDescriptor(String file, long size, String sha256) {
        this.file = file;
        this.size = size;
        this.sha256 = sha256;
    }
}

    public final int version;
    public final String namePOC;
    public final String authorPOC;
    public final String entryFile;
    public final String entryPoint;
    public final String method;
    public final int classes;
    public final int dexCount;
    public final String date;
    public final boolean signed;
    public final String signerId;
    public final String signerName;
    public final String signerSalt;
    public final String kdf;
    public final int iterations;
    public final List<DexDescriptor> dexFiles;

    private BundleMeta(
            int version,
            String namePOC,
            String authorPOC,
            String entryFile,
            String entryPoint,
            String method,
            int classes,
            int dexCount,
            String date,
            boolean signed,
            String signerId,
            String signerName,
            String signerSalt,
            String kdf,
            int iterations,
            List<DexDescriptor> dexFiles
    ) {
        this.version = version;
        this.namePOC = namePOC;
        this.authorPOC = authorPOC;
        this.entryFile = entryFile;
        this.entryPoint = entryPoint;
        this.method = method;
        this.classes = classes;
        this.dexCount = dexCount;
        this.date = date;
        this.signed = signed;
        this.signerId = signerId;
        this.signerName = signerName;
        this.signerSalt = signerSalt;
        this.kdf = kdf;
        this.iterations = iterations;
        this.dexFiles = Collections.unmodifiableList(new ArrayList<>(dexFiles));
    }
    public static BundleMeta fromJson(JSONObject json) throws Exception {
        int version = json.getInt("version");
        if (version != 2) throw new IllegalArgumentException("Unsupported bundle format version: " + version);

        String namePOC = requiredString(json, "namePOC");
        String authorPOC = json.optString("authorPOC", "unknown");
        String entryFile = requiredString(json, "entryFile");
        String entryPoint = requiredString(json, "entryPoint");
        String method = requiredString(json, "method");
        int classes = json.optInt("classes", 0);
        int dexCount = json.getInt("dexCount");
        String date = json.optString("date", "");

        if (classes < 0) throw new IllegalArgumentException("Invalid classes count");
        if (dexCount < 1 || dexCount > 64) throw new IllegalArgumentException("Invalid DEX count");

        JSONArray filesJson = json.getJSONArray("files");
        if (filesJson.length() != dexCount) { throw new IllegalArgumentException("DEX count does not match files[]"); }

        List<DexDescriptor> files = new ArrayList<>();
        for (int i = 0; i < filesJson.length(); i++) {
            JSONObject item = filesJson.getJSONObject(i);
            String file = requiredString(item, "file");
            long size = item.getLong("size");
            String sha256 = requiredString(item, "sha256").toLowerCase(java.util.Locale.ROOT);

            if (!file.matches("classes(?:[2-9]|[1-9][0-9]+)?\\.dex")) {
                throw new IllegalArgumentException("Invalid DEX filename: " + file);
            }
            if (size <= 0 || size > BundleManager.MAX_DEX_ENTRY_BYTES) {
                throw new IllegalArgumentException("Invalid DEX size for " + file);
            }
            if (!sha256.matches("[0-9a-f]{64}")) {
                throw new IllegalArgumentException("Invalid SHA-256 for " + file);
            }
            for (DexDescriptor existing : files) {
                if (existing.file.equals(file)) {
                    throw new IllegalArgumentException("Duplicate DEX filename: " + file);
                }
            }
            files.add(new DexDescriptor(file, size, sha256));
        }

        JSONObject signer = json.optJSONObject("signer");
        if (json.has("signer") && signer == null) {
            throw new IllegalArgumentException("signer must be a JSON object when present");
        }
        boolean signed = signer != null;
        String signerId = null;
        String signerName = "";
        String signerSalt = null;
        String kdf = null;
        int iterations = 0;

        if (signed) {
            signerId = requiredString(signer, "id").toLowerCase(java.util.Locale.ROOT);
            Object signerNameValue = signer.opt("signerName");
            if (signerNameValue != null && !(signerNameValue instanceof String)) {
                throw new IllegalArgumentException("signerName must be a string");
            }
            signerName = signerNameValue instanceof String ? ((String) signerNameValue).trim() : "";
            if (signerName.length() > 80) {
                throw new IllegalArgumentException("signerName is too long");
            }
            signerSalt = requiredString(signer, "salt");
            kdf = requiredString(signer, "kdf");
            iterations = signer.getInt("iterations");
            if (!"PBKDF2-HMAC-SHA256".equals(kdf)) {
                throw new IllegalArgumentException("Unsupported signer KDF: " + kdf);
            }
            if (!signerId.matches("sha256:[0-9a-f]{64}")) {
                throw new IllegalArgumentException("Invalid signer ID");
            }
            if (iterations < BundleSigner.MIN_ITERATIONS || iterations > BundleSigner.MAX_ITERATIONS) {
                throw new IllegalArgumentException("Unsupported PBKDF2 iteration count");
            }
        }

        boolean entryFileExists = false;
        for (DexDescriptor descriptor : files) {
            if (entryFile.equals(descriptor.file)) entryFileExists = true;
        }
        if (!entryFileExists) throw new IllegalArgumentException("entryFile is not listed in files[]");

        return new BundleMeta(
                version, namePOC, authorPOC, entryFile, entryPoint, method,
                classes, dexCount, date, signed, signerId, signerName, signerSalt,
                kdf, iterations, files
        );
    }

    // public BundleMeta withEntryPoint(String newEntryPoint, String newMethod) {
    //     return new BundleMeta(
    //             version, namePOC, authorPOC, entryFile,
    //             newEntryPoint != null ? newEntryPoint : entryPoint,
    //             newMethod != null ? newMethod : method,
    //             classes, dexCount, date, signed, signerId, signerSalt,
    //             kdf, iterations, dexFiles
    //     );
    // }

    private static String requiredString(JSONObject object, String key) throws Exception {
        Object value = object.get(key);
        if (!(value instanceof String) || ((String) value).trim().isEmpty()) {
            throw new IllegalArgumentException("Missing or invalid '" + key + "'");
        }
        return (String) value;
    }

    @Override
    public String toString() {
        return "BundleMeta{" +
                "namePOC='" + namePOC + '\'' +
                ", authorPOC='" + authorPOC + '\'' +
                ", entryPoint='" + entryPoint + '\'' +
                ", method='" + method + '\'' +
                ", dexCount=" + dexCount +
                ", signed=" + signed +
                ", signerId='" + signerId + '\'' +
                '}';
    }
}

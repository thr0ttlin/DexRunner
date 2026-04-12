package com.thr0ttlin.dexrunner;

import org.json.JSONObject;

/**
 * Mirrors the config.json structure inside a .dexs bundle.
 */
public class BundleMeta {

    public final int     version;
    public final String  namePOC;
    public final String  authorPOC;
    public final String  entryFile;
    public final String  entryPoint;
    public final String  method;
    public final int     classes;
    public final int     dexes;
    public final String  date;
    public final String  signature;

    private BundleMeta(int version, String namePOC, String authorPOC, String entryFile,
                       String entryPoint, String method, int classes,
                       int dexes, String date, String signature) {
        this.version    = version;
        this.namePOC    = namePOC;
        this.authorPOC  = authorPOC;
        this.entryFile  = entryFile;
        this.entryPoint = entryPoint;
        this.method     = method;
        this.classes    = classes;
        this.dexes      = dexes;
        this.date       = date;
        this.signature  = signature;
    }

    public static BundleMeta fromJson(JSONObject o) throws Exception {
        return new BundleMeta(
                o.optInt("version", 1),
                o.optString("namePOC", "unknown"),
                o.optString("authorPOC", "unknown"),
                o.optString("entryFile", "classes.dex"),
                o.optString("entryPoint", "payload.Payload"),
                o.optString("method", "run"),
                o.optInt("classes", 0),
                o.optInt("dexes", 1),
                o.optString("date", ""),
                o.optString("signature", "")
        );
    }

    @Override
    public String toString() {
        return "BundleMeta{" +
                "namePOC='" + namePOC + '\'' +
                ", authorPOC='" + authorPOC + '\'' +
                ", entryPoint='" + entryPoint + '\'' +
                ", method='" + method + '\'' +
                ", classes=" + classes +
                ", dexes=" + dexes +
                ", date='" + date + '\'' +
                '}';
    }
}
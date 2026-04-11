package com.thr0ttlin.dexrunner;

import android.content.Context;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

public class Utils {
    public static void copyUriToFile(Context ctx, Uri uri, File target) throws Exception {
        InputStream is = ctx.getContentResolver().openInputStream(uri);
        if (is == null) throw new Exception("Cannot open input stream for URI: " + uri);
        FileOutputStream fos = new FileOutputStream(target);
        byte[] buf = new byte[8192];
        int r;
        while ((r = is.read(buf)) > 0) fos.write(buf, 0, r);
        fos.flush();
        fos.close();
        is.close();
    }
}
package com.haprunner;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * 极简只读内容提供者。
 *
 * 用途：给系统安装器一个 content:// 入口，避免 Android 7+ 的 FileUriExposedException；
 * 不引入 androidx（本项目纯 aapt2 + javac + d8 构建，没有 support 库）。
 * 只暴露本应用 getExternalFilesDir 下的文件，越界路径一律拒绝。
 */
public class ApkProvider extends ContentProvider {

    public static final String AUTHORITY = "com.haprunner.apkprovider";

    public static Uri uriFor(File apk) {
        return Uri.parse("content://" + AUTHORITY + "/" + Uri.encode(apk.getAbsolutePath()));
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        return ParcelFileDescriptor.open(resolve(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    private File resolve(Uri uri) throws FileNotFoundException {
        String encoded = uri.getEncodedPath();
        if (encoded == null || encoded.isEmpty()) throw new FileNotFoundException("empty path");
        if (encoded.startsWith("/")) encoded = encoded.substring(1);
        File f = new File(Uri.decode(encoded));
        if (!f.isAbsolute() || !f.exists()) throw new FileNotFoundException("not found: " + f.getAbsolutePath());
        File root = getContext().getExternalFilesDir(null);
        if (root == null) throw new FileNotFoundException("no external files dir");
        try {
            String fCanon = f.getCanonicalPath();
            String rootCanon = root.getCanonicalPath();
            if (!fCanon.startsWith(rootCanon + File.separator)) {
                throw new FileNotFoundException("outside sandbox: " + fCanon);
            }
            return f;
        } catch (java.io.IOException e) {
            throw new FileNotFoundException("cannot resolve path: " + e.getMessage());
        }
    }

    @Override
    public String getType(Uri uri) {
        String p = uri.getLastPathSegment();
        if (p == null) {
            return "application/octet-stream";
        }
        p = p.toLowerCase();
        if (p.endsWith(".txt") || p.endsWith(".log")) return "text/plain";
        if (p.endsWith(".zip")) return "application/zip";
        if (p.endsWith(".json")) return "application/json";
        return "application/vnd.android.package-archive";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}

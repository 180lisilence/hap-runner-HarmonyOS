package com.haprunner;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 应用市场收件箱扫描。
 *
 * 服务端约定（nginx autoindex_format json）：
 *   GET  {base}                 -> [{"name":"1_com.a.b_22_1.19.0.apk","type":"file","size":137450}, ...]
 *   文件命名                    -> {编号}_{包名}_{versionCode}_{versionName}.apk|.hap
 *   可选说明                    -> 同名 .json：{"notes":"...","force":false}
 *
 * 同一编号多个版本时只取 versionCode 最大的一个。
 */
public final class InboxScanner {

    private static final String LOG = "HAPRUNNER";
    private static final String TAG_APK = ".apk";
    private static final String TAG_HAP = ".hap";
    private static final String TAG_JSON = ".json";

    /** 一条待更新记录 */
    public static class Entry {
        public String no = "";          // 编号，如 "4"、"hap"
        public String pkg = "";         // 包名，如 com.heima.cloudmusic
        public String version = "";     // versionName
        public long code = 0;           // versionCode
        public String url = "";         // 完整下载地址
        public long size = -1;
        public String notes = "";
        public boolean force = false;
        public boolean isHap = false;   // HAP 走抽屉更新，不走安装器
        public String base = "";        // 来源收件箱

        public String fileName() {
            int i = url.lastIndexOf('/');
            return i >= 0 ? url.substring(i + 1) : url;
        }

        public String describe() {
            String t = "编号 " + no + " · " + pkg + " · " + code + " (" + version + ")";
            if (isHap) t += " · HAP";
            if (size > 0) t += String.format(" · %.1f MB", size / 1048576.0);
            return t;
        }
    }

    /** 依次探测的收件箱地址；自定义源始终插在最前面 */
    public static List<String> sources(Context ctx) {
        List<String> out = new ArrayList<>();
        String custom = ctx.getSharedPreferences("hap_runner", Context.MODE_PRIVATE)
                .getString("inbox_url", "");
        if (custom != null && !custom.trim().isEmpty()) out.add(normalize(custom.trim()));
        out.add("http://206.187.214.190:8083/inbox/");
        return out;
    }

    public static String getCustom(Context ctx) {
        return ctx.getSharedPreferences("hap_runner", Context.MODE_PRIVATE).getString("inbox_url", "");
    }

    public static void setCustom(Context ctx, String url) {
        ctx.getSharedPreferences("hap_runner", Context.MODE_PRIVATE)
                .edit().putString("inbox_url", url == null ? "" : url.trim()).apply();
    }

    private static String normalize(String s) {
        return s.endsWith("/") ? s : s + "/";
    }

    /**
     * 扫描全部收件箱，按编号合并取 versionCode 最大者。
     * 返回按编号排序的列表；全部不可用时返回空列表。
     */
    public static List<Entry> scan(Context ctx, List<String> tried) {
        Map<String, Entry> best = new LinkedHashMap<>();
        for (String base : sources(ctx)) {
            if (tried != null) tried.add(base);
            try {
                for (Entry e : scanOne(base, null)) {
                    merge(best, e);
                }
            } catch (Exception ex) {
                Log.w(LOG, "收件箱不可用 " + base + " : " + ex);
            }
        }
        List<Entry> out = new ArrayList<>(best.values());
        out.sort((a, b) -> a.no.compareToIgnoreCase(b.no));
        return out;
    }

    /** 只扫一个收件箱；extra（可为 null）用于收集探测失败原因 */
    static List<Entry> scanOne(String base, List<String> errs) throws Exception {
        // 优先读 registry.json：一次请求拿全量索引，省掉逐个目录探测
        try {
            List<Entry> reg = scanRegistry(base);
            if (!reg.isEmpty()) return reg;
        } catch (Exception ex) {
            Log.w(LOG, "registry 不可用，回落目录扫描 " + base + " : " + ex);
        }
        String body = get(base, 6000);
        JSONArray arr = new JSONArray(body.trim());
        Map<String, long[]> sizes = new LinkedHashMap<>();   // 文件名 -> {size}
        Map<String, Entry> byNo = new LinkedHashMap<>();
        List<String> names = new ArrayList<>();

        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String name = o.optString("name", "");
            if (name.isEmpty()) continue;
            if ("file".equals(o.optString("type", "file")) == false) continue;
            names.add(name);
            sizes.put(name, new long[]{o.optLong("size", -1)});
        }

        for (String name : names) {
            String lower = name.toLowerCase();
            if (!lower.endsWith(TAG_APK) && !lower.endsWith(TAG_HAP)) continue;
            Entry e = parseName(base, name, lower.endsWith(TAG_HAP));
            if (e == null) continue;
            long[] sz = sizes.get(name);
            if (sz != null) e.size = sz[0];
            merge(byNo, e);
        }

        // 说明文件：同名 .json，最后统一挂上（只对最终保留的那个版本有意义）
        for (Entry e : byNo.values()) {
            String jsonName = e.fileName().substring(0, e.fileName().length() - (e.isHap ? TAG_HAP.length() : TAG_APK.length())) + TAG_JSON;
            if (!names.contains(jsonName)) continue;
            try {
                JSONObject o = new JSONObject(get(base + jsonName, 4000));
                e.notes = o.optString("notes", "");
                e.force = o.optBoolean("force", false);
            } catch (Exception ex) {
                Log.w(LOG, "说明文件读取失败 " + jsonName + " : " + ex);
            }
        }
        return new ArrayList<>(byNo.values());
    }

    /** 读收件箱总索引 registry.json（服务器每 5 分钟重建） */
    static List<Entry> scanRegistry(String base) throws Exception {
        String body = get(base + "registry.json", 6000);
        JSONObject root = new JSONObject(body.trim());
        JSONArray arr = root.optJSONArray("items");
        if (arr == null) throw new Exception("registry 缺少 items");
        List<Entry> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            Entry e = new Entry();
            e.no = o.optString("no", "");
            e.pkg = o.optString("pkg", "");
            e.version = o.optString("version", "");
            e.code = o.optLong("code", 0);
            e.isHap = "hap".equalsIgnoreCase(o.optString("ext", ""));
            e.size = o.optLong("size", -1);
            e.base = base;
            e.url = o.optString("url", base + o.optString("file", ""));
            if (e.no.isEmpty() || e.pkg.isEmpty() || e.code <= 0) continue;
            out.add(e);
        }
        if (out.isEmpty()) throw new Exception("registry 为空");
        return out;
    }

    /**
     * 解析文件名 {编号}_{包名}_{code}_{version}。包名可能含下划线，
     * 所以从右往左取：version、code，最左取编号，中间全部拼回包名。
     */
    static Entry parseName(String base, String name, boolean isHap) {
        String stem = name.substring(0, name.lastIndexOf('.'));
        String[] seg = stem.split("_");
        if (seg.length < 4) return null;

        String no = seg[0];
        String version = seg[seg.length - 1];
        String codeStr = seg[seg.length - 2];
        long code;
        try {
            code = Long.parseLong(codeStr);
        } catch (NumberFormatException e) {
            return null;
        }
        StringBuilder pkg = new StringBuilder();
        for (int i = 1; i < seg.length - 2; i++) {
            if (i > 1) pkg.append('_');
            pkg.append(seg[i]);
        }
        if (pkg.length() == 0) return null;

        Entry e = new Entry();
        e.no = no;
        e.pkg = pkg.toString();
        e.version = version;
        e.code = code;
        e.isHap = isHap;
        e.base = base;
        e.url = base + name;
        return e;
    }

    private static void merge(Map<String, Entry> map, Entry e) {
        Entry old = map.get(e.no);
        if (old == null || e.code > old.code) {
            map.put(e.no, e);
        }
    }

    private static String get(String url, int readTimeout) throws Exception {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(4000);
            c.setReadTimeout(readTimeout);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", "HapRunner-Market/1");
            c.setRequestProperty("Cache-Control", "no-cache");
            int code = c.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            return bo.toString("UTF-8");
        } finally {
            if (c != null) c.disconnect();
        }
    }
}

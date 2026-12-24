package com.haprunner;

import android.content.Context;
import android.util.Log;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

/**
 * 包指纹台账：导入时记录整包 SHA-256 与证书指纹，运行前比对，识别被二次打包 / 篡改的包；
 * 另维护一份恶意指纹黑名单，命中即拒绝运行。
 *
 * 回退：{@link #FINGERPRINT_ENABLED} 置 false 即跳过台账与黑名单校验，回到原判定流程；
 * 台账只存本机 SharedPreferences，不阻止查看包信息与判定码。
 */
public final class FingerprintLedger {

    private static final String TAG = "HAPRUNNER";
    private static final String PREFS = "hap_runner";
    private static final String KEY_LEDGER = "fp_ledger";
    private static final String KEY_BLACKLIST = "fp_blacklist";

    /** 总开关：false 时不做指纹比对与黑名单拦截 */
    public static boolean FINGERPRINT_ENABLED = true;

    /** 校验结果 */
    public enum Status {
        /** 台账一致，未命中黑名单 */
        OK,
        /** 包内容与导入时记录不一致，疑似被篡改 / 二次打包 */
        HASH_MISMATCH,
        /** 证书 / 指纹命中恶意黑名单 */
        BLACKLISTED
    }

    private FingerprintLedger() {
    }

    /** 导入完成后登记（或刷新）该包指纹台账。 */
    public static void register(Context ctx, HapPackage pkg) {
        if (!FINGERPRINT_ENABLED || ctx == null || pkg == null) {
            return;
        }
        try {
            JSONObject ledger = readJson(ctx, KEY_LEDGER);
            JSONObject node = new JSONObject();
            node.put("sha", pkg.sha == null ? "" : pkg.sha);
            node.put("cert", pkg.certFingerprint == null ? "-" : pkg.certFingerprint);
            node.put("bundle", pkg.bundleName == null ? "" : pkg.bundleName);
            node.put("module", pkg.moduleName == null ? "" : pkg.moduleName);
            node.put("storageKey", pkg.storageKey());
            node.put("at", System.currentTimeMillis());
            ledger.put(ledgerKey(pkg), node);
            writeJson(ctx, KEY_LEDGER, ledger);
        } catch (Throwable t) {
            Log.w(TAG, "ledger register failed: " + t.getMessage());
        }
    }

    /**
     * 运行前校验：先查黑名单，再比对台账哈希。
     * 台账无记录（首次见到的包）按 OK 放行，待本次 register 后下次比对。
     */
    public static Status verify(Context ctx, HapPackage pkg) {
        if (!FINGERPRINT_ENABLED || ctx == null || pkg == null) {
            return Status.OK;
        }
        try {
            if (isBlacklisted(ctx, pkg)) {
                return Status.BLACKLISTED;
            }
            JSONObject ledger = readJson(ctx, KEY_LEDGER);
            JSONObject node = ledger.optJSONObject(ledgerKey(pkg));
            if (node == null) {
                return Status.OK;
            }
            String recorded = node.optString("sha", "");
            if (!recorded.isEmpty() && !recorded.equals(pkg.sha == null ? "" : pkg.sha)) {
                return Status.HASH_MISMATCH;
            }
            return Status.OK;
        } catch (Throwable t) {
            Log.w(TAG, "ledger verify failed: " + t.getMessage());
            return Status.OK;
        }
    }

    /** 是否命中黑名单：按整包 SHA-256 或证书指纹匹配。 */
    public static boolean isBlacklisted(Context ctx, HapPackage pkg) {
        if (ctx == null || pkg == null) {
            return false;
        }
        List<String> list = blacklist(ctx);
        if (list.isEmpty()) {
            return false;
        }
        String sha = pkg.sha == null ? "" : pkg.sha.toLowerCase();
        String cert = pkg.certFingerprint == null ? "" : pkg.certFingerprint.toLowerCase();
        for (String item : list) {
            String t = item == null ? "" : item.trim().toLowerCase();
            if (t.isEmpty()) continue;
            if (!sha.isEmpty() && sha.equals(t)) return true;
            if (!cert.isEmpty() && cert.equals(t)) return true;
        }
        return false;
    }

    /** 读取黑名单（换行 / 逗号分隔的 SHA-256 或证书指纹）。 */
    public static List<String> blacklist(Context ctx) {
        List<String> out = new ArrayList<>();
        if (ctx == null) return out;
        String s = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_BLACKLIST, "");
        if (s == null || s.isEmpty()) return out;
        String[] parts = s.split("[,\\n\\r]");
        for (String p : parts) {
            if (p != null && !p.trim().isEmpty()) out.add(p.trim());
        }
        return out;
    }

    /** 追加一条黑名单指纹（SHA-256 或证书指纹）。 */
    public static void addBlacklist(Context ctx, String fingerprint) {
        if (ctx == null || fingerprint == null || fingerprint.trim().isEmpty()) return;
        List<String> list = blacklist(ctx);
        String t = fingerprint.trim();
        if (!list.contains(t)) {
            list.add(t);
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putString(KEY_BLACKLIST, String.join(",", list)).apply();
        }
    }

    /** 移除一条黑名单指纹。 */
    public static void removeBlacklist(Context ctx, String fingerprint) {
        if (ctx == null || fingerprint == null) return;
        List<String> list = blacklist(ctx);
        list.removeAll(Arrays.asList(fingerprint.trim()));
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_BLACKLIST, String.join(",", list)).apply();
    }

    private static String ledgerKey(HapPackage pkg) {
        String bundle = pkg.bundleName == null ? "" : pkg.bundleName;
        String module = pkg.moduleName == null ? "" : pkg.moduleName;
        String ability = pkg.primaryAbility() == null ? "" : pkg.primaryAbility();
        return bundle + "::" + module + "::" + ability;
    }

    private static JSONObject readJson(Context ctx, String key) throws Exception {
        String s = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, "{}");
        if (s == null || s.isEmpty()) return new JSONObject();
        return new JSONObject(s);
    }

    private static void writeJson(Context ctx, String key, JSONObject o) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(key, o.toString()).apply();
    }

    /** 清理已删除包的台账记录；liveStorageKeys 为当前仍在仓库内的包 storageKey 集合。 */
    public static void prune(Context ctx, Set<String> liveStorageKeys) {
        if (!FINGERPRINT_ENABLED || ctx == null || liveStorageKeys == null) {
            return;
        }
        try {
            JSONObject ledger = readJson(ctx, KEY_LEDGER);
            List<String> drop = new ArrayList<>();
            Iterator<String> it = ledger.keys();
            while (it.hasNext()) {
                String k = it.next();
                JSONObject n = ledger.optJSONObject(k);
                String sk = n != null ? n.optString("storageKey", "") : "";
                if (sk.isEmpty() || !liveStorageKeys.contains(sk)) {
                    drop.add(k);
                }
            }
            for (String k : drop) {
                ledger.remove(k);
            }
            if (!drop.isEmpty()) {
                writeJson(ctx, KEY_LEDGER, ledger);
            }
        } catch (Throwable t) {
            Log.w(TAG, "ledger prune failed: " + t.getMessage());
        }
    }

    /** 调试用：列出台账登记的包与指纹短值。 */
    public static String dump(Context ctx) {
        try {
            JSONObject ledger = readJson(ctx, KEY_LEDGER);
            StringBuilder sb = new StringBuilder();
            Iterator<String> it = ledger.keys();
            while (it.hasNext()) {
                String k = it.next();
                JSONObject n = ledger.optJSONObject(k);
                if (n != null) {
                    String sha = n.optString("sha", "");
                    sb.append(k).append(" sha=")
                            .append(sha.length() >= 12 ? sha.substring(0, 12) : sha).append("\n");
                }
            }
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }
}

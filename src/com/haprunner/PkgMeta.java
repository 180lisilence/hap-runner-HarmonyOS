package com.haprunner;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 每包轻量元数据：收藏标记、自定义分组、最近运行时间。
 * 以 {@link HapPackage#storageKey()} 为键，存进宿主 SP，不引入数据库；
 * 包被删除后由 {@link #prune(Set)} 清理对应元数据。
 */
public class PkgMeta {

    private static final String PREFS = "hap_runner";
    private static final String PREFIX = "meta.";

    private final SharedPreferences sp;

    public PkgMeta(Context ctx) {
        this.sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private String key(String storageKey, String field) {
        return PREFIX + storageKey + "." + field;
    }

    public boolean isFav(String storageKey) {
        return sp.getBoolean(key(storageKey, "fav"), false);
    }

    public void setFav(String storageKey, boolean fav) {
        sp.edit().putBoolean(key(storageKey, "fav"), fav).apply();
    }

    public String group(String storageKey) {
        String g = sp.getString(key(storageKey, "group"), "");
        return g == null ? "" : g.trim();
    }

    public void setGroup(String storageKey, String group) {
        String g = group == null ? "" : group.trim();
        sp.edit().putString(key(storageKey, "group"), g).apply();
    }

    public long lastRunAt(String storageKey) {
        return sp.getLong(key(storageKey, "run"), 0L);
    }

    public void markRun(String storageKey) {
        sp.edit().putLong(key(storageKey, "run"), System.currentTimeMillis()).apply();
    }

    /** 已保存的非空分组名，去重保序。 */
    public List<String> allGroups() {
        Set<String> out = new LinkedHashSet<>();
        for (String k : sp.getAll().keySet()) {
            if (k.startsWith(PREFIX) && k.endsWith(".group")) {
                String g = sp.getString(k, "");
                if (g != null && !g.isEmpty()) {
                    out.add(g.trim());
                }
            }
        }
        return new ArrayList<>(out);
    }

    /** 清理已不在册包的元数据；liveKeys 为当前在册 storageKey 集合。 */
    public void prune(Set<String> liveKeys) {
        SharedPreferences.Editor e = sp.edit();
        for (String k : sp.getAll().keySet()) {
            if (!k.startsWith(PREFIX)) {
                continue;
            }
            int dot = k.lastIndexOf('.');
            String storageKey = k.substring(PREFIX.length(), dot);
            if (!liveKeys.contains(storageKey)) {
                e.remove(k);
            }
        }
        e.apply();
    }
}

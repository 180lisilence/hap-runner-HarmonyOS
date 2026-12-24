package com.haprunner;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Build;
import android.util.Log;

import org.json.JSONObject;

/**
 * 系统能力桥接：把鸿蒙 ArkTS 侧调用的系统能力落到 Android 实现。
 *
 * 当前只桥接两个最基础能力：网络状态查询（@ohos.net.connection）、设备信息读取（@ohos.deviceInfo）。
 * 方法返回 JSON 字符串，便于后续引擎 napi 回调或宿主查询直接回传；未桥接的能力不在此类补实现。
 *
 * 回退：本类为独立桥接层，HapRuntimeBridge 里的转发入口注释掉即回到“未实现”状态，不影响主流程。
 */
public final class ApiBridge {

    private static final String TAG = "HAPRUNNER";

    private ApiBridge() {
    }

    /** 网络状态结果（对齐 @ohos.net.connection 摘要字段） */
    public static final class NetState {
        public boolean available;
        public boolean connected;
        public boolean roaming;
        public String typeName = "-";

        String toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("available", available);
                o.put("connected", connected);
                o.put("roaming", roaming);
                o.put("typeName", typeName == null ? "-" : typeName);
            } catch (Throwable ignored) {
            }
            return o.toString();
        }
    }

    /** 设备信息结果（对齐 @ohos.deviceInfo 字段） */
    public static final class DeviceState {
        public String model = "-";
        public String brand = "-";
        public String device = "-";
        public String product = "-";
        public String manufacturer = "-";
        public String hardware = "-";
        public int sdkInt = 0;

        String toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("model", model);
                o.put("brand", brand);
                o.put("device", device);
                o.put("product", product);
                o.put("manufacturer", manufacturer);
                o.put("hardware", hardware);
                o.put("sdkInt", sdkInt);
            } catch (Throwable ignored) {
            }
            return o.toString();
        }
    }

    /** 网络状态查询：读取系统活动网络，取不到时返回不可用的空结果，不抛异常。 */
    public static NetState queryNetwork(Context ctx) {
        NetState state = new NetState();
        if (ctx == null) {
            return state;
        }
        try {
            ConnectivityManager cm =
                    (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                return state;
            }
            NetworkInfo info = cm.getActiveNetworkInfo();
            if (info == null) {
                return state;
            }
            state.connected = info.isConnected();
            state.available = info.isAvailable();
            state.roaming = info.isRoaming();
            state.typeName = info.getTypeName() != null ? info.getTypeName() : "-";
        } catch (Throwable t) {
            Log.w(TAG, "ApiBridge.queryNetwork failed: " + t.getMessage());
        }
        return state;
    }

    /** 设备信息读取：反射/字段直读 Build 静态字段，取不到回退 "-"。 */
    public static DeviceState queryDeviceInfo(Context ctx) {
        DeviceState d = new DeviceState();
        try {
            d.model = safe(Build.MODEL);
            d.brand = safe(Build.BRAND);
            d.device = safe(Build.DEVICE);
            d.product = safe(Build.PRODUCT);
            d.manufacturer = safe(Build.MANUFACTURER);
            d.hardware = safe(Build.HARDWARE);
            d.sdkInt = Build.VERSION.SDK_INT;
        } catch (Throwable t) {
            Log.w(TAG, "ApiBridge.queryDeviceInfo failed: " + t.getMessage());
        }
        return d;
    }

    /** 网络状态 JSON 字符串（供桥接入口直接回传） */
    public static String networkJson(Context ctx) {
        return queryNetwork(ctx).toJson();
    }

    /** 设备信息 JSON 字符串（供桥接入口直接回传） */
    public static String deviceJson(Context ctx) {
        return queryDeviceInfo(ctx).toJson();
    }

    private static String safe(String v) {
        return v != null && !v.isEmpty() ? v : "-";
    }
}

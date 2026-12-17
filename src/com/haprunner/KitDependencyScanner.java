package com.haprunner;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 静态依赖预检：扫描 module.json 声明的 dependencies / abilities(skills) / extensionAbilities /
 * requestPermissions，匹配预置的“跨平台不支持 / 未验证”系统能力清单。
 *
 * 只做识别与标记，不改运行逻辑：命中后卡片给角标、详情列原因，用户仍可点运行（先看预检警告）。
 * 回退：把 {@link #ENABLED} 置 false，或清空 {@link #RULES}，扫描即不命中，主判定落回原流程。
 */
public final class KitDependencyScanner {

    /** 总开关：false 时跳过全部预检，恢复原判定流程 */
    public static boolean ENABLED = true;

    /** 类别：明确不支持（Android 宿主无对等实现） */
    public static final String CAT_UNSUPPORTED = "unsupported";
    /** 类别：未验证（当前运行器未实测，可能可用也可能残缺） */
    public static final String CAT_UNVERIFIED = "unverified";

    /** 单条命中记录 */
    public static final class Hit {
        public final String kit;
        public final String category;
        public final String reason;

        Hit(String kit, String category, String reason) {
            this.kit = kit;
            this.category = category;
            this.reason = reason;
        }

        public boolean isUnsupported() {
            return CAT_UNSUPPORTED.equals(category);
        }
    }

    private static final class Rule {
        final String[] keys;
        final String kit;
        final String category;
        final String reason;

        Rule(String category, String kit, String reason, String... keys) {
            this.category = category;
            this.kit = kit;
            this.reason = reason;
            this.keys = keys;
        }
    }

    /**
     * 预置清单：高频鸿蒙独有 Kit / 系统能力。
     * keys 为小写匹配关键字，命中候选串（依赖名 / 能力名 / 权限名 / skill 字符串）任一即计入。
     * 新增能力先归 unverified，真机复测确认跑不通再改 unsupported。
     */
    private static final List<Rule> RULES = new ArrayList<>();

    static {
        // ---- 明确不支持：Android 宿主无对等实现 ----
        RULES.add(new Rule(CAT_UNSUPPORTED, "分布式软总线 / 跨设备协同",
                "依赖分布式软总线与跨设备流转，Android 宿主无对等实现，跨设备相关功能不可用。",
                "distributeddevicemanager", "distributedschedule", "distributedkvstore",
                "distributeddatashare", "distributedobject", "distributeddataobject"));
        RULES.add(new Rule(CAT_UNSUPPORTED, "推送 Kit",
                "鸿蒙推送通道未桥接，后台唤醒与通知推送在当前运行器不可用。",
                "pushkit", "@ohos.push", "pushservice", "pushcallback"));
        RULES.add(new Rule(CAT_UNSUPPORTED, "语音识别 Speech Kit",
                "语音识别能力未桥接，语音输入/听写相关功能会失效。",
                "speechrecognizer", "speechrecognition", "voicerecognition", "speechengine"));
        RULES.add(new Rule(CAT_UNSUPPORTED, "语音合成 TTS",
                "文本转语音未桥接，朗读/语音播报相关功能会失效。",
                "texttospeech", "ttsengine", "speechsythesizer"));
        RULES.add(new Rule(CAT_UNSUPPORTED, "服务卡片",
                "服务卡片框架未桥接，桌面卡片与卡片交互在当前运行器不可用。",
                "formkit", "@ohos.form", "cardservice", "formbinding"));
        RULES.add(new Rule(CAT_UNSUPPORTED, "通话 Kit",
                "电话通话能力未桥接，拨号/来电相关功能不可用。",
                "@ohos.call", "callmanager", "telephonycall", "callability"));
        RULES.add(new Rule(CAT_UNSUPPORTED, "WLAN 管理",
                "WLAN 扫描/配置未桥接，网络信息读取相关功能可能残缺。",
                "wifimanager", "@ohos.wifi", "wifidevice", "wifiscan"));
        RULES.add(new Rule(CAT_UNSUPPORTED, "蓝牙",
                "蓝牙能力未桥接，蓝牙设备扫描/连接相关功能不可用。",
                "bluetooth", "bleadvertiser", "blecentral", "blegatt"));
        RULES.add(new Rule(CAT_UNSUPPORTED, "NFC",
                "NFC 读写未桥接，刷卡/标签读取相关功能不可用。",
                "@ohos.nfc", "nfctag", "nfccontroller", "tagsession"));

        // ---- 未验证：当前运行器未实测，先挂待验证台账 ----
        RULES.add(new Rule(CAT_UNVERIFIED, "账号 Kit",
                "系统账号/授权登录尚未实测，登录相关流程可能不可用。",
                "osaccount", "@ohos.account", "userauth", "authexplorer"));
        RULES.add(new Rule(CAT_UNVERIFIED, "网络连接",
                "网络状态查询桥接状态待复测，联网判断可能返回空值。",
                "net.connection", "netconnection", "connection", "netstate"));
        RULES.add(new Rule(CAT_UNVERIFIED, "设备信息",
                "设备型号读取桥接状态待复测，机型信息可能返回 undefined。",
                "deviceinfo", "productmodel", "devicetype", "brandname"));
        RULES.add(new Rule(CAT_UNVERIFIED, "传感器",
                "传感器数据未实测，加速度/陀螺仪等读数可能取不到。",
                "sensorkit", "sensor", "sensorcontroller"));
        RULES.add(new Rule(CAT_UNVERIFIED, "定位",
                "位置能力未实测，经纬度/城市定位可能返回空值。",
                "geolocation", "locationmanager", "geoLocation", "location"));
    }

    private KitDependencyScanner() {
    }

    /**
     * 扫描解析后的包，把命中结果写入 p.kitUnsupported / p.kitUnverified / p.kitHits。
     * 开关关闭或清单为空时不写任何命中，保持原判定。
     */
    public static void scan(HapPackage p) {
        p.kitUnsupported.clear();
        p.kitUnverified.clear();
        p.kitHits.clear();
        if (!ENABLED || RULES.isEmpty()) {
            return;
        }
        List<String> candidates = new ArrayList<>();
        addAll(candidates, p.dependencies);
        addAll(candidates, p.abilities);
        addAll(candidates, p.extensionAbilities);
        addAll(candidates, p.permissions);
        addAll(candidates, p.skillStrings);

        for (Rule rule : RULES) {
            boolean hit = false;
            for (String cand : candidates) {
                if (matches(rule, cand)) {
                    hit = true;
                    break;
                }
            }
            if (hit) {
                Hit h = new Hit(rule.kit, rule.category, rule.reason);
                p.kitHits.add(h);
                if (CAT_UNSUPPORTED.equals(rule.category)) {
                    p.kitUnsupported.add(rule.kit);
                } else {
                    p.kitUnverified.add(rule.kit);
                }
            }
        }
    }

    private static boolean matches(Rule rule, String candidate) {
        if (candidate == null) {
            return false;
        }
        String hay = candidate.toLowerCase(Locale.ROOT);
        for (String key : rule.keys) {
            if (hay.contains(key)) {
                return true;
            }
        }
        return false;
    }

    private static void addAll(List<String> out, List<String> in) {
        if (in != null) {
            out.addAll(in);
        }
    }
}

package com.haprunner;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Process;

import ohos.stage.ability.adapter.StageApplication;

/**
 * ArkUI-X 宿主 Application（仅在带运行时构建时编入）。
 * 负责初始化 ArkUI-X 的资源路径与引擎，必须在 AndroidManifest 的 <application android:name> 中声明。
 */
public class HapApp extends StageApplication {

    private static final String HOST_PROCESS_SUFFIX = ":host";

    @Override
    public void onCreate() {
        // 仅在 :host 独立进程安装崩溃兜底：把 Java 未捕获异常记入本机日志后退出宿主进程，
        // 回主界面，避免不规整包导致宿主进程无声闪退；主进程不挂这个 handler。
        if (currentProcessName() != null && currentProcessName().endsWith(HOST_PROCESS_SUFFIX)) {
            installHostCrashHandler();
        }
        // 引擎初始化前先把内置模块树补齐到 files 目录，避免 abc/清单缺失导致 Ability 无法创建
        BakedBundleBootstrap.ensureBakedModules(this);
        super.onCreate();
    }

    /**
     * 运行器外壳不在 Application 初始化阶段自动加载/渲染内置基线 Ability；
     * 只有用户在列表里点「运行」、由 {@link HapHostActivity} 按需创建时才加载 UI。
     * 否则引擎会在启动时自动拉起内置包，把 MainActivity 外壳顶成黑屏。
     */
    @Override
    public boolean onShouldLoadUI() {
        return false;
    }

    /** 宿主进程未捕获异常：记录日志后终止 :host 进程，下次运行由主进程重建。 */
    private void installHostCrashHandler() {
        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            try {
                OpLog.record(this, "宿主崩溃", "线程 " + thread.getName() + "：" + throwable);
            } catch (Throwable ignored) {
                // 日志写入失败不影响退出流程
            }
            Process.killProcess(Process.myPid());
            System.exit(1);
        });
    }

    /** 取当前进程名；取不到返回空串。 */
    private String currentProcessName() {
        try {
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) {
                return "";
            }
            for (ActivityManager.RunningAppProcessInfo p : am.getRunningAppProcesses()) {
                if (p.pid == Process.myPid()) {
                    return p.processName != null ? p.processName : "";
                }
            }
        } catch (Throwable ignored) {
        }
        return "";
    }
}

package com.haprunner;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/**
 * 分片校验工具：把安装包按固定块切分，逐块计算 SHA-256，便于定位损坏块。
 *
 * 整包期望值哈希仍以清单（latest.json）为准；这里的块摘要用于：
 * 1. 下载中断续传时，按块边界只补未完成部分，不重下整包；
 * 2. 校验失败时定位到具体损坏块，反馈/重下只针对该块。
 *
 * 回退：本工具为独立静态类，下载主流程不强制依赖；注释掉调用即回到整包单哈希校验。
 */
public final class ChunkVerifier {

    /** 默认分片数（3–5 块区间取 4） */
    public static final int DEFAULT_CHUNKS = 4;
    /** 单块读取缓冲区 */
    private static final int BUFFER = 16384;

    private ChunkVerifier() {
    }

    /** 计算文件按 chunks 切分后的各块 SHA-256 摘要（小写十六进制）。 */
    public static List<String> chunkHashes(File f, int chunks) throws Exception {
        int n = chunks <= 0 ? DEFAULT_CHUNKS : chunks;
        long len = f.length();
        long chunkSize = Math.max(1, (len + n - 1) / n);
        List<String> out = new ArrayList<>();
        MessageDigest[] digests = new MessageDigest[n];
        for (int i = 0; i < n; i++) {
            digests[i] = MessageDigest.getInstance("SHA-256");
        }
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[BUFFER];
            long pos = 0;
            int read;
            while ((read = in.read(buf)) > 0) {
                for (int i = 0; i < read; i++) {
                    long off = pos + i;
                    int idx = (int) Math.min(n - 1, off / chunkSize);
                    digests[idx].update(buf[i]);
                }
                pos += read;
            }
        }
        for (MessageDigest d : digests) {
            StringBuilder sb = new StringBuilder(64);
            for (byte b : d.digest()) sb.append(String.format("%02x", b));
            out.add(sb.toString());
        }
        return out;
    }

    /** 整包 SHA-256（与 UpdateChecker.sha256 同源，便于复核） */
    public static String wholeHash(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[BUFFER];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder(64);
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }
}

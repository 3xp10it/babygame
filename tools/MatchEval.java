import com.wb.babygame.Mfcc;
import com.wb.babygame.SpeakMatcher;

import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * 用未参与训练的 TTS 声音（Yunjian + 高音变调）评估运行时的判定规则：
 *   1) 说对了能不能过（召回）
 *   2) 说成别的词会不会被误判成当前目标（误接受）
 * 输出不同 CEIL / MARGIN 组合下的结果，用来定 SpeakMatcher 里的常量。
 */
public class MatchEval {

    static short[] readWav(String path) throws Exception {
        AudioInputStream in = AudioSystem.getAudioInputStream(new File(path));
        byte[] bytes = in.readAllBytes();
        in.close();
        short[] pcm = new short[bytes.length / 2];
        for (int i = 0; i < pcm.length; i++) {
            int lo = bytes[i * 2] & 0xff;
            int hi = bytes[i * 2 + 1];
            pcm[i] = (short) ((hi << 8) | lo);
        }
        return pcm;
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 2) {
            SpeakMatcher.LEN_PEN = Float.parseFloat(args[2]);
        }
        if (args.length > 3) {
            SpeakMatcher.REL_WIN = Float.parseFloat(args[3]);
        }
        System.out.println("lenPen=" + SpeakMatcher.LEN_PEN
                + " relWin=" + SpeakMatcher.REL_WIN);
        SpeakMatcher m = SpeakMatcher.fromStream(new FileInputStream(args[0]));
        System.out.println("templates=" + m.templateCount());

        BufferedReader r = new BufferedReader(new InputStreamReader(
                new FileInputStream(args[1]), StandardCharsets.UTF_8));
        String line;

        float[] ceil = {1.50f, 1.70f, 1.90f, 2.10f, 2.40f};
        float[] margin = {0.00f, 0.10f, 0.20f, 0.30f};
        int[][] recall = new int[ceil.length][margin.length];
        int[][] falseAcc = new int[ceil.length][margin.length];
        float[] hardVals = {2.60f, 3.00f, 3.40f};
        float[] rules = {2.20f, 2.40f, 2.60f, 2.80f};
        int[] r2ok = new int[rules.length];
        int[] r2bad = new int[rules.length];
        int[] recall2 = new int[hardVals.length];
        int[] false2 = new int[hardVals.length];
        int pos = 0, neg = 0, top1 = 0;

        while ((line = r.readLine()) != null) {
            String[] p = line.split("\\|", 4);
            if (p.length < 4) continue;
            int word = Integer.parseInt(p[0]);
            short[] pcm = readWav(p[3]);
            short[] seg = SpeakMatcher.trim(pcm);
            if (seg == null) {
                System.out.println("skip " + p[1] + "/" + p[2] + " (silent)");
                continue;
            }
            float[][] q = SpeakMatcher.decimate(Mfcc.extract(seg, 16000));
            int n = m.templateCount();
            float[] d = new float[n];
            for (int i = 0; i < n; i++) {
                d[i] = m.distance(q, i);
            }
            for (int t = 0; t < SpeakMatcher.WORD_COUNT; t++) {
                float td = 1e9f, od = 1e9f;
                for (int i = 0; i < n; i++) {
                    if (m.wordAt(i) == t) {
                        if (d[i] < td) td = d[i];
                    } else if (d[i] < od) {
                        od = d[i];
                    }
                }
                boolean truth = t == word;
                if (truth) {
                    pos++;
                    boolean isBest = true;
                    for (int i = 0; i < n; i++) {
                        if (m.wordAt(i) != t && d[i] < td) { isBest = false; break; }
                    }
                    if (isBest) top1++;
                } else {
                    neg++;
                }
                for (int ci = 0; ci < ceil.length; ci++) {
                    for (int mi = 0; mi < margin.length; mi++) {
                        boolean acc = td <= ceil[ci] && td <= od + margin[mi];
                        if (truth && acc) recall[ci][mi]++;
                        if (!truth && acc) falseAcc[ci][mi]++;
                    }
                }
                boolean acc = SpeakMatcher.accept(td, od);
                // 候选规则：只要「目标词就是最像的那个」就认，用距离上限兜住纯噪声
                for (int ri = 0; ri < rules.length; ri++) {
                    float cap = rules[ri];
                    boolean a2 = td <= od + 0.05f && td <= cap;
                    if (truth && a2) r2ok[ri]++;
                    if (!truth && a2) r2bad[ri]++;
                }
                for (int hi = 0; hi < hardVals.length; hi++) {
                    if (truth && acc) recall2[hi]++;
                    if (!truth && acc) false2[hi]++;
                }
                if (truth) {
                    System.out.printf("%-6s %-6s target=%-2d tD=%.3f oD=%.3f gap=%+.3f%n",
                            p[1], p[2], t, td, od, od - td);
                }
            }
        }
        r.close();

        System.out.println();
        System.out.printf("top1(最近的就是正确答案)=%.1f%%  pos=%d neg=%d%n",
                100.0 * top1 / pos, pos, neg);
        System.out.printf("%-6s", "ceil\\mg");
        for (float mg : margin) System.out.printf("  m=%.2f", mg);
        System.out.println("      (recall / false-accept%)");
        for (int ci = 0; ci < ceil.length; ci++) {
            System.out.printf("%-6.2f", ceil[ci]);
            for (int mi = 0; mi < margin.length; mi++) {
                System.out.printf("  %5.1f/%4.1f",
                        100.0 * recall[ci][mi] / pos,
                        100.0 * falseAcc[ci][mi] / neg);
            }
            System.out.println();
        }
        System.out.println("实际规则 SpeakMatcher.accept():");
        System.out.printf("  recall=%5.1f%%  false-accept=%4.1f%%%n",
                100.0 * recall2[0] / pos, 100.0 * false2[0] / neg);
        System.out.println("候选规则 td<=od+0.05 且 td<=cap:");
        for (int ri = 0; ri < rules.length; ri++) {
            System.out.printf("  cap=%.2f  recall=%5.1f%%  false-accept=%4.1f%%%n",
                    rules[ri], 100.0 * r2ok[ri] / pos, 100.0 * r2bad[ri] / neg);
        }
        System.out.printf("  噪声样本 tD=2.040 oD=2.063 -> %s%n",
                SpeakMatcher.accept(2.040f, 2.063f) ? "接受(坏)" : "拒绝(好)");
        System.out.printf("  噪声样本 tD=2.217 oD=2.296 -> %s%n",
                SpeakMatcher.accept(2.217f, 2.296f) ? "接受(坏)" : "拒绝(好)");
    }
}

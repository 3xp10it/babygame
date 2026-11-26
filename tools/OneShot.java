import com.wb.babygame.Mfcc;
import com.wb.babygame.SpeakMatcher;

import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.File;
import java.io.FileInputStream;

/** 对单个 wav 打印与 12 个词的最近距离，用于诊断真机录音。 */
public class OneShot {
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

    static final String[] NAMES = {"小狗", "小猫", "小鸭", "苹果", "香蕉", "汽车",
            "飞机", "鸡蛋", "牛奶", "葡萄", "西瓜", "消防员"};

    public static void main(String[] args) throws Exception {
        SpeakMatcher m = SpeakMatcher.fromStream(new FileInputStream(args[0]));
        short[] pcm = readWav(args[1]);
        short[] seg = SpeakMatcher.trim(pcm);
        System.out.println(args[1] + " len=" + pcm.length
                + " seg=" + (seg == null ? "null" : seg.length));
        if (seg == null) {
            return;
        }
        float[][] q = SpeakMatcher.decimate(Mfcc.extract(seg, 16000));
        System.out.println("frames=" + q.length);
        float[] best = new float[SpeakMatcher.WORD_COUNT];
        for (int w = 0; w < best.length; w++) {
            best[w] = 1e9f;
        }
        for (int i = 0; i < m.templateCount(); i++) {
            float d = m.distance(q, i);
            int w = m.wordAt(i);
            if (d < best[w]) {
                best[w] = d;
            }
        }
        for (int w = 0; w < best.length; w++) {
            System.out.printf("  %-4s %.3f%n", NAMES[w], best[w]);
        }
    }
}

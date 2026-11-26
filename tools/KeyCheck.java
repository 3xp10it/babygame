import com.wb.babygame.Mfcc;
import com.wb.babygame.SpeakMatcher;

import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.File;
import java.io.FileInputStream;
import java.util.Random;

/**
 * 短句关键词局部匹配的阈值校验：
 *   1) 6 条短句语音本身（含关键词）应当通过
 *   2) 白噪声、静音、别的短句不应当通过
 */
public class KeyCheck {

    static short[] readWav(String p) throws Exception {
        AudioInputStream in = AudioSystem.getAudioInputStream(new File(p));
        byte[] b = in.readAllBytes();
        in.close();
        short[] s = new short[b.length / 2];
        for (int i = 0; i < s.length; i++) {
            s[i] = (short) (((b[i * 2 + 1]) << 8) | (b[i * 2] & 0xff));
        }
        return s;
    }

    public static void main(String[] a) throws Exception {
        SpeakMatcher m = SpeakMatcher.fromStream(new FileInputStream("assets/speak_templates.bin"));
        System.out.println("templates=" + m.templateCount());
        String[] names = {"猴子吃香蕉", "小猫喝牛奶", "宝宝吃苹果", "宝宝坐汽车", "宝宝吃鸡蛋", "小鸭吃西瓜"};

        System.out.println("--- 短句语音自身（应通过）---");
        for (int i = 0; i < 6; i++) {
            short[] pcm = readWav("tools/keytest/x" + i + "q.wav");
            SpeakMatcher.Result r = m.match(pcm, 12 + i);
            System.out.printf("%-8s kD=%.3f ok=%s%n", names[i], r.keyD, r.ok);
        }

        System.out.println("--- 交叉（说别的短句，不应通过）---");
        for (int i = 0; i < 6; i++) {
            short[] pcm = readWav("tools/keytest/x" + i + "q.wav");
            for (int j = 0; j < 6; j++) {
                if (i == j) continue;
                SpeakMatcher.Result r = m.match(pcm, 12 + j);
                System.out.printf("说%-8s 当%-8s kD=%.3f ok=%s%n",
                        names[i], names[j], r.keyD, r.ok);
            }
        }

        System.out.println("--- 白噪声 / 静音（不应通过）---");
        Random rnd = new Random(7);
        for (int t = 0; t < 3; t++) {
            short[] noise = new short[16000 * 2];
            for (int i = 0; i < noise.length; i++) {
                noise[i] = (short) ((rnd.nextGaussian() * 900));
            }
            for (int j = 0; j < 6; j++) {
                SpeakMatcher.Result r = m.match(noise, 12 + j);
                System.out.printf("噪声当%-8s kD=%.3f ok=%s%n", names[j], r.keyD, r.ok);
            }
            break;
        }
        short[] quiet = new short[16000 * 2];
        for (int j = 0; j < 6; j++) {
            SpeakMatcher.Result r = m.match(quiet, 12 + j);
            System.out.printf("静音当%-8s kD=%.3f ok=%s%n", names[j], r.keyD, r.ok);
        }
    }
}

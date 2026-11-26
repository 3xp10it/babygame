import com.wb.babygame.Mfcc;

import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class TemplateCheck {
    static class T {
        int word;
        float[][] mfcc;
    }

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

    static float dtw(float[][] a, float[][] b) {
        int n = a.length, m = b.length;
        float[] prev = new float[m + 1];
        float[] cur = new float[m + 1];
        for (int j = 0; j <= m; j++) prev[j] = 1e9f;
        prev[0] = 0f;
        for (int i = 1; i <= n; i++) {
            cur[0] = 1e9f;
            for (int j = 1; j <= m; j++) {
                float cost = 0f;
                for (int k = 0; k < a[i - 1].length; k++) {
                    float d = a[i - 1][k] - b[j - 1][k];
                    cost += d * d;
                }
                cost = (float) Math.sqrt(cost);
                cur[j] = cost + Math.min(prev[j], Math.min(cur[j - 1], prev[j - 1]));
            }
            float[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[m] / (n + m);
    }

    public static void main(String[] args) throws Exception {
        String bin = args[0];
        String manifest = args[1];
        List<T> ts = new ArrayList<T>();
        DataInputStream d = new DataInputStream(new FileInputStream(bin));
        int magic = d.readInt();
        int ver = d.readInt();
        int count = d.readInt();
        for (int i = 0; i < count; i++) {
            T t = new T();
            t.word = d.readInt();
            int frames = d.readInt();
            t.mfcc = new float[frames][Mfcc.DIM];
            for (int f = 0; f < frames; f++) {
                for (int c = 0; c < Mfcc.DIM; c++) t.mfcc[f][c] = d.readFloat();
            }
            ts.add(t);
        }
        d.close();
        System.out.println("loaded " + ts.size() + " magic=" + Integer.toHexString(magic) + " ver=" + ver);

        BufferedReader r = new BufferedReader(new InputStreamReader(
                new FileInputStream(manifest), StandardCharsets.UTF_8));
        String line;
        int tested = 0, ok = 0;
        while ((line = r.readLine()) != null) {
            String[] p = line.split("\\|", 5);
            if (p.length < 5) continue;
            int word = Integer.parseInt(p[0]);
            String phrase = p[1];
            String pitch = p[3];
            if (!pitch.equals("child")) continue;
            if (!phrase.equals(phraseFor(word))) continue;  // 只测每个词的第一个写法
            float[][] q = Mfcc.extract(readWav(p[4]), 16000);
            float bestT = 1e9f, bestA = 1e9f;
            int bestW = -1;
            for (T t : ts) {
                float dist = dtw(q, t.mfcc);
                if (dist < bestA) {
                    bestA = dist;
                    bestW = t.word;
                }
                if (t.word == word && dist < bestT) bestT = dist;
            }
            boolean pass = bestW == word && bestT <= bestA + 0.08f;
            tested++;
            if (pass) ok++;
            System.out.printf("%s target=%d best=%d %.3f targetD=%.3f margin=%.3f %s%n",
                    phrase, word, bestW, bestA, bestT, bestT - bestA, pass ? "OK" : "MISS");
        }
        r.close();
        System.out.println("pass " + ok + "/" + tested);
    }

    static String phraseFor(int word) {
        String[] a = {"小狗", "小猫", "小鸭", "苹果", "香蕉", "汽车",
                "飞机", "鸡蛋", "牛奶", "葡萄", "西瓜", "消防员"};
        return a[word];
    }
}

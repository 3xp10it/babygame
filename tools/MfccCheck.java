import com.wb.babygame.Mfcc;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.File;

public class MfccCheck {
    static short[] read(String path) throws Exception {
        AudioInputStream in = AudioSystem.getAudioInputStream(new File(path));
        AudioFormat fmt = in.getFormat();
        byte[] bytes = in.readAllBytes();
        in.close();
        short[] pcm = new short[bytes.length / 2];
        for (int i = 0; i < pcm.length; i++) {
            int lo = bytes[i * 2] & 0xff;
            int hi = bytes[i * 2 + 1];
            pcm[i] = (short) ((hi << 8) | lo);
        }
        System.out.println("fmt=" + fmt);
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
        String base = args[0];
        String[] names = {"苹果", "赢我", "香蕉", "牛奶"};
        float[][][] f = new float[names.length][][];
        for (int i = 0; i < names.length; i++) {
            f[i] = Mfcc.extract(read(base + "/" + names[i] + ".mp3.wav"), 16000);
            System.out.println(names[i] + " frames=" + f[i].length);
        }
        for (int i = 0; i < names.length; i++) {
            for (int j = 0; j < names.length; j++) {
                if (i == j) continue;
                System.out.println(names[i] + " vs " + names[j] + " = " + dtw(f[i], f[j]));
            }
        }
    }
}

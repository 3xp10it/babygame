import com.wb.babygame.Mfcc;
import com.wb.babygame.SpeakMatcher;

import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** 用和 APK 完全相同的 Mfcc 实现，把 TTS 模板写成二进制资源。 */
public class TemplateBuilder {
    static class T {
        int word;
        String phrase;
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

    public static void main(String[] args) throws Exception {
        String manifest = args[0];
        String outPath = args[1];
        List<T> list = new ArrayList<T>();
        BufferedReader r = new BufferedReader(new InputStreamReader(
                new FileInputStream(manifest), StandardCharsets.UTF_8));
        String line;
        int minF = 9999, maxF = 0;
        while ((line = r.readLine()) != null) {
            if (line.trim().isEmpty()) continue;
            String[] p = line.split("\\|", 5);
            if (p.length < 5) continue;
            T t = new T();
            t.word = Integer.parseInt(p[0]);
            t.phrase = p[1];
            short[] pcm = readWav(p[4]);
            // 和运行时完全一致：先去首尾静音再提特征
            short[] seg = SpeakMatcher.trim(pcm);
            if (seg == null) {
                System.out.println("skip silent " + t.phrase + " " + p[4]);
                continue;
            }
            t.mfcc = Mfcc.extract(seg, 16000);
            if (t.mfcc.length < 8) {
                System.out.println("skip short " + t.phrase + " " + p[4]);
                continue;
            }
            minF = Math.min(minF, t.mfcc.length);
            maxF = Math.max(maxF, t.mfcc.length);
            list.add(t);
        }
        r.close();

        File out = new File(outPath);
        File parent = out.getParentFile();
        if (parent != null) parent.mkdirs();
        DataOutputStream d = new DataOutputStream(new FileOutputStream(out));
        d.writeInt(0x42475450);   // BGTP
        d.writeInt(1);
        d.writeInt(list.size());
        for (T t : list) {
            d.writeInt(t.word);
            d.writeInt(t.mfcc.length);
            for (float[] frame : t.mfcc) {
                for (float v : frame) d.writeFloat(v);
            }
        }
        d.close();
        System.out.println("templates=" + list.size() + " frames=" + minF + ".." + maxF
                + " bytes=" + out.length());
    }
}

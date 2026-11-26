package com.wb.babygame;

import android.app.Activity;
import android.content.res.AssetFileDescriptor;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;

/**
 * 语音不走系统 TTS：OPPO/ColorOS 的「关联启动」拦截会把第三方 app 绑定
 * 讯飞 TTS 服务的请求挡掉（logcat: AppsFilter ... BLOCKED），
 * 所以所有台词都用 edge-tts 预合成成 mp3 打包在 assets/ 里，直接播放。
 * 好处是任何机型都一定有声音，音质也比系统默认引擎好。
 */
public class MainActivity extends Activity implements GameView.Host {

    private MediaPlayer mp;
    private GameView game;
    private boolean exiting = false;            // 已经说过「再见」，等语音播完就退出
    private volatile boolean paused = false;    // onPause 之后禁止任何播放
    private String lastSaidKey = null;
    private long lastSaidAt = 0L;
    private int lastSaidMs = 0;
    private volatile boolean speaking = false;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        game = new GameView(this, this);
        setContentView(game);
        goFullscreen();

        say("welcome");
    }

    /**
     * 播放 assets 里的 <key>.mp3，上一句会被打断。
     * @return 音频时长（毫秒），0 表示播放失败；调用方据此安排下一题，避免话没说完就切走
     */
    @Override
    public int say(String key) {
        if (key == null || key.length() == 0) {
            return 0;
        }
        // 应用不在前台就绝不再出声。以前 Activity 已经退到后台，
        // 界面里残留的定时任务还能接着调播放，听起来就是「退出了还在念」。
        if (paused || isFinishing()) {
            return 0;
        }
        long now = System.currentTimeMillis();
        if (key.equals(lastSaidKey) && now - lastSaidAt < 700L) {
            return lastSaidMs;       // 同一句刚播过，别再叠一遍
        }
        lastSaidKey = key;
        lastSaidAt = now;
        stopVoice();
        AssetFileDescriptor afd = null;
        int duration = 0;
        try {
            afd = getAssets().openFd(key + ".mp3");
            final MediaPlayer p = new MediaPlayer();
            p.setLooping(false);
            p.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            p.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer m) {
                    speaking = false;
                    try {
                        m.release();
                    } catch (Throwable ignored) {
                    }
                    if (mp == m) {
                        mp = null;
                    }
                }
            });
            p.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer m, int what, int extra) {
                    speaking = false;
                    return false;
                }
            });
            p.prepare();
            duration = p.getDuration();
            mp = p;
            speaking = true;
            p.start();
            log("say " + key + " dur=" + duration);
        } catch (Throwable t) {
            speaking = false;
            log("say fail " + key + " " + t);
        } finally {
            if (afd != null) {
                try {
                    afd.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return duration;
    }

    private void stopVoice() {
        speaking = false;
        if (mp != null) {
            try {
                mp.stop();
            } catch (Throwable ignored) {
            }
            try {
                mp.release();
            } catch (Throwable ignored) {
            }
            mp = null;
        }
    }

    @Override
    public void dbg(String s) {
        log(s);
    }

    /** 诊断用：状态写进 app 私有目录，adb run-as 可读。 */
    private void log(String s) {
        try {
            java.io.File f = new java.io.File(getFilesDir(), "voice.log");
            if (f.length() > 200 * 1024) {
                f.delete();
            }
            java.io.FileWriter w = new java.io.FileWriter(f, true);
            w.write(System.currentTimeMillis() + " " + s + "\n");
            w.close();
        } catch (Throwable ignored) {
        }
    }

    private void goFullscreen() {
        View d = getWindow().getDecorView();
        d.setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            goFullscreen();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        paused = false;
    }

    @Override
    public void onBackPressed() {
        if (game != null && game.handleBack()) {
            return;   // 游戏内先退回首页，不退出
        }
        // 首页再按返回：说「再见」，说完就退出。
        // 以前这里只是播语音、要连按两次才真的退出，结果语音在后台接着放，
        // 看着像「已经退出 app 了还在说话」。
        if (exiting) {
            stopVoice();
            finish();
            return;
        }
        exiting = true;
        int ms = say("exit");
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                finish();
            }
        }, Math.max(600, ms));
    }

    @Override
    protected void onStop() {
        // 按 Home、切到别的应用时也立刻停，别让声音跟到桌面上去
        paused = true;
        stopVoice();
        super.onStop();
    }

    @Override
    protected void onPause() {
        paused = true;          // 先关闸：之后任何 say 都会被直接拒绝
        stopVoice();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        paused = true;
        stopVoice();
        super.onDestroy();
    }
}

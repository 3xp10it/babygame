package com.wb.babygame;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 宝宝乐园的主视图。所有画面都是 Canvas 现画的，不依赖任何图片素材。
 *
 * 八种玩法：
 *   M_ANIMAL  认一认：一轮 10 题混合听名字找图 / 认形状 / 听叫声 / 看表情
 *   M_COLOR   找指定颜色（练颜色认知）
 *   M_COUNT   找对应数量的苹果（练数量匹配）
 *   M_DIGIT   听数字找数字 1~10（练数字认读）
 *   M_COMPARE 比一比：大/小、高/低、胖/瘦、多/少、长/短、粗/细
 *   M_PUZZLE  拼图：把打散的图片碎片拖回原位（2x2 起步，连对两次升 3x3）
 *   M_MEMORY  翻翻牌：两两配对找一样的图（6/8/12 张）
 *   M_SORT    分一分：把小动物拖进对应的家（2/3 类）
 *
 * 设计原则（针对 2-5 岁）：
 *   - 答错不惩罚，只是抖一下 + "再试一次"，绝不扣分、不结束
 *   - 其他玩法选项从 2 个起步，连对 2 个后升到 3 个；认一认按固定曲线走，
 *     一轮 10 题：2/2/3/3/4/4/6/6/9/9 个选项，干扰项优先从同类里挑
 *   - 所有可点区域都不小于 120dp
 *   - 每个动作都有即时反馈：缩放弹跳 + 彩纸 + 语音
 *   - 拼图必须把碎片拖到它自己那个格子上（重叠超过 35% 才吸附），
 *     随手丢进底板不算数；底板下垫一张半透明原图当提示
 */
public class GameView extends View {

    public interface Host {
        /** 播放 assets 里预合成的 <key>.mp3，返回时长（毫秒）。 */
        int say(String key);

        /** 诊断日志，写到 app 私有目录 voice.log。 */
        void dbg(String s);
    }

    private static final int HOME = 0;
    private static final int PLAY = 1;
    private static final int PARTY = 2;

    private static final int M_ANIMAL = 0;
    private static final int M_COLOR = 1;
    private static final int M_COUNT = 2;
    private static final int M_DIGIT = 3;
    private static final int M_COMPARE = 4;
    private static final int M_PUZZLE = 5;
    private static final int M_MEMORY = 6;    // 翻翻牌：两两配对找一样
    private static final int M_SORT = 7;      // 分一分：把小动物送进对应的家

    /** 认一认的四种题型 */
    private static final int QT_NAME = 0;     // 听名字找图（原来的玩法）
    private static final int QT_SHAPE = 1;    // 认形状
    private static final int QT_SOUND = 2;    // 听叫声猜动物
    private static final int QT_FACE = 3;     // 看表情

    /** 一轮 10 题的题型轮换：每种都出现，选项数仍是 2/2/3/3/4/4/6/6/9/9 */
    private static final int[] ANIMAL_QSEQ = {
            QT_NAME, QT_FACE,
            QT_SHAPE, QT_SOUND,
            QT_NAME, QT_FACE,
            QT_SHAPE, QT_SOUND,
            QT_NAME, QT_SOUND,
    };

    /** 8 种基本形状，Canvas 现画 */
    private static final String[] SHAPE_NAMES = {
            "圆形", "三角形", "正方形", "长方形", "椭圆形", "星形", "心形", "菱形"
    };

    /** 8 种情绪表情，Canvas 现画 */
    private static final String[] FACE_NAMES = {
            "开心", "生气", "难过", "惊讶", "害怕", "困了", "得意", "害羞"
    };

    /** 有明确叫声的动物在 ANIMALS 里的下标；顺序和 gen_voice.py 的 SOUND_IDX 一致 */
    private static final int[] SOUND_IDX = {
            0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 15, 18, 19, 23, 24, 27, 28, 29, 37, 38, 39
    };

    /** 分类题的组名，和 ANIMAL_GROUPS 一一对应 */
    private static final String[] GROUP_NAMES = {
            "家里的", "大野兽", "鸟和飞虫", "爬的小虫", "水里游的",
            "职业", "车和工具", "吃的", "天气"
    };

    /** {emoji, 中文名, 叫声} */
    private static final String[][] ANIMALS = {
            {"🐕", "小狗", "汪汪"},
            {"@cat", "小猫", "喵喵"},
            {"🐓", "小鸡", "叽叽"},
            {"🦆", "小鸭", "嘎嘎"},
            {"🐄", "奶牛", "产奶"},
            {"🐑", "小羊", "咩咩"},
            {"🐖", "小猪", "哼哼"},
            {"🐸", "青蛙", "呱呱"},
            {"🐘", "大象", "嗷"},
            {"🦁", "狮子", "吼吼"},
            {"🐯", "老虎", "嗷呜"},
            {"🐒", "猴子", "吱吱"},
            {"🐰", "兔子", "蹦蹦"},
            {"🐼", "熊猫", "嗯嗯"},
            {"🐟", "小鱼", "噗噜"},
            {"🐦", "小鸟", "啾啾"},
            {"🐢", "乌龟", "慢慢爬"},
            {"🦋", "蝴蝶", "飞呀飞"},
            {"🐍", "蛇", "嘶嘶的声音"},
            {"🐝", "蜜蜂", "嗡嗡"},
            {"🕷️", "蜘蛛", "爬呀爬"},
            {"🦂", "蝎子", "咔咔"},
            {"🐊", "鳄鱼", "嗷呜"},
            {"🐻", "熊", "嗷嗷"},
            {"🦀", "螃蟹", "咔咔"},
            {"@moth", "飞蛾", "飞呀飞"},
            {"🐛", "毛毛虫", "沙沙"},
            {"🐴", "马", "跑得快"},
            {"🕊️", "鸽子", "咕咕"},
            {"🦚", "孔雀", "咯咯"},
            {"🐿️", "松鼠", "吱吱"},
            {"🦔", "刺猬", "咔咔"},
            {"🦊", "狐狸", "呜呜"},
            {"🦒", "长颈鹿", "嗯嗯"},
            {"🦓", "斑马", "黑白条纹"},
            {"🐌", "蜗牛", "爬呀爬"},
            {"🐜", "蚂蚁", "爬呀爬"},
            {"🐬", "海豚", "吱吱"},
            {"🐳", "鲸鱼", "呜呜"},
            {"🦉", "猫头鹰", "咕咕"},
            {"👮", "警察", "指挥交通"},
            {"@firefighter", "消防员", "灭火"},
            {"@doctor", "医生", "看病"},
            {"@courier", "快递员", "送快递"},
            {"💇", "理发师", "剪头发"},
            {"@baker", "面包师", "做面包"},
            {"👩‍🏫", "老师", "讲课"},
            {"🚗", "汽车", "滴滴"},
            {"✈️", "飞机", "嗡嗡"},
            {"@excavator", "挖掘机", "挖土"},
            {"🔨", "锤子", "敲敲"},
            {"@egg", "鸡蛋", "圆圆"},
            {"🥛", "牛奶", "白白"},
            {"@fan", "电风扇", "呼呼"},
            {"🖱️", "鼠标", "点点"},
            {"📱", "手机", "叮铃"},
            {"🍎", "苹果", "脆脆"},
            {"🍌", "香蕉", "弯弯"},
            {"🍇", "葡萄", "酸酸甜甜"},
            {"🍉", "西瓜", "甜甜"},
            {"🍓", "草莓", "红红"},
            {"🥕", "胡萝卜", "脆脆"},
            {"🍅", "西红柿", "酸酸"},
            {"🥬", "白菜", "绿绿"},
            {"🌽", "玉米", "甜甜"},
            {"🌬️", "刮风", "呼呼"},
            {"🌧️", "下雨", "哗啦啦"},
            {"⛈️", "打雷", "轰隆隆"},
    };

    /**
     * 认一认的同类分组（存的是 ANIMALS 的下标）。难度上去以后干扰项只从同一组里挑，
     * 孩子得真听清名字、看清样子，而不是靠「一个是动物一个是水果」蒙对。
     */
    private static final int[][] ANIMAL_GROUPS = {
            {0, 1, 2, 3, 4, 5, 6, 12, 27},                                // 家里养的
            {8, 9, 10, 11, 13, 23, 30, 31, 32, 33, 34},                   // 大野兽（含松鼠、刺猬）
            {15, 17, 19, 25, 28, 29, 39},                                 // 小鸟、飞虫
            {7, 16, 18, 20, 21, 26, 35, 36},                              // 爬的、小虫
            {14, 24, 37, 38},                                             // 水里游的
            {40, 41, 42, 43, 44, 45, 46},                                 // 职业
            {47, 48, 49, 50, 53, 54, 55},                                 // 车、工具、家电
            {51, 52, 56, 57, 58, 59, 60, 61, 62, 63, 64},                 // 吃的
            {65, 66, 67},                                                 // 天气
    };

    /** 每个词属于哪一组，-1 = 没归组（抽干扰项时退回全库）。 */
    private static final int[] ANIMAL_GROUP_OF = new int[ANIMALS.length];

    static {
        java.util.Arrays.fill(ANIMAL_GROUP_OF, -1);
        for (int g = 0; g < ANIMAL_GROUPS.length; g++) {
            for (int k : ANIMAL_GROUPS[g]) {
                if (k >= 0 && k < ANIMAL_GROUP_OF.length) ANIMAL_GROUP_OF[k] = g;
            }
        }
    }

    /**
     * 认一认一轮的难度曲线：每档出 2 题，选项数依次 2/3/4/6/9，一轮正好 10 题。
     * 第 1~2 题 2 选一，第 3~4 题 3 选一，第 5~6 题 4 选一，
     * 第 7~8 题 6 选一，第 9~10 题 9 选一，第 11 题回到 2 选一。
     */
    private static final int[] ANIMAL_OPTS = {2, 3, 4, 6, 9};
    private static final int ANIMAL_PER_LEVEL = 2;      // 每档出几题
    private static final int ANIMAL_ROUND = ANIMAL_OPTS.length * ANIMAL_PER_LEVEL;  // 一轮 10 题

    private static final int[] COLORS = {
            0xFFE53935, 0xFFFDD835, 0xFF1E88E5,
            0xFF43A047, 0xFF8E24AA, 0xFFFB8C00,
            0xFF212121, 0xFFFFFFFF,
    };
    private static final String[] COLOR_NAMES = {
            "红色", "黄色", "蓝色", "绿色", "紫色", "橙色", "黑色", "白色",
    };
    private static final int[] CONFETTI = {
            0xFFEF5350, 0xFFFFCA28, 0xFF42A5F5, 0xFF66BB6A, 0xFFAB47BC, 0xFFFF7043,
    };

    /** 数一数的物体：苹果 / 鸡蛋 / 面包 / 棒棒糖 / 三角形；鸡蛋/面包/三角形用专门绘制图案 */
    private static final String[] COUNT_EMOJI = {
            "\uD83C\uDF4E", "@egg", "@bread", "\uD83C\uDF6D", "@triangle",
    };
    private static final String[] COUNT_NAMES = {"苹果", "鸡蛋", "面包", "棒棒糖", "三角形"};
    private static final String[] COUNT_UNITS = {"个", "个", "个", "个", "个"};
    private static final String[] COUNT_KEYS  = {"n", "e", "b", "l", "s"};  // 语音文件名前缀
    private static final int COUNT_ITEM_N = COUNT_NAMES.length;

    /** 认数字答对时展示的比喻物名字，和 gen_voice.py 的 NUMBER_SHAPES 一致 */
    private static final String[] NUMBER_SHAPES = {
            "1像铅笔细又长", "2像鸭子水上漂", "3像耳朵听声音",
            "4像小旗迎风飘", "5像秤钩称东西", "6像哨子吹一吹",
            "7像镰刀割青草", "8像葫芦圆滚滚", "9像勺子舀汤喝",
            "10像筷子加鸡蛋",
    };

    /** 认颜色答对时展示的实物名字，和 gen_voice.py 的 COLOR_THINGS 一致 */
    private static final String[] COLOR_THINGS = {
            "苹果是红色的", "香蕉是黄色的", "天空是蓝色的",
            "树叶是绿色的", "葡萄是紫色的", "橙子是橙色的",
            "小蚂蚁是黑色的", "云朵是白色的",
    };

    /** 比一比的 12 道题；下标和 assets 里的 p{i}q / p{i}c 一一对应 */
    private static final String[] COMPARE_PROMPTS = {
            "找一找，哪个是大的？", "找一找，哪个是小的？",
            "找一找，哪个是高的？", "找一找，哪个是低的？",
            "找一找，哪个是胖的？", "找一找，哪个是瘦的？",
            "找一找，哪边多？",   "找一找，哪边少？",
            "找一找，哪个是长的？", "找一找，哪个是短的？",
            "找一找，哪个是粗的？", "找一找，哪个是细的？",
    };

    private static final int MAX_CARDS = 12;    // 认一认最多 9 个选项，翻翻牌最多 12 张
    private static final int HOME_CARDS = 8;

    /**
     * 拼图用的图片：ANIMALS 的下标，只挑「单个 emoji、轮廓大、3 岁宝宝一眼认得」的。
     * 带 @ 标记的那几个是代码里手绘的，拼图这里不用。
     */
    private static final int[] PUZZLE_PICS = {
            0, 2, 3, 7, 8, 9, 10, 12, 13, 14, 16, 17, 23, 24, 27,   // 动物
            47, 48,                                                  // 汽车、飞机
            56, 57, 58, 59, 60, 61, 62, 64,                          // 水果蔬菜
    };

    private static class Opt {
        // 0 = emoji, 1 = 色块, 2 = 数一数, 3 = 数字, 4 = 比一比, 5 = 形状, 6 = 表情
        int kind;
        int key;           // 动物/颜色在表里的下标，用于拼音频名
        String emoji = "";
        String name = "";
        String sound = "";
        int color;
        int count;
        int item;          // 数一数的物体：0=苹果 1=鸡蛋
        float pop;         // 1 -> 0 的弹跳
        float shake;       // 抖动剩余毫秒
    }

    private static class Part {
        float x, y, vx, vy, size, rot, vrot, life;
        int color;
    }

    /** 拼图的一块碎片。idx 决定它取原图的哪个格子，位置用中心点 + 边长描述。 */
    private static class Piece {
        int idx;
        float x, y;        // 当前中心
        float tx, ty;      // 目标中心（托盘位 / 格子中心）
        float s, ts;       // 当前边长 / 目标边长
        boolean placed;
        float offX, offY;  // 按下时手指与中心的偏移
    }

    private final Host host;
    private final Random rnd = new Random();
    private final List<Opt> opts = new ArrayList<Opt>();
    private final List<Part> parts = new ArrayList<Part>();
    private final RectF[] cards = new RectF[MAX_CARDS];
    private final RectF homeBtn = new RectF();

    private int screen = HOME;
    private int mode = M_ANIMAL;
    private int correctIdx = -1;
    private String prompt = "";
    private String promptKey = "";
    private int streak = 0;
    private int totalRight = 0;
    private int animalStep = 0;       // 本轮第几题（0~9），决定这一题出几个选项
    private boolean partyPending = false;

    private long lastFrame = 0L;
    private long nextRoundAt = 0L;
    private long partyUntil = 0L;
    private long roundStartAt = 0L;
    private boolean reminded = false;   // 每道题只自动重播一次，之后安静等待点击

    private long downAt = 0L;
    private long lastSayAt = 0L;        // 上一次念题的时间，防止连点把同一句念个不停

    private int showShape = 0;          // 认数字答对后展示的比喻图，1~10；0=不展示
    private int lastTgt = -1;           // 上一题的目标，用于避免连续出同一题
    private int curTgt = -1;            // 本题目标（各分支共用，末尾同步到 lastTgt）
    private int curQuestionType = QT_NAME;   // 认一认本题的题型
    private String curSoundKey = "";         // 听叫声题当前该播哪条叫声
    private final RectF repeatBtn = new RectF();  // 题目右侧的「再听一遍」

    private final Map<String, Bitmap> imgCache = new HashMap<String, Bitmap>();

    // ---- 拼图状态 ----
    private final List<Piece> pzPieces = new ArrayList<Piece>();
    private final RectF pzBoard = new RectF();
    private final Rect pzSrc = new Rect();
    private final RectF pzDst = new RectF();
    private final Paint pzPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pzLine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int pzN = 2;          // 每边几块：2 或 3
    private int pzPic = 0;        // 图片对应的 ANIMALS 下标
    private Bitmap pzBmp;
    private Piece pzDrag;
    private int pzPointerId = -1;   // 正在拖碎片的那根手指（多指触屏时只认它）
    private int pzPlaced = 0;
    private float pzCell = 0f;    // 格子在底板上的边长
    private float pzTrayS = 0f;   // 碎片在托盘里的大小
    private float pzTitleY = 0f;

    // ---- 翻翻牌状态 ----
    private int[] memIds = new int[MAX_CARDS];       // 每张牌底下的动物下标
    private boolean[] memFlipped = new boolean[MAX_CARDS];
    private boolean[] memMatched = new boolean[MAX_CARDS];
    private float[] memPop = new float[MAX_CARDS];
    private int memCount = 6;                         // 6 / 8 / 12 张
    private int memFirst = -1;                        // 已经翻开、等配对的第一张
    private int memMatches = 0;
    private boolean memBusy = false;                  // 两张不一样，等翻回去
    private long memBackAt = 0L;

    // ---- 分一分状态 ----
    private int[] sortBins = new int[3];              // 三个筐对应的 ANIMAL_GROUPS 下标
    private int sortBinCount = 2;                     // 2 或 3 个筐
    private int[] sortItems = new int[9];             // 待分类的动物下标
    private int sortTotal = 0;
    private int sortIdx = 0;                          // 当前这是第几张
    private int sortAnimal = -1;                      // 手上这张是什么
    private float sortX = 0f, sortY = 0f;             // 手上的卡片中心
    private final RectF[] sortBinRects = new RectF[3];
    private final RectF sortCard = new RectF();
    private int sortPointerId = -1;
    private boolean sortHeld = false;
    private float sortOffX = 0f, sortOffY = 0f;
    private float sortPop = 0f;

    /** 从 assets 加载图片（缓存），加载失败返回 null。 */
    private Bitmap img(String name) {
        Bitmap b = imgCache.get(name);
        if (b != null) return b;
        try {
            InputStream is = getContext().getAssets().open(name + ".png");
            b = BitmapFactory.decodeStream(is);
            is.close();
            if (b != null) imgCache.put(name, b);
        } catch (Throwable t) {
            b = null;
        }
        return b;
    }

    /** 在指定矩形居中画图片（保持比例）。 */
    private void drawImg(Canvas c, String name, float cx, float cy, float boxW, float boxH) {
        Bitmap b = img(name);
        if (b == null) return;
        float scale = Math.min(boxW / b.getWidth(), boxH / b.getHeight());
        float w = b.getWidth() * scale;
        float h = b.getHeight() * scale;
        c.drawBitmap(b, cx - w / 2f, cy - h / 2f, null);
    }

    private final Paint pBg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pShadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pHint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pLine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF pArcRect = new RectF();

    public GameView(Context ctx, Host host) {
        super(ctx);
        this.host = host;
        for (int i = 0; i < MAX_CARDS; i++) {
            cards[i] = new RectF();
        }
        for (int i = 0; i < sortBinRects.length; i++) {
            sortBinRects[i] = new RectF();
        }
        pText.setTypeface(Typeface.DEFAULT_BOLD);
        pText.setTextAlign(Paint.Align.CENTER);
        pText.setColor(0xFF000000);
        pHint.setTextAlign(Paint.Align.CENTER);
        pHint.setColor(0x66000000);
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    // ---------------------------------------------------------------- 状态切换

    public boolean handleBack() {
        if (screen != HOME) {
            goHome();
            return true;
        }
        return false;
    }

    private void goHome() {
        screen = HOME;
        opts.clear();
        parts.clear();
        correctIdx = -1;
        nextRoundAt = 0L;
        partyPending = false;
        showShape = 0;
        pzDrag = null;
        pzPieces.clear();
        invalidate();
    }

    private void startMode(int m) {
        mode = m;
        streak = 0;
        animalStep = 0;      // 每次进来都从「2 选一」重新走一遍曲线
        totalRight = 0;
        parts.clear();
        lastTgt = -1;
        lastSayAt = 0L;
        nextRound();
    }

    /** 从候选里挑目标，尽量不和上一题相同（避免连出同一题）。 */
    private int pickTarget(List<Integer> pool, int fallbackTotal) {
        if (pool == null || pool.isEmpty()) {
            for (int i = 0; i < 20; i++) {
                int v = rnd.nextInt(fallbackTotal);
                if (v != lastTgt) return v;
            }
            return rnd.nextInt(fallbackTotal);
        }
        List<Integer> others = new ArrayList<Integer>();
        for (Integer v : pool) {
            if (v != lastTgt) others.add(v);
        }
        List<Integer> use = others.isEmpty() ? pool : others;
        return use.get(rnd.nextInt(use.size()));
    }

    private void nextRound() {
        if (mode == M_PUZZLE) {
            startPuzzle();       // 拼图没有选项，单独走一套流程
            return;
        }
        if (mode == M_MEMORY) {
            startMemory();
            return;
        }
        if (mode == M_SORT) {
            startSort();
            return;
        }
        screen = PLAY;
        opts.clear();
        correctIdx = -1;
        nextRoundAt = 0L;
        roundStartAt = System.currentTimeMillis();
        reminded = false;
        showShape = 0;

        int n = streak < 2 ? 2 : 3;   // 其他玩法：连对两个后从二选一升到三选一

        repeatBtn.set(0f, 0f, 0f, 0f);
        if (mode == M_ANIMAL) {
            // 认一认按固定曲线走：一轮 10 题，选项 2/2/3/3/4/4/6/6/9/9；
            // 题型按 ANIMAL_QSEQ 轮换，四种题型都能玩到
            int level = Math.min(ANIMAL_OPTS.length - 1, animalStep / ANIMAL_PER_LEVEL);
            int cnt = ANIMAL_OPTS[level];
            int qtype = ANIMAL_QSEQ[animalStep];
            curQuestionType = qtype;
            curSoundKey = "";

            if (qtype == QT_NAME) {
                int tgt = pickTarget(null, ANIMALS.length);
                curTgt = tgt;
                List<Integer> idx = animalOptions(tgt, cnt);
                for (int k : idx) {
                    Opt o = new Opt();
                    o.kind = 0;
                    o.key = k;
                    o.emoji = ANIMALS[k][0];
                    o.name = ANIMALS[k][1];
                    o.sound = ANIMALS[k][2];
                    opts.add(o);
                    if (k == tgt) correctIdx = opts.size() - 1;
                }
                prompt = "找一找，哪个是" + ANIMALS[tgt][1] + "？";
                promptKey = "a" + tgt + "q";
            } else if (qtype == QT_SHAPE) {
                int tgt = rnd.nextInt(SHAPE_NAMES.length);
                curTgt = 1000 + tgt;
                List<Integer> idx = pickWithTarget(SHAPE_NAMES.length, tgt, cnt);
                for (int k : idx) {
                    Opt o = new Opt();
                    o.kind = 5;
                    o.key = k;
                    o.name = SHAPE_NAMES[k];
                    opts.add(o);
                    if (k == tgt) correctIdx = opts.size() - 1;
                }
                prompt = "找一找，" + SHAPE_NAMES[tgt] + "在哪里？";
                promptKey = "g" + tgt + "q";
            } else if (qtype == QT_FACE) {
                int tgt = rnd.nextInt(FACE_NAMES.length);
                curTgt = 2000 + tgt;
                List<Integer> idx = pickWithTarget(FACE_NAMES.length, tgt, cnt);
                for (int k : idx) {
                    Opt o = new Opt();
                    o.kind = 6;
                    o.key = k;
                    o.name = FACE_NAMES[k];
                    opts.add(o);
                    if (k == tgt) correctIdx = opts.size() - 1;
                }
                prompt = "找一找，哪个小朋友" + FACE_NAMES[tgt] + "？";
                promptKey = "f" + tgt + "q";
            } else {
                // 听叫声猜动物：屏幕不写字，语音念「听一听，是谁在叫？汪汪」；
                // 选项仍是动物图，干扰项照旧从同类里挑
                int tgt = rnd.nextInt(SOUND_IDX.length);
                int animal = SOUND_IDX[tgt];
                curTgt = 3000 + tgt;
                List<Integer> idx = animalOptions(animal, cnt);
                for (int k : idx) {
                    Opt o = new Opt();
                    o.kind = 0;
                    o.key = k;
                    o.emoji = ANIMALS[k][0];
                    o.name = ANIMALS[k][1];
                    o.sound = ANIMALS[k][2];
                    opts.add(o);
                    if (k == animal) correctIdx = opts.size() - 1;
                }
                prompt = "听一听，是谁在叫？";
                // 前缀用 v，不能和「数一数」里三角形用的 s 撞名
                promptKey = "v" + tgt + "q";      // 首次：提示 + 叫声
                curSoundKey = "v" + tgt + "f";    // 再听一遍：只放叫声
            }
            animalStep = (animalStep + 1) % ANIMAL_ROUND;   // 出完第 10 题回到 2 选一
        } else if (mode == M_COLOR) {
            List<Integer> idx = pickDistinct(COLORS.length, n);
            int tgt = pickTarget(idx, COLORS.length);
            curTgt = tgt;
            for (int k : idx) {
                Opt o = new Opt();
                o.kind = 1;
                o.key = k;
                o.color = COLORS[k];
                o.name = COLOR_NAMES[k];
                opts.add(o);
                if (k == tgt) correctIdx = opts.size() - 1;
            }
            prompt = "找一找，" + COLOR_NAMES[tgt] + "在哪里？";
            promptKey = "c" + tgt + "q";
        } else if (mode == M_COUNT) {
            // 数一数：苹果/鸡蛋/面包/棒棒糖/三角形 五种物体混合出现
            // 二选一（刚入门）数量 1~10；三选一难度高，数量限制在 1~5。
            int maxCount = (n == 2) ? 10 : 5;
            int tgt = 1 + rnd.nextInt(maxCount);
            int tgtItem = rnd.nextInt(COUNT_ITEM_N);
            if (n < 3) {
                int guard = 0;
                while (tgt * COUNT_ITEM_N + tgtItem == lastTgt && guard++ < 30) {
                    tgt = 1 + rnd.nextInt(maxCount);
                    tgtItem = rnd.nextInt(COUNT_ITEM_N);
                }
            }
            curTgt = tgt * COUNT_ITEM_N + tgtItem;

            // 用 (数量*5+物体) 作为唯一键生成各不相同的选项
            // 干扰项按教学目的设计：
            //   A = 数量对、物体错（从其余物体里随机选，练认物体）
            //   B = 物体对、数量错（练数数，数量同样不超过 maxCount）
            // 三选一时两个干扰项都用，孩子必须同时判断物体和数量
            int otherCount = tgt + (rnd.nextBoolean() ? 1 : -1);
            if (otherCount < 1) otherCount = 2;
            if (otherCount > maxCount) otherCount = maxCount - 1;
            int otherItem = rnd.nextInt(COUNT_ITEM_N - 1);
            if (otherItem >= tgtItem) otherItem++;       // 其余 4 种里随机一个
            int wrongItem = tgt * COUNT_ITEM_N + otherItem;       // A
            int wrongCount = otherCount * COUNT_ITEM_N + tgtItem; // B
            List<Integer> pairs = new ArrayList<Integer>();
            pairs.add(tgt * COUNT_ITEM_N + tgtItem);              // 正确答案
            if (n == 2) {
                pairs.add(wrongItem);                    // 二选一：认物体
            } else {
                pairs.add(wrongItem);
                pairs.add(wrongCount);                   // 三选一：再加一个练数数的
            }
            Collections.shuffle(pairs, rnd);
            for (Integer pv : pairs) {
                Opt o = new Opt();
                o.kind = 2;
                o.count = pv / COUNT_ITEM_N;
                o.item = pv % COUNT_ITEM_N;
                o.name = o.count + COUNT_UNITS[o.item] + COUNT_NAMES[o.item];
                opts.add(o);
                if (o.count == tgt && o.item == tgtItem) correctIdx = opts.size() - 1;
            }
            prompt = "找一找，哪边有" + tgt + COUNT_UNITS[tgtItem] + COUNT_NAMES[tgtItem] + "？";
            promptKey = COUNT_KEYS[tgtItem] + tgt + "q";
        } else if (mode == M_DIGIT) {
            // 认数字 1~10：从 10 个数字里抽 n 个，其中一个是答案
            List<Integer> nums = pickDistinct(10, n);
            int tgt = pickTarget(nums, 10);
            curTgt = tgt;
            for (int k : nums) {
                Opt o = new Opt();
                o.kind = 3;              // 画大数字
                o.count = k + 1;         // k 是 0 基，数字从 1 开始
                o.name = String.valueOf(k + 1);
                opts.add(o);
                if (k == tgt) correctIdx = opts.size() - 1;
            }
            prompt = "找一找，哪个是数字" + (tgt + 1) + "？";
            promptKey = "d" + (tgt + 1) + "q";
        } else if (mode == M_COMPARE) {
            // 比一比：永远是二选一，一题问一个形容词；另一个选项就是相反属性
            int q = pickTarget(null, COMPARE_PROMPTS.length);
            curTgt = q;
            int answerSide = q % 2;       // 0 = 每组的第一个词，1 = 第二个词
            List<Integer> sides = new ArrayList<Integer>();
            sides.add(answerSide);
            sides.add(1 - answerSide);
            Collections.shuffle(sides, rnd);
            for (Integer side : sides) {
                Opt o = new Opt();
                o.kind = 4;
                o.key = q;                // 题目下标，绘图时 q/2 决定对比组
                o.count = side;           // 0 = 左属性，1 = 右属性
                opts.add(o);
                if (side == answerSide) correctIdx = opts.size() - 1;
            }
            prompt = COMPARE_PROMPTS[q];
            promptKey = "p" + q + "q";
        }

        lastTgt = curTgt;
        invalidate();
        lastSayAt = System.currentTimeMillis();
        host.say(promptKey);
    }

    private List<Integer> pickDistinct(int total, int n) {
        List<Integer> all = new ArrayList<Integer>();
        for (int i = 0; i < total; i++) {
            all.add(i);
        }
        Collections.shuffle(all, rnd);
        return new ArrayList<Integer>(all.subList(0, Math.min(n, total)));
    }

    /** 从 total 个候选里凑 n 个不同的选项，保证 tgt 一定在里面。 */
    private List<Integer> pickWithTarget(int total, int tgt, int n) {
        List<Integer> chosen = new ArrayList<Integer>();
        chosen.add(tgt);
        List<Integer> rest = new ArrayList<Integer>();
        for (int k = 0; k < total; k++) {
            if (k != tgt) rest.add(k);
        }
        Collections.shuffle(rest, rnd);
        for (int k : rest) {
            if (chosen.size() >= n) break;
            chosen.add(k);
        }
        Collections.shuffle(chosen, rnd);
        return chosen;
    }

    /**
     * 认一认：以 tgt 为答案，凑够 n 个选项。
     * 干扰项先在同一组里挑（小狗配小猫、苹果配香蕉），组里不够再跨组补齐，最后打乱位置。
     */
    private List<Integer> animalOptions(int tgt, int n) {
        List<Integer> chosen = new ArrayList<Integer>();
        chosen.add(tgt);
        int g = (tgt >= 0 && tgt < ANIMAL_GROUP_OF.length) ? ANIMAL_GROUP_OF[tgt] : -1;
        if (g >= 0) {
            List<Integer> same = new ArrayList<Integer>();
            for (int k : ANIMAL_GROUPS[g]) {
                if (k != tgt && k >= 0 && k < ANIMALS.length) same.add(k);
            }
            Collections.shuffle(same, rnd);
            for (int k : same) {
                if (chosen.size() >= n) break;
                chosen.add(k);
            }
        }
        if (chosen.size() < n) {
            List<Integer> rest = new ArrayList<Integer>();
            for (int k = 0; k < ANIMALS.length; k++) {
                if (!chosen.contains(k)) rest.add(k);
            }
            Collections.shuffle(rest, rnd);
            for (int k : rest) {
                if (chosen.size() >= n) break;
                chosen.add(k);
            }
        }
        Collections.shuffle(chosen, rnd);
        return chosen;
    }

    // ---------------------------------------------------------------- 交互

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        float x = e.getX();
        float y = e.getY();

        // 拼图是拖拽操作，必须比下面「只认 ACTION_DOWN」的逻辑先接管，
        // 否则手指一移动事件就被丢掉，碎片跟不动。
        //
        // 多指触屏：只认「按下去抓住碎片的那根手指」（pzPointerId），
        // 其它手指按下/抬起/滑动一概不管。关键在 ACTION_POINTER_UP ——
        // 拖拽的手指先抬起、别的手指还按着时，系统发的是 POINTER_UP 而不是 UP，
        // 以前这里不处理，pzUp() 永远不触发，碎片就停在目标格上却不吸附。
        if (mode == M_PUZZLE && screen == PLAY) {
            int ai = e.getActionIndex();
            if (action == MotionEvent.ACTION_DOWN) {
                downAt = System.currentTimeMillis();
                pzPointerId = e.getPointerId(ai);
                if (homeBtn.contains(e.getX(ai), e.getY(ai))) {
                    goHome();
                    return true;
                }
                pzDown(e.getX(ai), e.getY(ai));
                return true;
            }
            if (action == MotionEvent.ACTION_POINTER_DOWN) {
                // 多按了一根手指：手上没碎片时允许这根手指去抓，
                // 这样「一只手先搭在屏幕上、另一只手再来拖」也能玩。
                if (pzDrag == null) {
                    pzPointerId = e.getPointerId(ai);
                    pzDown(e.getX(ai), e.getY(ai));
                }
                return true;
            }
            if (action == MotionEvent.ACTION_MOVE) {
                int i = pzPointerId >= 0 ? e.findPointerIndex(pzPointerId) : -1;
                if (i >= 0) {
                    pzMove(e.getX(i), e.getY(i));
                }
                return true;
            }
            if (action == MotionEvent.ACTION_POINTER_UP) {
                if (e.getPointerId(ai) == pzPointerId) {
                    // 拖碎片的手指抬起了：就算还有别的手指按着屏幕也要结算吸附
                    pzMove(e.getX(ai), e.getY(ai));
                    pzUp();
                    pzPointerId = -1;
                    downAt = 0L;
                }
                return true;
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                downAt = 0L;
                pzUp();
                pzPointerId = -1;
                return true;
            }
            return true;
        }

        if (mode == M_MEMORY && screen == PLAY) {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                downAt = 0L;
                return true;
            }
            if (action != MotionEvent.ACTION_DOWN) return true;
            downAt = System.currentTimeMillis();
            if (homeBtn.contains(x, y)) {
                goHome();
                return true;
            }
            if (nextRoundAt > 0L) return true;
            for (int i = memCount - 1; i >= 0; i--) {
                if (cards[i].contains(x, y)) {
                    memTap(i);
                    return true;
                }
            }
            return true;
        }

        if (mode == M_SORT && screen == PLAY) {
            int ai = e.getActionIndex();
            if (action == MotionEvent.ACTION_DOWN) {
                downAt = System.currentTimeMillis();
                sortPointerId = e.getPointerId(ai);
                if (homeBtn.contains(e.getX(ai), e.getY(ai))) {
                    goHome();
                    return true;
                }
                sortDown(e.getX(ai), e.getY(ai));
                return true;
            }
            if (action == MotionEvent.ACTION_POINTER_DOWN) {
                if (sortPointerId < 0) {
                    sortPointerId = e.getPointerId(ai);
                    sortDown(e.getX(ai), e.getY(ai));
                }
                return true;
            }
            if (action == MotionEvent.ACTION_MOVE) {
                int i = sortPointerId >= 0 ? e.findPointerIndex(sortPointerId) : -1;
                if (i >= 0) sortMove(e.getX(i), e.getY(i));
                return true;
            }
            if (action == MotionEvent.ACTION_POINTER_UP) {
                if (e.getPointerId(ai) == sortPointerId) {
                    sortUp(e.getX(ai), e.getY(ai));
                    sortPointerId = -1;
                    downAt = 0L;
                }
                return true;
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                downAt = 0L;
                sortUp(x, y);
                sortPointerId = -1;
                return true;
            }
            return true;
        }

        if (action == MotionEvent.ACTION_UP) {
            downAt = 0L;
            return true;
        }
        if (action != MotionEvent.ACTION_DOWN) {
            return true;
        }
        downAt = System.currentTimeMillis();

        if (screen == HOME) {
            for (int i = 0; i < HOME_CARDS; i++) {
                if (cards[i] != null && cards[i].contains(x, y)) {
                    startMode(i);
                    return true;
                }
            }
            return true;
        }

        if (screen == PARTY) {
            screen = PLAY;
            nextRound();
            return true;
        }

        if (homeBtn.contains(x, y)) {
            goHome();
            return true;
        }
        if (repeatBtn.width() > 0f && repeatBtn.contains(x, y)) {
            if (curSoundKey.length() > 0) host.say(curSoundKey);
            return true;
        }
        if (nextRoundAt > 0L) {
            return true;   // 庆祝动画期间不响应，防止连点跳过
        }
        for (int i = 0; i < opts.size(); i++) {
            if (cards[i].contains(x, y)) {
                onTap(i);
                return true;
            }
        }
        return true;
    }

    private void onTap(int i) {
        Opt o = opts.get(i);
        // 孩子每次点击都算"还在玩"，把 15 秒的自动重播往后推。
        // 以前不重置，题目念完 15 秒整点就会重播，正好盖掉刚播的"答错了"。
        roundStartAt = System.currentTimeMillis();
        reminded = false;

        if (i == correctIdx) {
            streak++;
            totalRight++;
            o.pop = 1f;
            burst(cards[i].centerX(), cards[i].centerY());

            String key;
            if (mode == M_ANIMAL) {
                if (curQuestionType == QT_SHAPE) {
                    key = "g" + o.key + "c";   // 答对了，圆形
                } else if (curQuestionType == QT_FACE) {
                    key = "f" + o.key + "c";   // 答对了，生气
                } else {
                    key = "a" + o.key + "c";   // 名字题和叫声题都复用动物答对语音
                }
            } else if (mode == M_COLOR) {
                key = "c" + o.key + "c";       // 答对了！香蕉是黄色的
                showShape = -(o.key + 1);      // 负数=颜色展示，绝对值=颜色下标+1
            } else if (mode == M_DIGIT) {
                key = "d" + o.count + "c";     // 答对了！3像耳朵听声音
                showShape = o.count;           // 播报期间展示「3像耳朵」的比喻图
            } else if (mode == M_COMPARE) {
                key = "p" + o.key + "c";       // 答对了！这个大，那个小
            } else {
                // 数一数的答对语音是 {前缀}{数量}dc（gen_voice.py 生成），
                // 以前这里少写了 d，面包/棒棒糖/三角形三种根本没有 {数量}c，一直静音跳题。
                key = COUNT_KEYS[o.item] + o.count + "dc";   // 答对了！N个苹果/鸡蛋/面包…
            }
            // 等这段「答对了！…」真正播完再出下一题，留 400ms 缓冲
            int ms = host.say(key);
            nextRoundAt = System.currentTimeMillis() + Math.max(2400L, ms + 400L);
            if (streak >= 10) {
                streak = 0;
                partyPending = true;
            }
        } else {
            o.shake = 420f;
            host.say("w" + rnd.nextInt(3));    // 答错了，再试一次 / 不对哦…
        }
        invalidate();
    }

    // ---------------------------------------------------------------- 绘制

    @Override
    protected void onDraw(Canvas c) {
        long t = System.currentTimeMillis();
        float dt = lastFrame == 0L ? 16f : Math.min(48f, t - lastFrame);
        lastFrame = t;

        step(t, dt);

        pBg.setShader(new LinearGradient(0, 0, 0, getHeight(),
                0xFFE1F5FE, 0xFFFFF9C4, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, getWidth(), getHeight(), pBg);
        pBg.setShader(null);

        if (screen == HOME) {
            drawHome(c);
        } else if (screen == PLAY) {
            drawPlay(c, t);
        } else {
            drawParty(c, t);
        }

        drawParts(c);

        boolean hot = !parts.isEmpty() || screen == PARTY || nextRoundAt > 0L;
        for (int i = 0; i < opts.size(); i++) {
            Opt o = opts.get(i);
            if (o.pop > 0f || o.shake > 0f) {
                hot = true;
            }
        }
        if (hot) {
            postInvalidateOnAnimation();      // 有动效时跑满帧
        } else {
            postInvalidateDelayed(40);        // 待机时 25fps 维持呼吸浮动
        }
    }

    private void step(long t, float dt) {
        for (int i = 0; i < opts.size(); i++) {
            Opt o = opts.get(i);
            if (o.pop > 0f) {
                o.pop = Math.max(0f, o.pop - dt / 280f);
            }
            if (o.shake > 0f) {
                o.shake = Math.max(0f, o.shake - dt);
            }
        }
        for (int i = parts.size() - 1; i >= 0; i--) {
            Part p = parts.get(i);
            p.x += p.vx * dt;
            p.y += p.vy * dt;
            p.vy += 0.0016f * dt;
            p.rot += p.vrot * dt;
            p.life -= dt;
            if (p.life <= 0f) {
                parts.remove(i);
            }
        }

        if (mode == M_PUZZLE && screen == PLAY) {
            // 碎片归位动画：位置和大小都朝目标缓动，拖拽中的那块不插手
            float k = Math.min(1f, dt / 110f);
            for (int i = 0; i < pzPieces.size(); i++) {
                Piece p = pzPieces.get(i);
                if (p != pzDrag) {
                    p.x += (p.tx - p.x) * k;
                    p.y += (p.ty - p.y) * k;
                }
                p.s += (p.ts - p.s) * k;   // 拖起来的碎片会长到格子大小
            }
        }

        if (mode == M_MEMORY && screen == PLAY) {
            for (int i = 0; i < memCount; i++) {
                if (memPop[i] > 0f) memPop[i] = Math.max(0f, memPop[i] - dt / 280f);
            }
            if (memBusy && t >= memBackAt) {
                memBusy = false;
                for (int i = 0; i < memCount; i++) {
                    if (memFlipped[i] && !memMatched[i]) memFlipped[i] = false;
                }
                invalidate();
            }
        }

        if (mode == M_SORT && screen == PLAY && sortPop > 0f) {
            sortPop = Math.max(0f, sortPop - dt / 280f);
        }

        if (nextRoundAt > 0L && t >= nextRoundAt) {
            nextRoundAt = 0L;
            if (partyPending) {
                partyPending = false;
                screen = PARTY;
                burst(getWidth() / 2f, getHeight() * 0.40f);
                int ms = host.say("party");
                partyUntil = t + Math.max(3200L, ms + 900L);
            } else {
                nextRound();
            }
        }
        if (screen == PARTY && t >= partyUntil) {
            // 答对满一轮后自动回主页，让宝宝自己决定要不要继续、玩哪个游戏
            goHome();
        }
        // 孩子走神时最多把题目再念一遍，之后不再重复打扰。
        if (screen == PLAY && nextRoundAt == 0L && !reminded
                && t - roundStartAt > 15000L) {
            reminded = true;
            host.say(promptKey);
        }
    }

    private void drawHome(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        float pad = dp(16);

        pText.setColor(0xFFEF6C00);
        pText.setTextSize(Math.min(w, h) * 0.085f);
        drawCenter(c, "宝宝乐园", w / 2f, h * 0.115f);

        String[] icons = {"👀", "🎨", "🍎", "🔢", "⚖️", "🧩", "🃏", "🧺"};
        String[] names = {"认一认", "认颜色", "数一数", "认数字",
                "比一比", "拼图", "翻翻牌", "分一分"};

        float top = h * 0.145f;
        float bottom = h * 0.92f;
        float gap = dp(12);
        float cw = (w - pad * 2 - gap) / 2f;
        float rowH = (bottom - top - gap * 3f) / 4f;

        for (int i = 0; i < HOME_CARDS; i++) {
            int col = i % 2;
            int row = i / 2;
            float l = pad + col * (cw + gap);
            float tp = top + row * (rowH + gap);
            cards[i].set(l, tp, l + cw, tp + rowH);
            drawHomeCard(c, cards[i], icons[i], names[i], Math.min(cw, rowH));
        }

        pHint.setTextSize(Math.min(w, h) * 0.030f);
        c.drawText("家长：点一张卡片开始 · 按返回键退出",
                w / 2f, h * 0.955f, pHint);
    }

    private void drawHomeCard(Canvas c, RectF card, String icon, String name, float unit) {
        drawCard(c, card, 0xFFFFFFFF);
        pText.setColor(0xFF000000);
        pText.setTextSize(unit * 0.40f);
        drawCenter(c, icon, card.centerX(), card.top + card.height() * 0.40f);
        pText.setColor(0xFF37474F);
        pText.setTextSize(unit * 0.16f);
        drawCenter(c, name, card.centerX(), card.bottom - card.height() * 0.15f);
    }

    private void drawPlay(Canvas c, long t) {
        int w = getWidth();
        int h = getHeight();
        float pad = dp(16);

        // 左上角回主页
        float bs = dp(46);
        homeBtn.set(pad, pad, pad + bs, pad + bs);
        pFill.setColor(0x33000000);
        c.drawCircle(homeBtn.centerX(), homeBtn.centerY(), bs / 2f, pFill);
        pText.setColor(0xFFFFFFFF);
        pText.setTextSize(bs * 0.46f);
        drawCenter(c, "\uD83C\uDFE0", homeBtn.centerX(), homeBtn.centerY());

        if (mode == M_PUZZLE) {
            drawPuzzle(c, t);
            return;
        }
        if (mode == M_MEMORY) {
            drawMemory(c);
            return;
        }
        if (mode == M_SORT) {
            drawSort(c);
            return;
        }

        // 题目
        float ty = Math.max(homeBtn.bottom + dp(10), h * 0.145f);
        pText.setColor(0xFF00695C);
        pText.setTextSize(Math.min(w, h) * 0.060f);
        float maxTw = w - pad * 2;
        float tw = pText.measureText(prompt);
        if (tw > maxTw) {
            // 短句题面更长，按实际宽度等比缩小，别顶到屏幕边上
            pText.setTextSize(pText.getTextSize() * maxTw / tw);
        }
        drawCenter(c, prompt, w / 2f, ty);

        // 听叫声题：题目右边一个「再听一遍」，孩子没听清可以自己点
        if (mode == M_ANIMAL && curQuestionType == QT_SOUND) {
            float rs = dp(62);
            repeatBtn.set(w - pad - rs, ty - rs / 2f, w - pad, ty + rs / 2f);
            pFill.setColor(0xFFE3F2FD);
            c.drawCircle(repeatBtn.centerX(), repeatBtn.centerY(), rs / 2f, pFill);
            pText.setColor(0xFF1565C0);
            pText.setTextSize(rs * 0.46f);
            drawCenter(c, "🔊", repeatBtn.centerX(), repeatBtn.centerY());
        }

        // 答对后播报期间用整屏卡片展示：数字→比喻图，颜色→实物图
        if (showShape != 0) {
            drawShapeReveal(c, ty + dp(18), h - dp(16));
            return;
        }

        int n = opts.size();
        if (n == 0) {
            return;
        }

        // 4 个选项排 2x2，5~6 个排 3 列，别出现「3 个一排 + 1 个孤零零」的排法
        int cols = n <= 3 ? n : (n == 4 ? 2 : 3);
        int rows = (n + cols - 1) / cols;
        float top = ty + dp(20);
        float bottom = h - dp(16);
        float gap = dp(14);
        float availW = w - pad * 2;
        float cw = (availW - gap * (cols - 1)) / cols;
        float availH = bottom - top;
        float ch = (availH - gap * (rows - 1)) / rows;
        if (ch > cw * 1.42f) {
            ch = cw * 1.42f;
        }
        float totalW = cw * cols + gap * (cols - 1);
        float totalH = ch * rows + gap * (rows - 1);
        float left0 = (w - totalW) / 2f;
        float top0 = top + (availH - totalH) / 2f;

        for (int i = 0; i < n; i++) {
            int col = i % cols;
            int row = i / cols;
            float l = left0 + col * (cw + gap);
            float tp = top0 + row * (ch + gap);
            cards[i].set(l, tp, l + cw, tp + ch);
        }

        for (int i = 0; i < n; i++) {
            Opt o = opts.get(i);
            RectF r = cards[i];

            // 轻微的呼吸浮动，让画面活着
            float bob = (float) Math.sin(t / 620.0 + i * 1.1) * dp(2.5f);
            float sc = 1f + o.pop * 0.13f;
            float shx = 0f;
            if (o.shake > 0f) {
                shx = (float) Math.sin(o.shake / 22.0) * dp(7) * (o.shake / 420f);
            }

            c.save();
            c.translate(r.centerX() + shx, r.centerY() + bob);
            c.scale(sc, sc);
            c.translate(-r.centerX(), -r.centerY());
            drawCard(c, r, 0xFFFFFFFF);
            drawOption(c, o, r);
            c.restore();
        }
    }

    private void drawOption(Canvas c, Opt o, RectF r) {
        float cx = r.centerX();
        float cy = r.centerY();

        if ("@moth".equals(o.emoji)) {
            drawMoth(c, cx, cy, Math.min(r.width(), r.height()) * 0.78f);
        } else if (o.kind == 0 && o.emoji.startsWith("@")) {
            drawCustomAnimal(c, o.emoji, cx, cy, Math.min(r.width(), r.height()) * 0.78f);
        } else if (o.kind == 0) {
            pText.setColor(0xFF000000);
            float size = Math.min(r.width(), r.height()) * 0.62f;
            int cps = o.emoji.codePointCount(0, o.emoji.length());
            if (cps > 1) {
                size *= 0.72f;
            }
            pText.setTextSize(size);
            float tw = pText.measureText(o.emoji);
            float maxW = r.width() * 0.86f;
            if (tw > maxW) {
                pText.setTextSize(size * maxW / tw);
            }
            drawCenter(c, o.emoji, cx, cy);
        } else if (o.kind == 1) {
            float rad = Math.min(r.width(), r.height()) * 0.33f;
            pFill.setStyle(Paint.Style.FILL);
            pFill.setAlpha(255);
            pFill.setColor(o.color);
            c.drawCircle(cx, cy, rad, pFill);
            // 白色在白卡片上会消失，所有色块统一加浅灰描边
            pFill.setStyle(Paint.Style.STROKE);
            pFill.setStrokeWidth(dp(3));
            pFill.setColor(0xFFBDBDBD);
            c.drawCircle(cx, cy, rad, pFill);
            pFill.setStyle(Paint.Style.FILL);
            pFill.setColor(0x40FFFFFF);
            c.drawCircle(cx - rad * 0.30f, cy - rad * 0.32f, rad * 0.22f, pFill);
        } else if (o.kind == 2) {
            // 数一数：1~10 个物体（苹果/鸡蛋/面包/棒棒糖/三角形），最多 5 个一行
            int n = o.count;
            String emoji = COUNT_EMOJI[o.item];
            int rows = (n + 4) / 5;                 // 1~5 一行，6~10 两行
            int perRow = (n + rows - 1) / rows;     // 每行的个数
            float cellW = r.width() * 0.90f / perRow;
            float cellH = r.height() * 0.80f / rows;
            float sz = Math.min(cellW, cellH);
            pText.setColor(0xFF000000);
            pText.setTextSize(sz);
            for (int k = 0; k < n; k++) {
                int row = k / perRow;
                int col = k % perRow;
                int inRow = Math.min(perRow, n - row * perRow);
                float stepX = r.width() * 0.90f / perRow;
                float sx = cx - (inRow - 1) * stepX / 2f + col * stepX;
                float sy = cy + (row - (rows - 1) / 2f) * cellH;
                if (o.item == 4) {
                    drawTriangleCheese(c, sx, sy, sz);
                } else if (o.item == 2) {
                    drawBread(c, sx, sy, sz);
                } else if (o.item == 1) {
                    drawEgg(c, sx, sy, sz);
                } else {
                    drawCenter(c, emoji, sx, sy);
                }
            }
                } else if (o.kind == 4) {
            drawCompare(c, o, r);
        } else if (o.kind == 3) {
            // 认数字：大数字 + 下方同数量的小圆点，顺便建立数量感
            pText.setColor(0xFF1565C0);
            float numSize = Math.min(r.width(), r.height()) * 0.56f;
            pText.setTextSize(numSize);
            // 1 和 10 用无斜撇写法，避免和 7 混淆（和答对展示页一致）
            drawNumLabel(c, o.count, cx, cy - r.height() * 0.10f, numSize, 0xFF1565C0);

            int dots = o.count;
            float dotR = Math.min(r.width() * 0.7f / dots, dp(14)) * 0.34f;
            float gap = dotR * 2.7f;
            float sx = cx - (dots - 1) * gap / 2f;
            pFill.setColor(0xFF90CAF9);
            for (int k = 0; k < dots; k++) {
                c.drawCircle(sx + k * gap, cy + r.height() * 0.24f, dotR, pFill);
            }
        } else if (o.kind == 5) {
            drawShape(c, cx, cy, Math.min(r.width(), r.height()), o.key);
        } else if (o.kind == 6) {
            drawFace(c, cx, cy, Math.min(r.width(), r.height()), o.key);
        }
    }

    /** 认形状：8 种基本形状统一用蓝色，逼孩子看形状而不是看颜色。 */
    private void drawShape(Canvas c, float cx, float cy, float size, int idx) {
        float r = size * 0.36f;
        pFill.setStyle(Paint.Style.FILL);
        pFill.setAlpha(255);
        pFill.setColor(0xFF42A5F5);
        Path p = new Path();
        switch (idx) {
            case 0:                                   // 圆形
                c.drawCircle(cx, cy, r, pFill);
                break;
            case 1:                                   // 三角形
                p.moveTo(cx, cy - r);
                p.lineTo(cx + r, cy + r * 0.82f);
                p.lineTo(cx - r, cy + r * 0.82f);
                p.close();
                c.drawPath(p, pFill);
                break;
            case 2:                                   // 正方形
                c.drawRect(cx - r, cy - r, cx + r, cy + r, pFill);
                break;
            case 3:                                   // 长方形
                c.drawRect(cx - r * 1.42f, cy - r * 0.62f,
                        cx + r * 1.42f, cy + r * 0.62f, pFill);
                break;
            case 4:                                   // 椭圆形
                c.drawOval(cx - r * 1.42f, cy - r * 0.72f,
                        cx + r * 1.42f, cy + r * 0.72f, pFill);
                break;
            case 5:                                   // 五角星
                for (int k = 0; k < 10; k++) {
                    double a = -Math.PI / 2 + k * Math.PI / 5;
                    float rr = (k % 2 == 0) ? r : r * 0.44f;
                    float px = cx + (float) Math.cos(a) * rr;
                    float py = cy + (float) Math.sin(a) * rr;
                    if (k == 0) p.moveTo(px, py); else p.lineTo(px, py);
                }
                p.close();
                c.drawPath(p, pFill);
                break;
            case 6:                                   // 心形
                p.moveTo(cx, cy + r * 0.95f);
                p.cubicTo(cx - r * 1.8f, cy - r * 0.15f, cx - r * 0.75f, cy - r * 1.35f, cx, cy - r * 0.42f);
                p.cubicTo(cx + r * 0.75f, cy - r * 1.35f, cx + r * 1.8f, cy - r * 0.15f, cx, cy + r * 0.95f);
                p.close();
                c.drawPath(p, pFill);
                break;
            default:                                  // 菱形
                p.moveTo(cx, cy - r);
                p.lineTo(cx + r * 0.82f, cy);
                p.lineTo(cx, cy + r);
                p.lineTo(cx - r * 0.82f, cy);
                p.close();
                c.drawPath(p, pFill);
        }
    }

    /** 看表情：一张黄脸，靠眉毛、眼睛、嘴巴区分 8 种情绪。 */
    private void drawFace(Canvas c, float cx, float cy, float size, int idx) {
        float r = size * 0.38f;
        pFill.setStyle(Paint.Style.FILL);
        pFill.setAlpha(255);
        pFill.setColor(0xFFFFD54F);
        c.drawCircle(cx, cy, r, pFill);

        pFill.setColor(0xFF5D4037);
        float eyeDx = r * 0.40f;
        float eyeY = cy - r * 0.16f;
        float eyeR = r * 0.10f;
        if (idx == 0 || idx == 6) {                  // 开心 / 得意：眯成弯月
            pLine.setStyle(Paint.Style.STROKE);
            pLine.setStrokeWidth(dp(4));
            pLine.setColor(0xFF5D4037);
            arc(c, cx - eyeDx - eyeR, eyeY - eyeR, cx - eyeDx + eyeR, eyeY + eyeR, 190, 160);
            arc(c, cx + eyeDx - eyeR, eyeY - eyeR, cx + eyeDx + eyeR, eyeY + eyeR, 190, 160);
        } else if (idx == 5) {                       // 困了：闭眼横线
            pLine.setStyle(Paint.Style.STROKE);
            pLine.setStrokeWidth(dp(4));
            pLine.setColor(0xFF5D4037);
            c.drawLine(cx - eyeDx - eyeR, eyeY, cx - eyeDx + eyeR, eyeY, pLine);
            c.drawLine(cx + eyeDx - eyeR, eyeY, cx + eyeDx + eyeR, eyeY, pLine);
        } else {                                     // 其他：圆眼，惊讶时更大
            float er = (idx == 3) ? eyeR * 1.5f : eyeR;
            c.drawCircle(cx - eyeDx, eyeY, er, pFill);
            c.drawCircle(cx + eyeDx, eyeY, er, pFill);
        }

        // 眉毛：生气往下压，难过/害怕往上挑
        if (idx == 1 || idx == 2 || idx == 4) {
            pLine.setStyle(Paint.Style.STROKE);
            pLine.setStrokeWidth(dp(4));
            pLine.setColor(0xFF5D4037);
            float by = eyeY - r * 0.30f;
            float tilt = (idx == 1) ? r * 0.16f : -r * 0.14f;
            c.drawLine(cx - eyeDx - r * 0.14f, by + tilt,
                    cx - eyeDx + r * 0.14f, by - tilt, pLine);
            c.drawLine(cx + eyeDx - r * 0.14f, by - tilt,
                    cx + eyeDx + r * 0.14f, by + tilt, pLine);
        }

        // 嘴巴
        pLine.setStyle(Paint.Style.STROKE);
        pLine.setStrokeWidth(dp(4));
        pLine.setColor(0xFF5D4037);
        float my = cy + r * 0.34f;
        float mw = r * 0.42f;
        if (idx == 0 || idx == 6) {
            arc(c, cx - mw, my - mw * 0.7f, cx + mw, my + mw * 0.7f, 0, 180);
        } else if (idx == 1 || idx == 4) {
            arc(c, cx - mw, my - mw * 0.1f, cx + mw, my + mw * 1.0f, 200, 140);
        } else if (idx == 2) {
            arc(c, cx - mw, my - mw * 0.9f, cx + mw, my + mw * 0.5f, 20, 140);
        } else if (idx == 3) {
            pFill.setColor(0xFF5D4037);
            c.drawOval(cx - r * 0.13f, my - r * 0.13f,
                    cx + r * 0.13f, my + r * 0.13f, pFill);
        } else if (idx == 5) {
            c.drawLine(cx - mw * 0.6f, my, cx + mw * 0.6f, my, pLine);
        } else {                                     // 害羞：小嘴 + 腮红
            arc(c, cx - mw * 0.55f, my - mw * 0.4f, cx + mw * 0.55f, my + mw * 0.4f, 0, 180);
            pFill.setColor(0xFFFF8A80);
            c.drawCircle(cx - r * 0.62f, cy + r * 0.12f, r * 0.13f, pFill);
            c.drawCircle(cx + r * 0.62f, cy + r * 0.12f, r * 0.13f, pFill);
        }
    }

    /** Canvas 没有 7 参数的 drawArc，统一走 RectF 版本。 */
    private void arc(Canvas c, float l, float t, float r, float b,
                     float start, float sweep) {
        pArcRect.set(l, t, r, b);
        c.drawArc(pArcRect, start, sweep, false, pLine);
    }

    /** 比一比：一组相反属性画成两个一眼能分出差别的东西。 */
    private void drawCompare(Canvas c, Opt o, RectF r) {
        int group = o.key / 2;
        int side = o.count;          // 0 = 第一个词，1 = 第二个词
        float cx = r.centerX();
        float cy = r.centerY();
        float w = r.width();
        float h = r.height();

        if (group == 0) {
            // 大 / 小：同一个苹果，大小明显不同
            float size = Math.min(w, h) * (side == 0 ? 0.78f : 0.36f);
            pText.setColor(0xFF000000);
            pText.setTextSize(size);
            drawCenter(c, "\uD83C\uDF4E", cx, cy);
        } else if (group == 1) {
            // 高 / 低：两根柱子，一样宽，高度差很多
            float towerW = w * 0.34f;
            float towerH = h * (side == 0 ? 0.78f : 0.38f);
            drawCompareTower(c, cx, cy + h * 0.22f, towerW, towerH,
                    side == 0 ? 0xFF42A5F5 : 0xFF66BB6A);
        } else if (group == 2) {
            // 胖 / 瘦：两个一样高的小人，只改身体宽度
            drawComparePerson(c, cx, cy, w, h, side == 0);
        } else if (group == 3) {
            // 多 / 少：5 个苹果 vs 2 个苹果
            int n = side == 0 ? 5 : 2;
            float size = Math.min(w / 5.4f, h * 0.42f);
            pText.setColor(0xFF000000);
            pText.setTextSize(size);
            float gap = size * 1.12f;
            float x0 = cx - (n - 1) * gap / 2f;
            for (int k = 0; k < n; k++) {
                drawCenter(c, "\uD83C\uDF4E", x0 + k * gap, cy);
            }
        } else if (group == 4) {
            // 长 / 短：一样粗，长度差很多
            drawCompareBar(c, cx, cy, w * (side == 0 ? 0.84f : 0.38f),
                    h * 0.30f, 0xFFFFB74D, true);
        } else {
            // 粗 / 细：一样长，厚度差很多
            drawCompareBar(c, cx, cy, w * 0.74f,
                    h * (side == 0 ? 0.44f : 0.13f), 0xFF8D6E63, false);
        }
    }

    /** 胖/瘦：两个一样高的小人，只改身体宽度。 */
    private void drawComparePerson(Canvas c, float cx, float cy,
                                   float w, float h, boolean fat) {
        float headR = h * 0.095f;
        float headY = cy - h * 0.30f;
        float bodyW = Math.max(dp(18), w * (fat ? 0.46f : 0.15f));
        float bodyTop = cy - h * 0.17f;
        float bodyBot = cy + h * 0.18f;

        // 腿
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(Math.max(dp(6), h * 0.045f));
        pFill.setColor(0xFF37474F);
        c.drawLine(cx - bodyW * 0.22f, bodyBot, cx - bodyW * 0.26f, cy + h * 0.40f, pFill);
        c.drawLine(cx + bodyW * 0.22f, bodyBot, cx + bodyW * 0.26f, cy + h * 0.40f, pFill);

        // 身体
        pFill.setStyle(Paint.Style.FILL);
        pFill.setAlpha(255);
        pFill.setColor(0xFF42A5F5);
        c.drawRoundRect(new RectF(cx - bodyW / 2f, bodyTop,
                cx + bodyW / 2f, bodyBot), bodyW * 0.28f, bodyW * 0.28f, pFill);

        // 手臂
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(Math.max(dp(5), h * 0.035f));
        pFill.setColor(0xFFFFCCBC);
        c.drawLine(cx - bodyW / 2f, bodyTop + h * 0.06f,
                cx - bodyW / 2f - w * 0.10f, bodyTop + h * 0.20f, pFill);
        c.drawLine(cx + bodyW / 2f, bodyTop + h * 0.06f,
                cx + bodyW / 2f + w * 0.10f, bodyTop + h * 0.20f, pFill);

        // 头
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFFFFCCBC);
        c.drawCircle(cx, headY, headR, pFill);
        pFill.setColor(0xFF4E342E);
        c.drawCircle(cx - headR * 0.34f, headY - headR * 0.10f, headR * 0.09f, pFill);
        c.drawCircle(cx + headR * 0.34f, headY - headR * 0.10f, headR * 0.09f, pFill);
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(Math.max(dp(2), headR * 0.07f));
        pFill.setColor(0xFF8D4E2E);
        c.drawArc(new RectF(cx - headR * 0.45f, headY,
                cx + headR * 0.45f, headY + headR * 0.55f), 10f, 160f, false, pFill);
        pFill.setStyle(Paint.Style.FILL);
    }

    private void drawCompareTower(Canvas c, float cx, float bottom,
                                  float w, float h, int color) {
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0x33000000);
        c.drawRoundRect(new RectF(cx - w / 2f, bottom - h + dp(6),
                cx + w / 2f, bottom + dp(6)), w * 0.18f, w * 0.18f, pFill);
        pFill.setColor(color);
        c.drawRoundRect(new RectF(cx - w / 2f, bottom - h,
                cx + w / 2f, bottom), w * 0.18f, w * 0.18f, pFill);
        pFill.setColor(0x55FFFFFF);
        c.drawRoundRect(new RectF(cx - w * 0.34f, bottom - h + h * 0.08f,
                cx + w * 0.34f, bottom - h + h * 0.24f),
                w * 0.08f, w * 0.08f, pFill);
    }

    private void drawCompareOval(Canvas c, float cx, float cy,
                                 float w, float h, int color) {
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(color);
        c.drawOval(new RectF(cx - w / 2f, cy - h / 2f,
                cx + w / 2f, cy + h / 2f), pFill);
        pFill.setColor(0x66FFFFFF);
        c.drawOval(new RectF(cx - w * 0.38f, cy - h * 0.38f,
                cx - w * 0.08f, cy - h * 0.06f), pFill);
    }

    private void drawCompareBar(Canvas c, float cx, float cy,
                                float w, float h, int color, boolean grooves) {
        float rad = Math.min(h * 0.42f, dp(18));
        RectF rect = new RectF(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f);
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0x33000000);
        c.drawRoundRect(new RectF(rect.left, rect.top + dp(6),
                rect.right, rect.bottom + dp(6)), rad, rad, pFill);
        pFill.setColor(color);
        c.drawRoundRect(rect, rad, rad, pFill);
        pFill.setColor(0x66FFF1C8);
        c.drawRoundRect(new RectF(rect.left + h * 0.18f, rect.top + h * 0.10f,
                rect.right - h * 0.18f, rect.top + h * 0.34f),
                rad * 0.5f, rad * 0.5f, pFill);
        if (grooves && h > dp(18)) {
            pFill.setStyle(Paint.Style.STROKE);
            pFill.setStrokeWidth(Math.max(dp(2), h * 0.07f));
            pFill.setColor(0xFFA45A1E);
            for (int i = -1; i <= 1; i++) {
                float x = cx + i * w * 0.22f;
                c.drawLine(x, rect.top + h * 0.16f, x, rect.bottom - h * 0.16f, pFill);
            }
            pFill.setStyle(Paint.Style.FILL);
        }
    }

    /** 认一认里图标不够像的条目，统一走手绘。 */
    private void drawCustomAnimal(Canvas c, String marker, float cx, float cy, float s) {
        if ("@egg".equals(marker)) {
            drawEgg(c, cx, cy, s);
        } else if ("@cat".equals(marker)) {
            drawIconCat(c, cx, cy, s);
        } else if ("@firefighter".equals(marker)) {
            drawIconFirefighter(c, cx, cy, s);
        } else if ("@doctor".equals(marker)) {
            drawIconDoctor(c, cx, cy, s);
        } else if ("@fan".equals(marker)) {
            drawIconFan(c, cx, cy, s);
        } else if ("@baker".equals(marker)) {
            drawIconBaker(c, cx, cy, s);
        } else if ("@excavator".equals(marker)) {
            drawIconExcavator(c, cx, cy, s);
        } else if ("@courier".equals(marker)) {
            drawIconCourier(c, cx, cy, s);
        }
    }

    private void drawIconCat(Canvas c, float cx, float cy, float s) {
        pFill.setStyle(Paint.Style.FILL);
        pFill.setAlpha(255);
        pFill.setColor(0xFFFFA726);
        // 尾巴
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.075f);
        pFill.setColor(0xFFFFA726);
        c.drawArc(new RectF(cx + s * 0.10f, cy + s * 0.10f,
                cx + s * 0.46f, cy + s * 0.42f), 260f, 150f, false, pFill);
        pFill.setStyle(Paint.Style.FILL);
        // 身体和头
        c.drawOval(new RectF(cx - s * 0.20f, cy + s * 0.04f,
                cx + s * 0.20f, cy + s * 0.40f), pFill);
        pFill.setColor(0xFFFFB74D);
        c.drawCircle(cx, cy - s * 0.10f, s * 0.22f, pFill);
        Path ear = new Path();
        ear.moveTo(cx - s * 0.20f, cy - s * 0.22f);
        ear.lineTo(cx - s * 0.24f, cy - s * 0.42f);
        ear.lineTo(cx - s * 0.06f, cy - s * 0.28f);
        ear.close();
        c.drawPath(ear, pFill);
        ear.reset();
        ear.moveTo(cx + s * 0.20f, cy - s * 0.22f);
        ear.lineTo(cx + s * 0.24f, cy - s * 0.42f);
        ear.lineTo(cx + s * 0.06f, cy - s * 0.28f);
        ear.close();
        c.drawPath(ear, pFill);
        // 脸
        pFill.setColor(0xFF3E2723);
        c.drawCircle(cx - s * 0.08f, cy - s * 0.12f, s * 0.026f, pFill);
        c.drawCircle(cx + s * 0.08f, cy - s * 0.12f, s * 0.026f, pFill);
        pFill.setColor(0xFFE57373);
        Path nose = new Path();
        nose.moveTo(cx - s * 0.035f, cy - s * 0.02f);
        nose.lineTo(cx + s * 0.035f, cy - s * 0.02f);
        nose.lineTo(cx, cy + s * 0.025f);
        nose.close();
        c.drawPath(nose, pFill);
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.018f);
        pFill.setColor(0xFF6D4C41);
        c.drawLine(cx - s * 0.10f, cy + s * 0.02f, cx - s * 0.28f, cy - s * 0.02f, pFill);
        c.drawLine(cx - s * 0.10f, cy + s * 0.06f, cx - s * 0.28f, cy + s * 0.08f, pFill);
        c.drawLine(cx + s * 0.10f, cy + s * 0.02f, cx + s * 0.28f, cy - s * 0.02f, pFill);
        c.drawLine(cx + s * 0.10f, cy + s * 0.06f, cx + s * 0.28f, cy + s * 0.08f, pFill);
        pFill.setStyle(Paint.Style.FILL);
    }

    private void drawIconFirefighter(Canvas c, float cx, float cy, float s) {
        pFill.setStyle(Paint.Style.FILL);
        pFill.setAlpha(255);
        pFill.setShader(null);

        // 地面
        pFill.setColor(0x33000000);
        c.drawOval(new RectF(cx - s * 0.48f, cy + s * 0.33f,
                cx + s * 0.47f, cy + s * 0.44f), pFill);

        // ===== 左边：消防车 =====
        // 车顶云梯
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.022f);
        pFill.setColor(0xFF90A4AE);
        c.drawLine(cx - s * 0.45f, cy - s * 0.16f,
                cx - s * 0.09f, cy - s * 0.16f, pFill);
        c.drawLine(cx - s * 0.45f, cy - s * 0.10f,
                cx - s * 0.09f, cy - s * 0.10f, pFill);
        for (int i = 0; i < 4; i++) {
            float lx = cx - s * 0.42f + i * s * 0.09f;
            c.drawLine(lx, cy - s * 0.16f, lx, cy - s * 0.10f, pFill);
        }
        pFill.setStyle(Paint.Style.FILL);

        // 红色车身
        pFill.setColor(0xFFE53935);
        c.drawRoundRect(new RectF(cx - s * 0.47f, cy - s * 0.04f,
                cx - s * 0.06f, cy + s * 0.23f), s * 0.035f, s * 0.035f, pFill);
        // 驾驶室
        pFill.setColor(0xFFC62828);
        c.drawRoundRect(new RectF(cx - s * 0.23f, cy - s * 0.17f,
                cx - s * 0.06f, cy + s * 0.20f), s * 0.035f, s * 0.035f, pFill);
        // 车窗
        pFill.setColor(0xFFBBDEFB);
        c.drawRoundRect(new RectF(cx - s * 0.20f, cy - s * 0.13f,
                cx - s * 0.09f, cy - s * 0.03f), s * 0.015f, s * 0.015f, pFill);
        // 白色腰带
        pFill.setColor(0xFFF5F5F5);
        c.drawRect(cx - s * 0.46f, cy + s * 0.05f,
                cx - s * 0.07f, cy + s * 0.09f, pFill);
        // 侧面器材卷
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.018f);
        pFill.setColor(0xFFECEFF1);
        c.drawCircle(cx - s * 0.34f, cy + s * 0.11f, s * 0.055f, pFill);
        c.drawCircle(cx - s * 0.34f, cy + s * 0.11f, s * 0.030f, pFill);
        pFill.setStyle(Paint.Style.FILL);
        // 轮子
        pFill.setColor(0xFF263238);
        c.drawCircle(cx - s * 0.37f, cy + s * 0.24f, s * 0.055f, pFill);
        c.drawCircle(cx - s * 0.13f, cy + s * 0.24f, s * 0.055f, pFill);
        pFill.setColor(0xFFB0BEC5);
        c.drawCircle(cx - s * 0.37f, cy + s * 0.24f, s * 0.022f, pFill);
        c.drawCircle(cx - s * 0.13f, cy + s * 0.24f, s * 0.022f, pFill);
        // 顶灯
        pFill.setColor(0xFF42A5F5);
        c.drawCircle(cx - s * 0.10f, cy - s * 0.20f, s * 0.030f, pFill);

        // ===== 右边：穿着消防服、拿着水管的消防员 =====
        // 腿和靴子
        pFill.setColor(0xFF8E0000);
        c.drawRoundRect(new RectF(cx + s * 0.08f, cy + s * 0.10f,
                cx + s * 0.19f, cy + s * 0.34f), s * 0.025f, s * 0.025f, pFill);
        c.drawRoundRect(new RectF(cx + s * 0.23f, cy + s * 0.10f,
                cx + s * 0.34f, cy + s * 0.34f), s * 0.025f, s * 0.025f, pFill);
        pFill.setColor(0xFF263238);
        c.drawRoundRect(new RectF(cx + s * 0.06f, cy + s * 0.31f,
                cx + s * 0.20f, cy + s * 0.40f), s * 0.025f, s * 0.025f, pFill);
        c.drawRoundRect(new RectF(cx + s * 0.22f, cy + s * 0.31f,
                cx + s * 0.36f, cy + s * 0.40f), s * 0.025f, s * 0.025f, pFill);

        // 红色消防服
        pFill.setColor(0xFFD32F2F);
        c.drawRoundRect(new RectF(cx + s * 0.04f, cy - s * 0.10f,
                cx + s * 0.38f, cy + s * 0.25f), s * 0.06f, s * 0.06f, pFill);
        pFill.setColor(0xFFFFF3C4);
        c.drawRect(cx + s * 0.05f, cy + s * 0.02f,
                cx + s * 0.37f, cy + s * 0.055f, pFill);
        c.drawRect(cx + s * 0.05f, cy + s * 0.16f,
                cx + s * 0.37f, cy + s * 0.195f, pFill);

        // 手臂：左手扶着消防车，右手握水管
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.09f);
        pFill.setColor(0xFFD32F2F);
        c.drawLine(cx + s * 0.08f, cy - s * 0.04f,
                cx - s * 0.01f, cy + s * 0.10f, pFill);
        c.drawLine(cx + s * 0.34f, cy - s * 0.04f,
                cx + s * 0.42f, cy + s * 0.10f, pFill);
        pFill.setStrokeWidth(s * 0.035f);
        pFill.setColor(0xFFFFF3C4);
        c.drawLine(cx + s * 0.02f, cy + s * 0.06f,
                cx - s * 0.01f, cy + s * 0.10f, pFill);
        c.drawLine(cx + s * 0.38f, cy + s * 0.06f,
                cx + s * 0.42f, cy + s * 0.10f, pFill);
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFFFFCCBC);
        c.drawCircle(cx - s * 0.01f, cy + s * 0.10f, s * 0.050f, pFill);
        c.drawCircle(cx + s * 0.42f, cy + s * 0.10f, s * 0.050f, pFill);

        // 水管和水柱
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.042f);
        pFill.setColor(0xFF607D8B);
        Path hose = new Path();
        hose.moveTo(cx + s * 0.42f, cy + s * 0.10f);
        hose.quadTo(cx + s * 0.48f, cy + s * 0.02f,
                cx + s * 0.44f, cy - s * 0.08f);
        c.drawPath(hose, pFill);
        pFill.setStrokeWidth(s * 0.070f);
        pFill.setColor(0xFF37474F);
        c.drawLine(cx + s * 0.43f, cy - s * 0.06f,
                cx + s * 0.47f, cy - s * 0.13f, pFill);
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFF4FC3F7);
        c.drawCircle(cx + s * 0.45f, cy - s * 0.19f, s * 0.024f, pFill);
        c.drawCircle(cx + s * 0.39f, cy - s * 0.16f, s * 0.018f, pFill);
        c.drawCircle(cx + s * 0.48f, cy - s * 0.23f, s * 0.016f, pFill);

        // 脸和黄色头盔放在最上层，保证一眼能认出消防员
        pFill.setColor(0xFFFFCCBC);
        c.drawCircle(cx + s * 0.21f, cy - s * 0.24f, s * 0.13f, pFill);
        pFill.setColor(0xFFFBC02D);
        c.drawArc(new RectF(cx + s * 0.02f, cy - s * 0.44f,
                cx + s * 0.40f, cy - s * 0.13f), 180f, 180f, true, pFill);
        pFill.setColor(0xFFF57F17);
        c.drawRect(cx + s * 0.19f, cy - s * 0.42f,
                cx + s * 0.23f, cy - s * 0.29f, pFill);
        c.drawRoundRect(new RectF(cx + s * 0.00f, cy - s * 0.29f,
                cx + s * 0.42f, cy - s * 0.22f), s * 0.03f, s * 0.03f, pFill);
        pFill.setColor(0xFF3E2723);
        c.drawCircle(cx + s * 0.16f, cy - s * 0.22f, s * 0.016f, pFill);
        c.drawCircle(cx + s * 0.26f, cy - s * 0.22f, s * 0.016f, pFill);
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.018f);
        c.drawArc(new RectF(cx + s * 0.14f, cy - s * 0.19f,
                cx + s * 0.28f, cy - s * 0.10f), 10f, 160f, false, pFill);
        pFill.setStyle(Paint.Style.FILL);
    }

    private void drawIconDoctor(Canvas c, float cx, float cy, float s) {
        pFill.setStyle(Paint.Style.FILL);
        pFill.setAlpha(255);
        pFill.setShader(null);

        pFill.setColor(0x33000000);
        c.drawOval(new RectF(cx - s * 0.44f, cy + s * 0.34f,
                cx + s * 0.44f, cy + s * 0.44f), pFill);

        // ===== 右边：坐着/站着的小病人 =====
        float chx = cx + s * 0.30f;
        pFill.setColor(0xFF5D4037);
        c.drawRoundRect(new RectF(chx - s * 0.09f, cy + s * 0.18f,
                chx - s * 0.01f, cy + s * 0.31f), s * 0.02f, s * 0.02f, pFill);
        c.drawRoundRect(new RectF(chx + s * 0.01f, cy + s * 0.18f,
                chx + s * 0.09f, cy + s * 0.31f), s * 0.02f, s * 0.02f, pFill);
        pFill.setColor(0xFF263238);
        c.drawRoundRect(new RectF(chx - s * 0.11f, cy + s * 0.29f,
                chx - s * 0.005f, cy + s * 0.34f), s * 0.02f, s * 0.02f, pFill);
        c.drawRoundRect(new RectF(chx + s * 0.005f, cy + s * 0.29f,
                chx + s * 0.11f, cy + s * 0.34f), s * 0.02f, s * 0.02f, pFill);

        pFill.setColor(0xFFFDD835);
        c.drawRoundRect(new RectF(chx - s * 0.12f, cy + s * 0.01f,
                chx + s * 0.12f, cy + s * 0.20f), s * 0.03f, s * 0.03f, pFill);
        pFill.setColor(0xFFFFCCBC);
        c.drawCircle(chx, cy - s * 0.13f, s * 0.10f, pFill);
        pFill.setColor(0xFF4E342E);
        c.drawArc(new RectF(chx - s * 0.105f, cy - s * 0.26f,
                chx + s * 0.105f, cy - s * 0.06f), 180f, 180f, true, pFill);
        pFill.setColor(0xFF3E2723);
        c.drawCircle(chx - s * 0.035f, cy - s * 0.13f, s * 0.014f, pFill);
        c.drawCircle(chx + s * 0.035f, cy - s * 0.13f, s * 0.014f, pFill);
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.015f);
        c.drawArc(new RectF(chx - s * 0.04f, cy - s * 0.11f,
                chx + s * 0.04f, cy - s * 0.05f), 10f, 160f, false, pFill);
        pFill.setStyle(Paint.Style.FILL);

        // ===== 左边：穿白大褂、正在用听诊器的医生 =====
        // 腿和鞋
        pFill.setColor(0xFF1565C0);
        c.drawRoundRect(new RectF(cx - s * 0.36f, cy + s * 0.16f,
                cx - s * 0.24f, cy + s * 0.33f), s * 0.02f, s * 0.02f, pFill);
        c.drawRoundRect(new RectF(cx - s * 0.18f, cy + s * 0.16f,
                cx - s * 0.06f, cy + s * 0.33f), s * 0.02f, s * 0.02f, pFill);
        pFill.setColor(0xFF263238);
        c.drawRoundRect(new RectF(cx - s * 0.38f, cy + s * 0.31f,
                cx - s * 0.22f, cy + s * 0.37f), s * 0.02f, s * 0.02f, pFill);
        c.drawRoundRect(new RectF(cx - s * 0.20f, cy + s * 0.31f,
                cx - s * 0.04f, cy + s * 0.37f), s * 0.02f, s * 0.02f, pFill);

        // 白大褂，加浅灰边避免和白色卡片融在一起
        pFill.setColor(0xFFFFFFFF);
        c.drawRoundRect(new RectF(cx - s * 0.43f, cy - s * 0.06f,
                cx - s * 0.03f, cy + s * 0.29f), s * 0.05f, s * 0.05f, pFill);
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.015f);
        pFill.setColor(0xFFB0BEC5);
        c.drawRoundRect(new RectF(cx - s * 0.43f, cy - s * 0.06f,
                cx - s * 0.03f, cy + s * 0.29f), s * 0.05f, s * 0.05f, pFill);
        pFill.setStyle(Paint.Style.FILL);

        // 里面的蓝绿色刷手服领口
        pFill.setColor(0xFF26A69A);
        Path vNeck = new Path();
        vNeck.moveTo(cx - s * 0.27f, cy - s * 0.04f);
        vNeck.lineTo(cx - s * 0.22f, cy + s * 0.09f);
        vNeck.lineTo(cx - s * 0.17f, cy - s * 0.04f);
        vNeck.close();
        c.drawPath(vNeck, pFill);

        // 口袋和红十字
        pFill.setColor(0xFFE3F2FD);
        c.drawRect(cx - s * 0.38f, cy + s * 0.10f,
                cx - s * 0.27f, cy + s * 0.20f, pFill);
        pFill.setColor(0xFFE53935);
        c.drawRect(cx - s * 0.335f, cy + s * 0.115f,
                cx - s * 0.315f, cy + s * 0.185f, pFill);
        c.drawRect(cx - s * 0.365f, cy + s * 0.14f,
                cx - s * 0.285f, cy + s * 0.16f, pFill);

        // 头、头发、五官
        pFill.setColor(0xFFFFCCBC);
        c.drawCircle(cx - s * 0.22f, cy - s * 0.22f, s * 0.13f, pFill);
        pFill.setColor(0xFF4E342E);
        c.drawArc(new RectF(cx - s * 0.345f, cy - s * 0.36f,
                cx - s * 0.095f, cy - s * 0.16f), 180f, 180f, true, pFill);
        pFill.setColor(0xFF3E2723);
        c.drawCircle(cx - s * 0.265f, cy - s * 0.22f, s * 0.016f, pFill);
        c.drawCircle(cx - s * 0.175f, cy - s * 0.22f, s * 0.016f, pFill);
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.018f);
        c.drawArc(new RectF(cx - s * 0.27f, cy - s * 0.19f,
                cx - s * 0.17f, cy - s * 0.10f), 10f, 160f, false, pFill);
        pFill.setStyle(Paint.Style.FILL);

        // 伸向小病人的手臂
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.11f);
        pFill.setColor(0xFFB0BEC5);
        c.drawLine(cx - s * 0.06f, cy + s * 0.01f,
                cx + s * 0.16f, cy + s * 0.10f, pFill);
        pFill.setStrokeWidth(s * 0.085f);
        pFill.setColor(0xFFFFFFFF);
        c.drawLine(cx - s * 0.06f, cy + s * 0.01f,
                cx + s * 0.16f, cy + s * 0.10f, pFill);
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFFFFCCBC);
        c.drawCircle(cx + s * 0.19f, cy + s * 0.10f, s * 0.05f, pFill);

        // 听诊器：耳塞、管子、听头
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.024f);
        pFill.setColor(0xFF37474F);
        c.drawLine(cx - s * 0.33f, cy - s * 0.22f,
                cx - s * 0.26f, cy - s * 0.01f, pFill);
        c.drawLine(cx - s * 0.11f, cy - s * 0.22f,
                cx - s * 0.18f, cy - s * 0.01f, pFill);
        Path tube = new Path();
        tube.moveTo(cx - s * 0.26f, cy - s * 0.01f);
        tube.quadTo(cx - s * 0.10f, cy + s * 0.08f,
                cx + s * 0.23f, cy + s * 0.10f);
        c.drawPath(tube, pFill);
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFF37474F);
        c.drawCircle(cx - s * 0.33f, cy - s * 0.22f, s * 0.018f, pFill);
        c.drawCircle(cx - s * 0.11f, cy - s * 0.22f, s * 0.018f, pFill);
        // 听头贴在小病人的胸口
        pFill.setColor(0xFFB0BEC5);
        c.drawCircle(cx + s * 0.26f, cy + s * 0.10f, s * 0.045f, pFill);
        pFill.setColor(0xFF607D8B);
        c.drawCircle(cx + s * 0.26f, cy + s * 0.10f, s * 0.028f, pFill);
    }

    private void drawIconFan(Canvas c, float cx, float cy, float s) {
        float fy = cy - s * 0.08f;
        pFill.setStyle(Paint.Style.FILL);
        pFill.setAlpha(255);
        pFill.setColor(0xFF90A4AE);
        c.drawRect(cx - s * 0.025f, fy, cx + s * 0.025f, cy + s * 0.28f, pFill);
        c.drawOval(new RectF(cx - s * 0.20f, cy + s * 0.26f,
                cx + s * 0.20f, cy + s * 0.36f), pFill);
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.035f);
        pFill.setColor(0xFF607D8B);
        c.drawCircle(cx, fy, s * 0.28f, pFill);
        pFill.setStrokeWidth(s * 0.018f);
        pFill.setColor(0xFFB0BEC5);
        c.drawCircle(cx, fy, s * 0.22f, pFill);
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFF4DD0E1);
        for (int i = 0; i < 3; i++) {
            c.save();
            c.rotate(i * 120f, cx, fy);
            c.drawOval(new RectF(cx - s * 0.07f, fy - s * 0.22f,
                    cx + s * 0.07f, fy - s * 0.03f), pFill);
            c.restore();
        }
        pFill.setColor(0xFF37474F);
        c.drawCircle(cx, fy, s * 0.05f, pFill);
    }

    private void drawIconBaker(Canvas c, float cx, float cy, float s) {
        pFill.setStyle(Paint.Style.FILL);
        pFill.setAlpha(255);
        pFill.setShader(null);

        pFill.setColor(0x33000000);
        c.drawOval(new RectF(cx - s * 0.46f, cy + s * 0.34f,
                cx + s * 0.46f, cy + s * 0.44f), pFill);

        // ===== 右边：正在发热的烤箱 =====
        pFill.setColor(0xFF37474F);
        c.drawRoundRect(new RectF(cx + s * 0.05f, cy - s * 0.08f,
                cx + s * 0.47f, cy + s * 0.31f), s * 0.04f, s * 0.04f, pFill);
        pFill.setColor(0xFF546E7A);
        c.drawRoundRect(new RectF(cx + s * 0.07f, cy - s * 0.06f,
                cx + s * 0.45f, cy + s * 0.02f), s * 0.02f, s * 0.02f, pFill);
        pFill.setColor(0xFFB0BEC5);
        c.drawCircle(cx + s * 0.16f, cy - s * 0.02f, s * 0.022f, pFill);
        c.drawCircle(cx + s * 0.30f, cy - s * 0.02f, s * 0.022f, pFill);
        pFill.setColor(0xFFEF5350);
        c.drawCircle(cx + s * 0.40f, cy - s * 0.02f, s * 0.018f, pFill);

        // 烤箱门和暖光窗口
        pFill.setColor(0xFF263238);
        c.drawRoundRect(new RectF(cx + s * 0.09f, cy + s * 0.04f,
                cx + s * 0.43f, cy + s * 0.26f), s * 0.025f, s * 0.025f, pFill);
        pFill.setColor(0xFFFFB74D);
        c.drawRoundRect(new RectF(cx + s * 0.11f, cy + s * 0.06f,
                cx + s * 0.41f, cy + s * 0.24f), s * 0.02f, s * 0.02f, pFill);
        pFill.setColor(0xFFFFE0B2);
        c.drawOval(new RectF(cx + s * 0.13f, cy + s * 0.09f,
                cx + s * 0.39f, cy + s * 0.22f), pFill);
        c.save();
        c.clipRect(cx + s * 0.11f, cy + s * 0.06f,
                cx + s * 0.41f, cy + s * 0.24f);
        drawBread(c, cx + s * 0.26f, cy + s * 0.15f, s * 0.24f);
        c.restore();
        pFill.setStyle(Paint.Style.FILL);
        pFill.setAlpha(255);
        pFill.setShader(null);
        pFill.setColor(0xFF90A4AE);
        c.drawRoundRect(new RectF(cx + s * 0.12f, cy + s * 0.265f,
                cx + s * 0.40f, cy + s * 0.295f), s * 0.015f, s * 0.015f, pFill);
        pFill.setColor(0xFF37474F);
        c.drawRect(cx + s * 0.11f, cy + s * 0.31f,
                cx + s * 0.17f, cy + s * 0.38f, pFill);
        c.drawRect(cx + s * 0.35f, cy + s * 0.31f,
                cx + s * 0.41f, cy + s * 0.38f, pFill);

        // 烤箱上方的热气
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.016f);
        pFill.setColor(0xFFFFB74D);
        c.drawArc(new RectF(cx + s * 0.15f, cy - s * 0.19f,
                cx + s * 0.23f, cy - s * 0.10f), 120f, 220f, false, pFill);
        c.drawArc(new RectF(cx + s * 0.29f, cy - s * 0.20f,
                cx + s * 0.37f, cy - s * 0.11f), 120f, 220f, false, pFill);
        pFill.setStyle(Paint.Style.FILL);

        // ===== 左边：戴着高帽、正在把面包送进烤箱的面包师 =====
        float bx = cx - s * 0.26f;
        pFill.setColor(0xFF42A5F5);
        c.drawRoundRect(new RectF(bx - s * 0.17f, cy - s * 0.02f,
                bx + s * 0.17f, cy + s * 0.34f), s * 0.06f, s * 0.06f, pFill);
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.030f);
        pFill.setColor(0xFFFFFFFF);
        c.drawLine(bx - s * 0.13f, cy - s * 0.01f,
                bx - s * 0.06f, cy + s * 0.06f, pFill);
        c.drawLine(bx + s * 0.13f, cy - s * 0.01f,
                bx + s * 0.06f, cy + s * 0.06f, pFill);
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFFFFFFFF);
        c.drawRoundRect(new RectF(bx - s * 0.13f, cy + s * 0.03f,
                bx + s * 0.13f, cy + s * 0.34f), s * 0.025f, s * 0.025f, pFill);
        pFill.setColor(0xFFE3F2FD);
        c.drawRect(bx - s * 0.035f, cy + s * 0.04f,
                bx + s * 0.035f, cy + s * 0.33f, pFill);

        // 脸
        pFill.setColor(0xFFFFCCBC);
        c.drawCircle(bx, cy - s * 0.19f, s * 0.125f, pFill);
        pFill.setColor(0xFFEF9A9A);
        c.drawCircle(bx - s * 0.08f, cy - s * 0.16f, s * 0.025f, pFill);
        c.drawCircle(bx + s * 0.08f, cy - s * 0.16f, s * 0.025f, pFill);
        pFill.setColor(0xFF3E2723);
        c.drawCircle(bx - s * 0.045f, cy - s * 0.21f, s * 0.016f, pFill);
        c.drawCircle(bx + s * 0.045f, cy - s * 0.21f, s * 0.016f, pFill);
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.018f);
        c.drawArc(new RectF(bx - s * 0.06f, cy - s * 0.17f,
                bx + s * 0.06f, cy - s * 0.09f), 10f, 160f, false, pFill);
        pFill.setStyle(Paint.Style.FILL);

        // 高厨师帽：加深灰边，白卡片上也能看清
        pFill.setColor(0xFFB0BEC5);
        c.drawCircle(bx - s * 0.13f, cy - s * 0.43f, s * 0.115f, pFill);
        c.drawCircle(bx + s * 0.13f, cy - s * 0.43f, s * 0.115f, pFill);
        c.drawCircle(bx, cy - s * 0.50f, s * 0.145f, pFill);
        pFill.setColor(0xFFFFFFFF);
        c.drawCircle(bx - s * 0.13f, cy - s * 0.45f, s * 0.095f, pFill);
        c.drawCircle(bx + s * 0.13f, cy - s * 0.45f, s * 0.095f, pFill);
        c.drawCircle(bx, cy - s * 0.52f, s * 0.125f, pFill);
        pFill.setColor(0xFFB0BEC5);
        c.drawRoundRect(new RectF(bx - s * 0.185f, cy - s * 0.405f,
                bx + s * 0.185f, cy - s * 0.255f), s * 0.03f, s * 0.03f, pFill);
        pFill.setColor(0xFFFFFFFF);
        c.drawRoundRect(new RectF(bx - s * 0.17f, cy - s * 0.39f,
                bx + s * 0.17f, cy - s * 0.265f), s * 0.025f, s * 0.025f, pFill);
        pFill.setColor(0xFFCFD8DC);
        c.drawRect(bx - s * 0.16f, cy - s * 0.30f,
                bx + s * 0.16f, cy - s * 0.285f, pFill);

        // 双臂把面包托盘送向烤箱口
        float px = cx - s * 0.03f;
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.085f);
        pFill.setColor(0xFF42A5F5);
        c.drawLine(bx + s * 0.12f, cy + s * 0.02f,
                px + s * 0.14f, cy + s * 0.15f, pFill);
        c.drawLine(bx - s * 0.12f, cy + s * 0.02f,
                px - s * 0.14f, cy + s * 0.15f, pFill);
        pFill.setStyle(Paint.Style.FILL);

        // 托盘和长面包
        pFill.setColor(0xFF90A4AE);
        c.drawRoundRect(new RectF(px - s * 0.16f, cy + s * 0.14f,
                px + s * 0.16f, cy + s * 0.21f), s * 0.03f, s * 0.03f, pFill);
        pFill.setColor(0xFFCFD8DC);
        c.drawRoundRect(new RectF(px - s * 0.145f, cy + s * 0.135f,
                px + s * 0.145f, cy + s * 0.175f), s * 0.015f, s * 0.015f, pFill);
        drawBread(c, px, cy + s * 0.07f, s * 0.30f);

        // 两只手托着托盘
        pFill.setStyle(Paint.Style.FILL);
        pFill.setAlpha(255);
        pFill.setColor(0xFFFFCCBC);
        c.drawCircle(px - s * 0.14f, cy + s * 0.17f, s * 0.050f, pFill);
        c.drawCircle(px + s * 0.14f, cy + s * 0.17f, s * 0.050f, pFill);
    }

    private void drawIconExcavator(Canvas c, float cx, float cy, float s) {
        pFill.setStyle(Paint.Style.FILL);
        pFill.setAlpha(255);
        pFill.setColor(0xFFFBC02D);
        c.drawRoundRect(new RectF(cx - s * 0.38f, cy + s * 0.16f,
                cx + s * 0.20f, cy + s * 0.36f), s * 0.08f, s * 0.08f, pFill);
        pFill.setColor(0xFFF57F17);
        c.drawRoundRect(new RectF(cx - s * 0.30f, cy - s * 0.10f,
                cx + s * 0.14f, cy + s * 0.20f), s * 0.05f, s * 0.05f, pFill);
        pFill.setColor(0xFFBBDEFB);
        c.drawRoundRect(new RectF(cx - s * 0.24f, cy - s * 0.30f,
                cx - s * 0.02f, cy - s * 0.08f), s * 0.04f, s * 0.04f, pFill);
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.075f);
        pFill.setColor(0xFFF9A825);
        c.drawLine(cx + s * 0.10f, cy - s * 0.02f,
                cx + s * 0.28f, cy - s * 0.26f, pFill);
        c.drawLine(cx + s * 0.28f, cy - s * 0.26f,
                cx + s * 0.40f, cy + s * 0.02f, pFill);
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFFF9A825);
        Path bucket = new Path();
        bucket.moveTo(cx + s * 0.32f, cy + s * 0.02f);
        bucket.lineTo(cx + s * 0.46f, cy + s * 0.06f);
        bucket.lineTo(cx + s * 0.42f, cy + s * 0.22f);
        bucket.lineTo(cx + s * 0.28f, cy + s * 0.16f);
        bucket.close();
        c.drawPath(bucket, pFill);
        pFill.setColor(0xFF5D4037);
        for (int i = 0; i < 4; i++) {
            c.drawCircle(cx - s * 0.30f + i * s * 0.14f, cy + s * 0.33f,
                    s * 0.045f, pFill);
        }
    }

    private void drawIconCourier(Canvas c, float cx, float cy, float s) {
        pFill.setStyle(Paint.Style.FILL);
        pFill.setAlpha(255);
        pFill.setShader(null);

        pFill.setColor(0x33000000);
        c.drawOval(new RectF(cx - s * 0.48f, cy + s * 0.34f,
                cx + s * 0.46f, cy + s * 0.44f), pFill);

        // ===== 左边：蓝色三轮快递车 =====
        // 车斗
        pFill.setColor(0xFF1976D2);
        c.drawRoundRect(new RectF(cx - s * 0.47f, cy - s * 0.04f,
                cx - s * 0.10f, cy + s * 0.22f), s * 0.03f, s * 0.03f, pFill);
        pFill.setColor(0xFFFFA726);
        c.drawRect(cx - s * 0.46f, cy + s * 0.02f,
                cx - s * 0.11f, cy + s * 0.06f, pFill);
        // 车斗上的白色快递箱图案
        pFill.setColor(0xFFE3F2FD);
        c.drawRoundRect(new RectF(cx - s * 0.38f, cy + s * 0.09f,
                cx - s * 0.22f, cy + s * 0.19f), s * 0.012f, s * 0.012f, pFill);
        pFill.setColor(0xFF90A4AE);
        c.drawRect(cx - s * 0.305f, cy + s * 0.09f,
                cx - s * 0.29f, cy + s * 0.19f, pFill);
        c.drawRect(cx - s * 0.38f, cy + s * 0.13f,
                cx - s * 0.22f, cy + s * 0.15f, pFill);
        // 车斗里堆着的包裹
        pFill.setColor(0xFF8D6E63);
        c.drawRect(cx - s * 0.43f, cy - s * 0.12f,
                cx - s * 0.33f, cy - s * 0.03f, pFill);
        c.drawRect(cx - s * 0.30f, cy - s * 0.15f,
                cx - s * 0.18f, cy - s * 0.04f, pFill);
        pFill.setColor(0xFFD7CCC8);
        c.drawRect(cx - s * 0.38f, cy - s * 0.12f,
                cx - s * 0.36f, cy - s * 0.03f, pFill);
        c.drawRect(cx - s * 0.24f, cy - s * 0.15f,
                cx - s * 0.22f, cy - s * 0.04f, pFill);

        // 车头、车把
        pFill.setColor(0xFF0D47A1);
        c.drawRoundRect(new RectF(cx - s * 0.49f, cy - s * 0.10f,
                cx - s * 0.42f, cy + s * 0.12f), s * 0.02f, s * 0.02f, pFill);
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.020f);
        pFill.setColor(0xFF37474F);
        c.drawLine(cx - s * 0.455f, cy - s * 0.10f,
                cx - s * 0.455f, cy - s * 0.18f, pFill);
        c.drawLine(cx - s * 0.49f, cy - s * 0.18f,
                cx - s * 0.41f, cy - s * 0.18f, pFill);
        c.drawLine(cx - s * 0.455f, cy - s * 0.10f,
                cx - s * 0.43f, cy + s * 0.22f, pFill);
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFFFFEE58);
        c.drawCircle(cx - s * 0.47f, cy - s * 0.04f, s * 0.018f, pFill);

        // 三个轮子：前轮 + 两个后轮
        pFill.setColor(0xFF263238);
        c.drawCircle(cx - s * 0.43f, cy + s * 0.27f, s * 0.050f, pFill);
        c.drawCircle(cx - s * 0.24f, cy + s * 0.28f, s * 0.050f, pFill);
        c.drawCircle(cx - s * 0.12f, cy + s * 0.33f, s * 0.045f, pFill);
        pFill.setColor(0xFFB0BEC5);
        c.drawCircle(cx - s * 0.43f, cy + s * 0.27f, s * 0.020f, pFill);
        c.drawCircle(cx - s * 0.24f, cy + s * 0.28f, s * 0.020f, pFill);
        c.drawCircle(cx - s * 0.12f, cy + s * 0.33f, s * 0.018f, pFill);

        // ===== 右边：站在快递车旁、抱着快递的快递员 =====
        // 腿和鞋
        pFill.setColor(0xFF0D47A1);
        c.drawRoundRect(new RectF(cx + s * 0.12f, cy + s * 0.12f,
                cx + s * 0.21f, cy + s * 0.35f), s * 0.02f, s * 0.02f, pFill);
        c.drawRoundRect(new RectF(cx + s * 0.25f, cy + s * 0.12f,
                cx + s * 0.34f, cy + s * 0.35f), s * 0.02f, s * 0.02f, pFill);
        pFill.setColor(0xFF263238);
        c.drawRoundRect(new RectF(cx + s * 0.09f, cy + s * 0.33f,
                cx + s * 0.22f, cy + s * 0.39f), s * 0.02f, s * 0.02f, pFill);
        c.drawRoundRect(new RectF(cx + s * 0.24f, cy + s * 0.33f,
                cx + s * 0.37f, cy + s * 0.39f), s * 0.02f, s * 0.02f, pFill);

        // 蓝制服 + 橙色马甲
        pFill.setColor(0xFF1976D2);
        c.drawRoundRect(new RectF(cx + s * 0.06f, cy - s * 0.05f,
                cx + s * 0.40f, cy + s * 0.35f), s * 0.06f, s * 0.06f, pFill);
        pFill.setColor(0xFFFFA726);
        c.drawRoundRect(new RectF(cx + s * 0.07f, cy + s * 0.00f,
                cx + s * 0.39f, cy + s * 0.16f), s * 0.03f, s * 0.03f, pFill);
        pFill.setColor(0xFFFFF3C4);
        c.drawRect(cx + s * 0.10f, cy + s * 0.06f,
                cx + s * 0.36f, cy + s * 0.09f, pFill);

        // 脸
        pFill.setColor(0xFFFFCCBC);
        c.drawCircle(cx + s * 0.23f, cy - s * 0.22f, s * 0.13f, pFill);
        pFill.setColor(0xFFEF9A9A);
        c.drawCircle(cx + s * 0.16f, cy - s * 0.19f, s * 0.024f, pFill);
        c.drawCircle(cx + s * 0.30f, cy - s * 0.19f, s * 0.024f, pFill);

        // 蓝色帽子和橙色帽徽
        pFill.setColor(0xFF1565C0);
        c.drawArc(new RectF(cx + s * 0.09f, cy - s * 0.43f,
                cx + s * 0.37f, cy - s * 0.12f), 180f, 180f, true, pFill);
        c.drawRoundRect(new RectF(cx + s * 0.07f, cy - s * 0.28f,
                cx + s * 0.39f, cy - s * 0.22f), s * 0.025f, s * 0.025f, pFill);
        pFill.setColor(0xFFFFA726);
        c.drawCircle(cx + s * 0.23f, cy - s * 0.34f, s * 0.032f, pFill);

        pFill.setColor(0xFF3E2723);
        c.drawCircle(cx + s * 0.18f, cy - s * 0.21f, s * 0.016f, pFill);
        c.drawCircle(cx + s * 0.28f, cy - s * 0.21f, s * 0.016f, pFill);
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.018f);
        c.drawArc(new RectF(cx + s * 0.16f, cy - s * 0.18f,
                cx + s * 0.30f, cy - s * 0.09f), 10f, 160f, false, pFill);
        pFill.setStyle(Paint.Style.FILL);

        // 双臂抱住快递箱
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.085f);
        pFill.setColor(0xFF1976D2);
        c.drawLine(cx + s * 0.10f, cy + s * 0.01f,
                cx + s * 0.04f, cy + s * 0.17f, pFill);
        c.drawLine(cx + s * 0.36f, cy + s * 0.01f,
                cx + s * 0.42f, cy + s * 0.17f, pFill);
        pFill.setStyle(Paint.Style.FILL);

        pFill.setColor(0xFF8D6E63);
        c.drawRoundRect(new RectF(cx + s * 0.02f, cy + s * 0.10f,
                cx + s * 0.44f, cy + s * 0.38f), s * 0.03f, s * 0.03f, pFill);
        pFill.setColor(0xFFA97C50);
        c.drawRect(cx + s * 0.04f, cy + s * 0.12f,
                cx + s * 0.42f, cy + s * 0.19f, pFill);
        pFill.setColor(0xFFD7CCC8);
        c.drawRect(cx + s * 0.205f, cy + s * 0.11f,
                cx + s * 0.265f, cy + s * 0.37f, pFill);
        c.drawRect(cx + s * 0.04f, cy + s * 0.23f,
                cx + s * 0.42f, cy + s * 0.27f, pFill);

        // 双手扶着箱子两侧
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFFFFCCBC);
        c.drawCircle(cx + s * 0.04f, cy + s * 0.17f, s * 0.050f, pFill);
        c.drawCircle(cx + s * 0.42f, cy + s * 0.17f, s * 0.050f, pFill);
    }

    /**
     * 数一数里的“鸡蛋”：系统 emoji 自带斑点，用户不需要；画成光滑的淡米色鸡蛋，
     * 只在左上留一点柔和反光。
     */
    private void drawEgg(Canvas c, float cx, float cy, float cell) {
        float w = cell * 0.68f;
        float h = cell * 0.86f;
        Path egg = new Path();
        // 上端明显收窄、下端更宽更圆，才是大家熟悉的鸡蛋轮廓
        egg.moveTo(cx, cy - h * 0.54f);
        egg.cubicTo(cx + w * 0.24f, cy - h * 0.54f,
                cx + w * 0.46f, cy - h * 0.24f, cx + w * 0.47f, cy + h * 0.06f);
        egg.cubicTo(cx + w * 0.48f, cy + h * 0.38f,
                cx + w * 0.28f, cy + h * 0.54f, cx, cy + h * 0.54f);
        egg.cubicTo(cx - w * 0.28f, cy + h * 0.54f,
                cx - w * 0.48f, cy + h * 0.38f, cx - w * 0.47f, cy + h * 0.06f);
        egg.cubicTo(cx - w * 0.46f, cy - h * 0.24f,
                cx - w * 0.24f, cy - h * 0.54f, cx, cy - h * 0.54f);
        egg.close();

        pFill.setAlpha(255);
        pFill.setStyle(Paint.Style.FILL);
        int[] shell = {0xFFFFECC0, 0xFFE8C079, 0xFFC88A45};
        float[] shellStops = {0f, 0.55f, 1f};
        pFill.setShader(new LinearGradient(cx - w * 0.35f, cy - h * 0.45f,
                cx + w * 0.35f, cy + h * 0.45f,
                shell, shellStops, Shader.TileMode.CLAMP));
        c.drawPath(egg, pFill);
        pFill.setShader(null);
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(cell * 0.018f);
        pFill.setColor(0xFFB27B3C);
        c.drawPath(egg, pFill);
        pFill.setStyle(Paint.Style.FILL);

        // 左上柔和反光，没有斑点
        pFill.setColor(0x77FFF1C8);
        c.drawOval(new RectF(cx - w * 0.30f, cy - h * 0.32f,
                cx - w * 0.05f, cy - h * 0.12f), pFill);
    }

    /**
     * 数一数里的“面包”：按用户参考图画成饱满的长条面包——金黄渐变、
     * 四道斜切口露出浅黄面包芯，斜着摆放，右下有柔和阴影。
     */
    private void drawBread(Canvas c, float cx, float cy, float cell) {
        float w = cell * 1.02f;
        float h = cell * 0.58f;
        Path loaf = new Path();
        loaf.addOval(new RectF(-w / 2f, -h / 2f, w / 2f, h / 2f), Path.Direction.CW);

        c.save();
        c.rotate(-26f, cx, cy);
        c.translate(cx, cy);

        // 柔和阴影
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0x3B000000);
        c.save();
        c.translate(0f, h * 0.10f);
        c.drawPath(loaf, pFill);
        c.restore();

        // 面包主体：左下亮黄、右上焦糖色的渐变
        pFill.setAlpha(255);   // 阴影是半透明的，画主体前要恢复不透明
        int[] colors = {0xFFFFD27A, 0xFFE89A3C, 0xFFB45A1E};
        float[] stops = {0f, 0.55f, 1f};
        pFill.setShader(new LinearGradient(-w / 2f, h / 2f, w / 2f, -h / 2f,
                colors, stops, Shader.TileMode.CLAMP));
        c.drawPath(loaf, pFill);
        pFill.setShader(null);
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(h * 0.035f);
        pFill.setColor(0xFF9A5A1C);
        c.drawPath(loaf, pFill);
        pFill.setStyle(Paint.Style.FILL);

        c.save();
        c.clipPath(loaf);

        // 右上方的焦糖色阴影，参考图里右端颜色更深
        pFill.setColor(0x2E7A2F00);
        c.drawOval(new RectF(w * 0.10f, -h * 0.52f, w * 0.54f, h * 0.20f), pFill);

        // 左下方的高光，让面包看起来松软
        pFill.setColor(0x55FFF1B8);
        c.drawOval(new RectF(-w * 0.44f, h * 0.04f, -w * 0.06f, h * 0.44f), pFill);
        Path gloss = new Path();
        gloss.moveTo(-w * 0.42f, h * 0.22f);
        gloss.quadTo(-w * 0.10f, h * 0.42f, w * 0.28f, h * 0.27f);
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(h * 0.045f);
        pFill.setColor(0x66FFF6C8);
        c.drawPath(gloss, pFill);
        pFill.setStyle(Paint.Style.FILL);

        // 三道小沟：沿面包短轴（垂直于长轴），深色细沟 + 一点浅色反光
        float[] xs = {-0.24f, 0f, 0.24f};
        float cutH = h * 0.72f;
        float bow = h * 0.05f;
        pFill.setStrokeCap(Paint.Cap.ROUND);
        for (int i = 0; i < xs.length; i++) {
            float px = xs[i] * w;
            float yT = -cutH * 0.5f;
            float yB = cutH * 0.5f;
            Path groove = new Path();
            groove.moveTo(px - bow, yT);
            groove.quadTo(px + bow, 0f, px - bow, yB);
            pFill.setStyle(Paint.Style.STROKE);
            pFill.setStrokeWidth(h * 0.06f);
            pFill.setColor(0xFF8A4A18);
            c.drawPath(groove, pFill);

            Path shine = new Path();
            shine.moveTo(px - bow - h * 0.025f, yT + h * 0.03f);
            shine.quadTo(px + bow - h * 0.025f, 0f,
                    px - bow - h * 0.025f, yB - h * 0.03f);
            pFill.setStrokeWidth(h * 0.025f);
            pFill.setColor(0x99FFE3A0);
            c.drawPath(shine, pFill);
        }
        pFill.setStrokeCap(Paint.Cap.BUTT);
        pFill.setStyle(Paint.Style.FILL);
        c.restore();  // 结束裁剪
        c.restore();  // 结束旋转/平移
    }

    /**
     * 数一数里的“三角形”：按参考图画成银色托盘里的黄绿色带孔三角奶酪。
     * 仍然是三角形，但不再用通用奶酪 emoji，孩子能认出是图里那种三角奶酪。
     */
    private void drawTriangleCheese(Canvas c, float cx, float cy, float cell) {
        float s = cell * 0.94f;

        // 银色托盘：带一点阴影，圆角三角形
        float trayTop = cy - s * 0.45f;
        float trayBot = cy + s * 0.39f;
        float trayHalf = s * 0.45f;
        Path tray = new Path();
        roundedTriangle(tray, cx, trayTop, cx + trayHalf, trayBot,
                cx - trayHalf, trayBot, s * 0.15f);
        pFill.setColor(0x33000000);
        c.save();
        c.translate(0f, s * 0.045f);
        c.drawPath(tray, pFill);
        c.restore();
        pFill.setColor(0xFFECEFF1);
        c.drawPath(tray, pFill);
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.035f);
        pFill.setColor(0xFFBDBDBD);
        c.drawPath(tray, pFill);
        pFill.setStyle(Paint.Style.FILL);

        // 透明内托的一圈亮边
        float rimTop = cy - s * 0.37f;
        float rimBot = cy + s * 0.31f;
        float rimHalf = s * 0.37f;
        Path rim = new Path();
        roundedTriangle(rim, cx, rimTop, cx + rimHalf, rimBot,
                cx - rimHalf, rimBot, s * 0.12f);
        pFill.setColor(0xFFF8F9FA);
        c.drawPath(rim, pFill);
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.026f);
        pFill.setColor(0xFFE0E0E0);
        c.drawPath(rim, pFill);
        pFill.setStyle(Paint.Style.FILL);

        // 黄绿色三角奶酪本体
        float cheeseTop = cy - s * 0.29f;
        float cheeseBot = cy + s * 0.23f;
        float cheeseHalf = s * 0.30f;
        Path cheese = new Path();
        roundedTriangle(cheese, cx, cheeseTop, cx + cheeseHalf, cheeseBot,
                cx - cheeseHalf, cheeseBot, s * 0.10f);
        pFill.setShader(new LinearGradient(cx, cheeseTop, cx, cheeseBot,
                0xFFDEE36F, 0xFFAEBF3F, Shader.TileMode.CLAMP));
        c.drawPath(cheese, pFill);
        pFill.setShader(null);
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.022f);
        pFill.setColor(0xFF8D9B31);
        c.drawPath(cheese, pFill);
        pFill.setStyle(Paint.Style.FILL);

        // 奶酪孔：位置按参考图分布，边缘加一点浅色反光
        float[][] holes = {
                { 0.00f, -0.14f, 0.045f},
                {-0.13f, -0.04f, 0.047f},
                { 0.13f, -0.05f, 0.049f},
                {-0.04f,  0.06f, 0.058f},
                { 0.11f,  0.07f, 0.050f},
                {-0.15f,  0.16f, 0.049f},
                { 0.04f,  0.17f, 0.047f},
        };
        for (int i = 0; i < holes.length; i++) {
            float hx = cx + holes[i][0] * s;
            float hy = cy + holes[i][1] * s;
            float hr = holes[i][2] * s;
            pFill.setColor(0xFF7F8D2B);
            c.drawCircle(hx, hy, hr, pFill);
            pFill.setColor(0x664F5B18);
            c.drawCircle(hx - hr * 0.25f, hy - hr * 0.28f, hr * 0.42f, pFill);
        }
    }

    /** 画圆角三角形：沿 A→B→C→A 走，三个顶点用二次曲线磨圆。 */
    private void roundedTriangle(Path path,
                                 float ax, float ay,
                                 float bx, float by,
                                 float cx, float cy,
                                 float radius) {
        float[] aIn = towards(ax, ay, cx, cy, radius);
        float[] aOut = towards(ax, ay, bx, by, radius);
        float[] bIn = towards(bx, by, ax, ay, radius);
        float[] bOut = towards(bx, by, cx, cy, radius);
        float[] cIn = towards(cx, cy, bx, by, radius);
        float[] cOut = towards(cx, cy, ax, ay, radius);
        path.reset();
        path.moveTo(aOut[0], aOut[1]);
        path.lineTo(bIn[0], bIn[1]);
        path.quadTo(bx, by, bOut[0], bOut[1]);
        path.lineTo(cIn[0], cIn[1]);
        path.quadTo(cx, cy, cOut[0], cOut[1]);
        path.lineTo(aIn[0], aIn[1]);
        path.quadTo(ax, ay, aOut[0], aOut[1]);
        path.close();
    }

    /** 从 (x,y) 朝 (tx,ty) 走 distance，返回落点。 */
    private float[] towards(float x, float y, float tx, float ty, float distance) {
        float dx = tx - x;
        float dy = ty - y;
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        if (len < 0.001f) return new float[]{x, y};
        return new float[]{x + dx / len * distance, y + dy / len * distance};
    }

    /**
     * 飞蛾没有 Unicode emoji，用 Canvas 画一只：灰褐色身体 + 两对翅膀 + 触角。
     * 比 🌙🦋 直观得多，孩子能一眼认出是蛾子。
     */
    private void drawMoth(Canvas c, float cx, float cy, float s) {
        // 触角
        pFill.setStrokeWidth(s * 0.022f);
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setColor(0xFF6D4C41);
        c.drawLine(cx - s * 0.04f, cy - s * 0.22f, cx - s * 0.20f, cy - s * 0.42f, pFill);
        c.drawLine(cx + s * 0.04f, cy - s * 0.22f, cx + s * 0.20f, cy - s * 0.42f, pFill);
        pFill.setStyle(Paint.Style.FILL);

        // 下翅（小，在后面）
        pFill.setColor(0xFFA1887F);
        c.drawOval(cx - s * 0.42f, cy - s * 0.02f, cx - s * 0.10f, cy + s * 0.30f, pFill);
        c.drawOval(cx + s * 0.10f, cy - s * 0.02f, cx + s * 0.42f, cy + s * 0.30f, pFill);

        // 上翅（大）
        pFill.setColor(0xFF8D6E63);
        c.drawOval(cx - s * 0.46f, cy - s * 0.32f, cx - s * 0.06f, cy + s * 0.10f, pFill);
        c.drawOval(cx + s * 0.06f, cy - s * 0.32f, cx + s * 0.46f, cy + s * 0.10f, pFill);

        // 翅膀上的眼斑（蛾子的典型特征，和蝴蝶区分开）
        pFill.setColor(0xFFD7CCC8);
        c.drawCircle(cx - s * 0.28f, cy - s * 0.12f, s * 0.075f, pFill);
        c.drawCircle(cx + s * 0.28f, cy - s * 0.12f, s * 0.075f, pFill);
        pFill.setColor(0xFF5D4037);
        c.drawCircle(cx - s * 0.28f, cy - s * 0.12f, s * 0.032f, pFill);
        c.drawCircle(cx + s * 0.28f, cy - s * 0.12f, s * 0.032f, pFill);

        // 身体
        pFill.setColor(0xFF6D4C41);
        c.drawOval(cx - s * 0.075f, cy - s * 0.26f, cx + s * 0.075f, cy + s * 0.34f, pFill);
        pFill.setColor(0xFF4E342E);
        c.drawCircle(cx, cy - s * 0.26f, s * 0.085f, pFill);
    }

    // ------------------------------------------------ 认数字答对：比喻物手绘图

    /** 答对后整屏展示：数字→大数字+比喻物，颜色→色块+实物；下方配文字。 */
    private void drawShapeReveal(Canvas c, float top, float bottom) {
        int w = getWidth();
        float pad = dp(16);
        RectF r = new RectF(pad, top, w - pad, bottom);
        drawCard(c, r, 0xFFFFFFFF);

        float cx = r.centerX();
        float ch = r.height();
        float box = Math.min(r.width() * 0.72f, ch * 0.58f);
        String label;

        if (showShape > 0) {
            // 认数字：上方大数字，中间比喻物图片
            pText.setColor(0xFF1565C0);
            pText.setTextSize(Math.min(r.width(), ch) * 0.17f);
            drawNumLabel(c, showShape, cx, r.top + ch * 0.17f,
                    Math.min(r.width(), ch) * 0.17f, 0xFF1565C0);
            drawImg(c, "sh" + showShape, cx, r.top + ch * 0.54f, box, box);
            label = (showShape >= 1 && showShape <= 10)
                    ? NUMBER_SHAPES[showShape - 1] : "";
        } else {
            // 认颜色：上方目标色的圆点，中间实物图片
            int ci = -showShape - 1;   // 颜色下标 0~5
            if (ci < 0 || ci >= COLORS.length) {
                return;
            }
            float rad = Math.min(r.width(), ch) * 0.07f;
            pFill.setStyle(Paint.Style.FILL);
            pFill.setAlpha(255);
            pFill.setColor(COLORS[ci]);
            c.drawCircle(cx, r.top + ch * 0.14f, rad, pFill);
            pFill.setStyle(Paint.Style.STROKE);
            pFill.setStrokeWidth(dp(3));
            pFill.setColor(0xFFBDBDBD);
            c.drawCircle(cx, r.top + ch * 0.14f, rad, pFill);
            pFill.setStyle(Paint.Style.FILL);
            pFill.setColor(0x40FFFFFF);
            c.drawCircle(cx - rad * 0.30f, r.top + ch * 0.14f - rad * 0.30f,
                    rad * 0.24f, pFill);
            drawImg(c, "col" + ci, cx, r.top + ch * 0.54f, box, box);
            label = COLOR_THINGS[ci];
        }

        pText.setColor(0xFF2E7D32);
        pText.setTextSize(Math.min(r.width(), ch) * 0.085f);
        drawCenter(c, label, cx, r.bottom - ch * 0.10f);
    }

    /** 画大数字：1 和 10 里的 1 用纯竖线，避免字体的斜撇被看成 7。 */
    private void drawNumLabel(Canvas c, int num, float cx, float cy, float size, int color) {
        if (num == 1) {
            drawPlainOne(c, cx, cy, size, color);
        } else if (num == 10) {
            // "1" + "0" 并排，整体居中；0 用空心椭圆手绘，避免字体渲染变形
            float oneW = size * 0.16f;
            float zeroW = size * 0.56f;
            float gap = size * 0.14f;
            float total = oneW + gap + zeroW;
            float left = cx - total / 2f;
            drawPlainOne(c, left + oneW / 2f, cy, size, color);
            drawPlainZero(c, left + oneW + gap + zeroW / 2f, cy, size, color);
        } else {
            pText.setColor(color);
            drawCenter(c, String.valueOf(num), cx, cy);
        }
    }

    /** 没有顶部斜撇的数字 1：一根笔直竖线 + 极短的底部小横（印刷体 1 的脚）。 */
    private void drawPlainOne(Canvas c, float cx, float cy, float size, int color) {
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(color);
        float h = size * 0.74f;
        float bw = size * 0.16f;
        float top = cy - h / 2f;
        float bot = cy + h / 2f;
        c.drawRect(cx - bw / 2f, top, cx + bw / 2f, bot, pFill);
        // 底部小横只比竖线略宽一点，不形成任何向左的突出
        c.drawRect(cx - bw * 0.62f, bot - bw * 0.20f,
                cx + bw * 0.62f, bot, pFill);
    }

    /** 手写空心 0：空心椭圆，配合无斜撇的 1 组成 10。 */
    private void drawPlainZero(Canvas c, float cx, float cy, float size, int color) {
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(size * 0.13f);
        pFill.setColor(color);
        float w = size * 0.56f;
        float h = size * 0.74f;
        c.drawOval(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f, pFill);
        pFill.setStyle(Paint.Style.FILL);
    }

    private void drawShapeObject(Canvas c, int d, float cx, float cy, float s) {
        switch (d) {
            case 1:  drawPencil(c, cx, cy, s); break;
            case 2:  drawDuck(c, cx, cy, s); break;
            case 3:  drawEar(c, cx, cy, s); break;
            case 4:  drawFlag(c, cx, cy, s); break;
            case 5:  drawHook(c, cx, cy, s); break;
            case 6:  drawWhistle(c, cx, cy, s); break;
            case 7:  drawSickle(c, cx, cy, s); break;
            case 8:  drawGourd(c, cx, cy, s); break;
            case 9:  drawSpoon(c, cx, cy, s); break;
            case 10: drawChopsticksEgg(c, cx, cy, s); break;
            default: break;
        }
    }

    /** 认颜色答对时的实物：0苹果 1香蕉 2天空 3树叶 4葡萄 5橙子 */
    private void drawColorObject(Canvas c, int i, float cx, float cy, float s) {
        switch (i) {
            case 0:  drawApple(c, cx, cy, s); break;
            case 1:  drawBanana(c, cx, cy, s); break;
            case 2:  drawSky(c, cx, cy, s); break;
            case 3:  drawLeaf(c, cx, cy, s); break;
            case 4:  drawGrapes(c, cx, cy, s); break;
            case 5:  drawOrange(c, cx, cy, s); break;
            default: break;
        }
    }

    private void drawApple(Canvas c, float cx, float cy, float s) {
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFFE53935);
        c.drawCircle(cx - s * 0.20f, cy + s * 0.06f, s * 0.30f, pFill);
        c.drawCircle(cx + s * 0.20f, cy + s * 0.06f, s * 0.30f, pFill);
        pFill.setColor(0xFFEF9A9A);
        c.drawCircle(cx - s * 0.28f, cy - s * 0.06f, s * 0.07f, pFill);
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.05f);
        pFill.setColor(0xFF8D6E63);
        c.drawLine(cx, cy - s * 0.16f, cx + s * 0.04f, cy - s * 0.42f, pFill);
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFF43A047);
        Path leaf = new Path();
        leaf.moveTo(cx + s * 0.04f, cy - s * 0.36f);
        leaf.quadTo(cx + s * 0.34f, cy - s * 0.54f, cx + s * 0.40f, cy - s * 0.30f);
        leaf.quadTo(cx + s * 0.20f, cy - s * 0.24f, cx + s * 0.04f, cy - s * 0.36f);
        c.drawPath(leaf, pFill);
    }

    private void drawBanana(Canvas c, float cx, float cy, float s) {
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFFFDD835);
        Path b = new Path();
        b.moveTo(cx - s * 0.44f, cy - s * 0.30f);
        b.quadTo(cx - s * 0.30f, cy + s * 0.44f, cx + s * 0.20f, cy + s * 0.40f);
        b.quadTo(cx + s * 0.46f, cy + s * 0.34f, cx + s * 0.50f, cy + s * 0.06f);
        b.quadTo(cx + s * 0.30f, cy + s * 0.34f, cx + s * 0.12f, cy + s * 0.22f);
        b.quadTo(cx - s * 0.20f, cy + s * 0.10f, cx - s * 0.26f, cy - s * 0.34f);
        b.close();
        c.drawPath(b, pFill);
        pFill.setColor(0xFF8D6E63);
        c.drawCircle(cx - s * 0.44f, cy - s * 0.30f, s * 0.05f, pFill);
        c.drawCircle(cx + s * 0.49f, cy + s * 0.07f, s * 0.05f, pFill);
        pFill.setColor(0xFFFFF59D);
        c.drawLine(cx - s * 0.30f, cy - s * 0.14f, cx + s * 0.10f, cy + s * 0.16f, pFill);
    }

    private void drawSky(Canvas c, float cx, float cy, float s) {
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFF1E88E5);
        RectF sky = new RectF(cx - s * 0.50f, cy - s * 0.44f,
                cx + s * 0.50f, cy + s * 0.44f);
        c.drawRoundRect(sky, s * 0.10f, s * 0.10f, pFill);
        // 太阳
        pFill.setColor(0xFFFFD54F);
        c.drawCircle(cx + s * 0.30f, cy - s * 0.22f, s * 0.13f, pFill);
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.025f);
        for (int k = 0; k < 8; k++) {
            double a = k * Math.PI / 4;
            c.drawLine(cx + s * 0.30f + (float) Math.cos(a) * s * 0.17f,
                    cy - s * 0.22f + (float) Math.sin(a) * s * 0.17f,
                    cx + s * 0.30f + (float) Math.cos(a) * s * 0.23f,
                    cy - s * 0.22f + (float) Math.sin(a) * s * 0.23f, pFill);
        }
        // 云朵
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFFFFFFFF);
        c.drawCircle(cx - s * 0.20f, cy + s * 0.06f, s * 0.13f, pFill);
        c.drawCircle(cx - s * 0.02f, cy + s * 0.02f, s * 0.17f, pFill);
        c.drawCircle(cx + s * 0.18f, cy + s * 0.08f, s * 0.12f, pFill);
        c.drawRect(cx - s * 0.22f, cy + s * 0.06f, cx + s * 0.20f, cy + s * 0.20f, pFill);
    }

    private void drawLeaf(Canvas c, float cx, float cy, float s) {
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFF43A047);
        Path l = new Path();
        l.moveTo(cx - s * 0.42f, cy + s * 0.40f);
        l.quadTo(cx - s * 0.46f, cy - s * 0.30f, cx + s * 0.42f, cy - s * 0.42f);
        l.quadTo(cx + s * 0.44f, cy + s * 0.34f, cx - s * 0.42f, cy + s * 0.40f);
        c.drawPath(l, pFill);
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.028f);
        pFill.setColor(0xFF1B5E20);
        c.drawLine(cx - s * 0.40f, cy + s * 0.38f, cx + s * 0.38f, cy - s * 0.38f, pFill);
        c.drawLine(cx - s * 0.12f, cy + s * 0.12f, cx - s * 0.20f, cy - s * 0.20f, pFill);
        c.drawLine(cx + s * 0.10f, cy - s * 0.10f, cx + s * 0.16f, cy - s * 0.34f, pFill);
        pFill.setStyle(Paint.Style.FILL);
    }

    private void drawGrapes(Canvas c, float cx, float cy, float s) {
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFF8E24AA);
        float[][] pts = {
                {-0.24f, -0.10f}, {0.24f, -0.10f},
                {-0.36f, 0.14f}, {0f, 0.10f}, {0.36f, 0.14f},
                {-0.18f, 0.36f}, {0.18f, 0.36f}, {0f, 0.52f},
        };
        for (int k = 0; k < pts.length; k++) {
            c.drawCircle(cx + s * pts[k][0], cy + s * pts[k][1], s * 0.18f, pFill);
        }
        pFill.setColor(0xFFCE93D8);
        c.drawCircle(cx - s * 0.30f, cy - s * 0.02f, s * 0.05f, pFill);
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.045f);
        pFill.setColor(0xFF8D6E63);
        c.drawLine(cx, cy - s * 0.22f, cx, cy - s * 0.46f, pFill);
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFF43A047);
        Path leaf = new Path();
        leaf.moveTo(cx, cy - s * 0.40f);
        leaf.quadTo(cx + s * 0.30f, cy - s * 0.60f, cx + s * 0.36f, cy - s * 0.36f);
        leaf.quadTo(cx + s * 0.18f, cy - s * 0.30f, cx, cy - s * 0.40f);
        c.drawPath(leaf, pFill);
    }

    private void drawOrange(Canvas c, float cx, float cy, float s) {
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFFFB8C00);
        c.drawCircle(cx, cy + s * 0.06f, s * 0.40f, pFill);
        pFill.setColor(0xFFFFB74D);
        c.drawCircle(cx - s * 0.16f, cy - s * 0.08f, s * 0.08f, pFill);
        pFill.setColor(0xFF8D6E63);
        c.drawRect(cx - s * 0.025f, cy - s * 0.44f,
                cx + s * 0.025f, cy - s * 0.32f, pFill);
        pFill.setColor(0xFF43A047);
        Path leaf = new Path();
        leaf.moveTo(cx + s * 0.02f, cy - s * 0.40f);
        leaf.quadTo(cx + s * 0.30f, cy - s * 0.58f, cx + s * 0.38f, cy - s * 0.36f);
        leaf.quadTo(cx + s * 0.20f, cy - s * 0.30f, cx + s * 0.02f, cy - s * 0.40f);
        c.drawPath(leaf, pFill);
    }

    // 每个物品都用「数字本身的笔画结构」造型，让宝宝一眼看出它像哪个数字。

    private void drawPencil(Canvas c, float cx, float cy, float s) {
        pFill.setStyle(Paint.Style.FILL);
        // 竖直的细长笔身 —— 一根竖线就是「1」
        pFill.setColor(0xFFFFC107);
        c.drawRect(cx - s * 0.10f, cy - s * 0.30f, cx + s * 0.10f, cy + s * 0.22f, pFill);
        pFill.setColor(0xFFFF8F00);
        c.drawRect(cx - s * 0.10f, cy - s * 0.30f, cx + s * 0.10f, cy - s * 0.08f, pFill);
        pFill.setColor(0xFFB0BEC5);
        c.drawRect(cx - s * 0.10f, cy - s * 0.34f, cx + s * 0.10f, cy - s * 0.30f, pFill);
        pFill.setColor(0xFFF48FB1);
        c.drawRect(cx - s * 0.10f, cy - s * 0.46f, cx + s * 0.10f, cy - s * 0.34f, pFill);
        pFill.setColor(0xFFFFE0B2);
        Path tip = new Path();
        tip.moveTo(cx - s * 0.10f, cy + s * 0.22f);
        tip.lineTo(cx + s * 0.10f, cy + s * 0.22f);
        tip.lineTo(cx, cy + s * 0.46f);
        tip.close();
        c.drawPath(tip, pFill);
        pFill.setColor(0xFF37474F);
        c.drawCircle(cx, cy + s * 0.43f, s * 0.035f, pFill);
    }

    private void drawDuck(Canvas c, float cx, float cy, float s) {
        // 粗笔画勾出「2」：上弯 → 斜下 → 底横，鸭头落在起笔处
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.20f);
        pFill.setStrokeCap(Paint.Cap.ROUND);
        pFill.setStrokeJoin(Paint.Join.ROUND);
        pFill.setColor(0xFFFFD54F);
        Path body = new Path();
        body.moveTo(cx - s * 0.26f, cy - s * 0.20f);
        body.quadTo(cx - s * 0.08f, cy - s * 0.42f, cx + s * 0.20f, cy - s * 0.26f);
        body.quadTo(cx + s * 0.34f, cy - s * 0.14f, cx - s * 0.04f, cy + s * 0.16f);
        body.lineTo(cx - s * 0.30f, cy + s * 0.34f);
        body.lineTo(cx + s * 0.32f, cy + s * 0.34f);
        c.drawPath(body, pFill);
        pFill.setStyle(Paint.Style.FILL);
        c.drawCircle(cx + s * 0.22f, cy - s * 0.28f, s * 0.14f, pFill);
        pFill.setColor(0xFFFF7043);
        Path beak = new Path();
        beak.moveTo(cx + s * 0.34f, cy - s * 0.31f);
        beak.lineTo(cx + s * 0.54f, cy - s * 0.26f);
        beak.lineTo(cx + s * 0.34f, cy - s * 0.19f);
        beak.close();
        c.drawPath(beak, pFill);
        pFill.setColor(0xFF212121);
        c.drawCircle(cx + s * 0.26f, cy - s * 0.32f, s * 0.03f, pFill);
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.028f);
        pFill.setColor(0xFF4FC3F7);
        c.drawLine(cx - s * 0.44f, cy + s * 0.45f, cx + s * 0.44f, cy + s * 0.45f, pFill);
        pFill.setStyle(Paint.Style.FILL);
    }

    private void drawEar(Canvas c, float cx, float cy, float s) {
        // 两道右向圆弧 —— 就是「3」，耳廓天生像 3
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.19f);
        pFill.setStrokeCap(Paint.Cap.ROUND);
        pFill.setColor(0xFFFFAB91);
        Path ear = new Path();
        ear.moveTo(cx - s * 0.26f, cy - s * 0.34f);
        ear.quadTo(cx + s * 0.40f, cy - s * 0.40f, cx + s * 0.26f, cy - s * 0.02f);
        ear.quadTo(cx + s * 0.42f, cy + s * 0.34f, cx - s * 0.26f, cy + s * 0.34f);
        c.drawPath(ear, pFill);
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFFD98880);
        c.drawCircle(cx + s * 0.14f, cy, s * 0.055f, pFill);
    }

    private void drawFlag(Canvas c, float cx, float cy, float s) {
        // 旗杆 =「4」的长竖；三角旗面 + 中横 = 4 的横和撇
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.09f);
        pFill.setStrokeCap(Paint.Cap.ROUND);
        pFill.setColor(0xFF8D6E63);
        c.drawLine(cx - s * 0.22f, cy - s * 0.46f, cx - s * 0.22f, cy + s * 0.46f, pFill);
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFFE53935);
        Path flag = new Path();
        flag.moveTo(cx - s * 0.17f, cy - s * 0.40f);
        flag.lineTo(cx + s * 0.42f, cy - s * 0.24f);
        flag.lineTo(cx - s * 0.17f, cy - s * 0.04f);
        flag.close();
        c.drawPath(flag, pFill);
        pFill.setColor(0xFFC62828);
        c.drawRect(cx - s * 0.17f, cy + s * 0.02f, cx + s * 0.28f, cy + s * 0.12f, pFill);
        pFill.setColor(0xFFFFCA28);
        c.drawCircle(cx - s * 0.22f, cy - s * 0.48f, s * 0.07f, pFill);
    }

    private void drawHook(Canvas c, float cx, float cy, float s) {
        // 上横 + 左竖 + 底部弯钩 —— 秤钩就是「5」
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.13f);
        pFill.setStrokeCap(Paint.Cap.ROUND);
        pFill.setStrokeJoin(Paint.Join.ROUND);
        pFill.setColor(0xFF90A4AE);
        Path hook = new Path();
        hook.moveTo(cx - s * 0.30f, cy - s * 0.34f);
        hook.lineTo(cx + s * 0.32f, cy - s * 0.34f);
        hook.lineTo(cx - s * 0.24f, cy - s * 0.10f);
        hook.lineTo(cx - s * 0.24f, cy + s * 0.12f);
        hook.quadTo(cx - s * 0.24f, cy + s * 0.48f, cx + s * 0.20f, cy + s * 0.38f);
        hook.quadTo(cx + s * 0.40f, cy + s * 0.34f, cx + s * 0.34f, cy + s * 0.16f);
        c.drawPath(hook, pFill);
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFF8D6E63);
        c.drawRoundRect(cx + s * 0.12f, cy + s * 0.36f, cx + s * 0.46f, cy + s * 0.56f,
                s * 0.05f, s * 0.05f, pFill);
    }

    private void drawWhistle(Canvas c, float cx, float cy, float s) {
        // 粗笔画勾出「6」：上方小弯 + 下方圆圈。圆圈是哨身，加吹嘴和挂环装饰。
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.17f);
        pFill.setStrokeCap(Paint.Cap.ROUND);
        pFill.setStrokeJoin(Paint.Join.ROUND);
        pFill.setColor(0xFF42A5F5);
        Path six = new Path();
        // 从上方向左下收，再绕成下面的圈
        six.moveTo(cx + s * 0.20f, cy - s * 0.42f);
        six.quadTo(cx - s * 0.30f, cy - s * 0.44f, cx - s * 0.28f, cy + s * 0.06f);
        six.quadTo(cx - s * 0.28f, cy + s * 0.44f, cx + s * 0.12f, cy + s * 0.42f);
        six.quadTo(cx + s * 0.44f, cy + s * 0.40f, cx + s * 0.42f, cy + s * 0.06f);
        six.quadTo(cx + s * 0.40f, cy - s * 0.16f, cx + s * 0.14f, cy - s * 0.14f);
        c.drawPath(six, pFill);
        pFill.setStyle(Paint.Style.FILL);
        // 吹嘴（哨子的特征）
        pFill.setColor(0xFF1E88E5);
        Path mouth = new Path();
        mouth.moveTo(cx + s * 0.06f, cy - s * 0.42f);
        mouth.lineTo(cx + s * 0.46f, cy - s * 0.40f);
        mouth.lineTo(cx + s * 0.46f, cy - s * 0.28f);
        mouth.lineTo(cx + s * 0.06f, cy - s * 0.30f);
        mouth.close();
        c.drawPath(mouth, pFill);
        // 吹孔
        pFill.setColor(0xFF0D47A1);
        c.drawCircle(cx + s * 0.07f, cy - s * 0.15f, s * 0.05f, pFill);
    }

    private void drawSickle(Canvas c, float cx, float cy, float s) {
        // 弯刀搭在竖柄上 —— 刀刃横弯像「7」的横，柄是 7 的竖撇
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.10f);
        pFill.setStrokeCap(Paint.Cap.ROUND);
        pFill.setColor(0xFF8D6E63);
        c.drawLine(cx + s * 0.28f, cy - s * 0.14f, cx + s * 0.28f, cy + s * 0.46f, pFill);
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFFB0BEC5);
        Path blade = new Path();
        blade.moveTo(cx + s * 0.30f, cy - s * 0.16f);
        blade.lineTo(cx - s * 0.40f, cy - s * 0.40f);
        blade.quadTo(cx + s * 0.06f, cy - s * 0.04f, cx + s * 0.34f, cy - s * 0.04f);
        blade.close();
        c.drawPath(blade, pFill);
        pFill.setColor(0xFFECEFF1);
        c.drawLine(cx - s * 0.36f, cy - s * 0.37f, cx + s * 0.30f, cy - s * 0.10f, pFill);
    }

    private void drawGourd(Canvas c, float cx, float cy, float s) {
        // 上小圈 + 下大圈 —— 葫芦天生就是「8」
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFFFFB300);
        c.drawCircle(cx, cy + s * 0.18f, s * 0.34f, pFill);
        c.drawCircle(cx, cy - s * 0.26f, s * 0.22f, pFill);
        c.drawRect(cx - s * 0.15f, cy - s * 0.12f, cx + s * 0.15f, cy + s * 0.16f, pFill);
        pFill.setColor(0x66FFFFFF);
        c.drawCircle(cx - s * 0.11f, cy + s * 0.10f, s * 0.07f, pFill);
        pFill.setColor(0xFF8D6E63);
        c.drawRect(cx - s * 0.03f, cy - s * 0.54f, cx + s * 0.03f, cy - s * 0.42f, pFill);
    }

    private void drawSpoon(Canvas c, float cx, float cy, float s) {
        // 勺头是「9」的上圈，勺柄向下撇 —— 勺子侧放就是 9
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFF90A4AE);
        c.drawCircle(cx, cy - s * 0.20f, s * 0.30f, pFill);
        pFill.setColor(0xFFCFD8DC);
        c.drawCircle(cx, cy - s * 0.20f, s * 0.22f, pFill);
        pFill.setColor(0xFF90A4AE);
        Path handle = new Path();
        handle.moveTo(cx + s * 0.16f, cy - s * 0.06f);
        handle.lineTo(cx + s * 0.30f, cy + s * 0.46f);
        handle.lineTo(cx + s * 0.08f, cy + s * 0.46f);
        handle.close();
        c.drawPath(handle, pFill);
    }

    private void drawChopsticksEgg(Canvas c, float cx, float cy, float s) {
        // 1 根筷子 =「1」，1 个鸡蛋 =「0」，合起来是「10」
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFFFF8F00);
        Path stick = new Path();
        stick.moveTo(cx - s * 0.52f, cy - s * 0.48f);
        stick.lineTo(cx - s * 0.40f, cy - s * 0.50f);
        stick.lineTo(cx - s * 0.02f, cy + s * 0.48f);
        stick.lineTo(cx - s * 0.14f, cy + s * 0.46f);
        stick.close();
        c.drawPath(stick, pFill);
        // 鸡蛋（0）
        pFill.setColor(0xFFFFFFFF);
        c.drawOval(cx + s * 0.06f, cy - s * 0.30f, cx + s * 0.52f, cy + s * 0.46f, pFill);
        pFill.setColor(0xFFFFCA28);
        c.drawCircle(cx + s * 0.29f, cy + s * 0.08f, s * 0.12f, pFill);
    }

    // ---------------------------------------------------------------- 拼图

    /** 生成一张 720x720 的拼图原图：天空+草地做背景，中间放一个大大的 emoji。 */
    private Bitmap puzzleBitmap(int pic) {
        // 不做缓存：一张 720x720 的位图就是 2MB，几十张图缓存下来会把低端机的堆吃满；
        // 一局只生成一次，代价可以忽略，旧的自然被 GC 回收。
        final int S = 720;
        Bitmap b = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        // 天空
        p.setShader(new LinearGradient(0, 0, 0, S, 0xFF9AD0F5, 0xFFE9F7FF,
                Shader.TileMode.CLAMP));
        c.drawRect(0, 0, S, S, p);
        p.setShader(null);

        // 太阳和云，让每个格子都有内容，不会出现大片空白碎片
        p.setColor(0xFFFFE082);
        c.drawCircle(S * 0.83f, S * 0.15f, S * 0.075f, p);
        p.setColor(0xCCFFFFFF);
        c.drawCircle(S * 0.20f, S * 0.17f, S * 0.060f, p);
        c.drawCircle(S * 0.28f, S * 0.145f, S * 0.072f, p);
        c.drawCircle(S * 0.36f, S * 0.175f, S * 0.055f, p);

        // 草地
        p.setColor(0xFFA5D66A);
        c.drawRect(0, S * 0.66f, S, S, p);
        p.setColor(0xFF8BC34A);
        c.drawRect(0, S * 0.66f, S, S * 0.685f, p);

        // 主体
        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setTextSize(S * 0.60f);
        String e = ANIMALS[pic][0];
        Paint.FontMetrics fm = tp.getFontMetrics();
        c.drawText(e, S / 2f, S * 0.60f - (fm.ascent + fm.descent) / 2f, tp);

        return b;
    }

    // ---------------------------------------------------------------- 翻翻牌

    private void startMemory() {
        screen = PLAY;
        opts.clear();
        correctIdx = -1;
        nextRoundAt = 0L;
        showShape = 0;
        roundStartAt = System.currentTimeMillis();
        reminded = false;
        repeatBtn.set(0f, 0f, 0f, 0f);
        curQuestionType = QT_NAME;

        memCount = streak < 2 ? 6 : (streak < 6 ? 8 : 12);
        int pairs = memCount / 2;
        List<Integer> pool = new ArrayList<Integer>();
        for (int k : PUZZLE_PICS) pool.add(k);   // 只挑轮廓大、一眼认得的图
        Collections.shuffle(pool, rnd);
        List<Integer> deck = new ArrayList<Integer>();
        for (int i = 0; i < pairs; i++) {
            int k = pool.get(i);
            deck.add(k);
            deck.add(k);
        }
        Collections.shuffle(deck);
        for (int i = 0; i < memCount; i++) {
            memIds[i] = deck.get(i);
            memFlipped[i] = false;
            memMatched[i] = false;
            memPop[i] = 0f;
        }
        memFirst = -1;
        memMatches = 0;
        memBusy = false;
        prompt = "翻一翻，找一样的";
        promptKey = "m0q";
        layoutMemory();
        lastSayAt = System.currentTimeMillis();
        host.say(promptKey);
        invalidate();
    }

    private void layoutMemory() {
        int w = getWidth();
        int h = getHeight();
        float pad = dp(16);
        float top = Math.max(homeBtn.bottom + dp(46), h * 0.14f);
        float bottom = h - dp(16);
        int cols = memCount <= 6 ? 3 : 4;     // 6 张 3x2，8 张 4x2，12 张 4x3
        int rows = memCount / cols;
        float gap = dp(12);
        float cw = (w - pad * 2f - gap * (cols - 1)) / cols;
        float ch = (bottom - top - gap * (rows - 1)) / rows;
        if (ch > cw * 1.30f) ch = cw * 1.30f;
        float totalW = cw * cols + gap * (cols - 1);
        float totalH = ch * rows + gap * (rows - 1);
        float left0 = (w - totalW) / 2f;
        float top0 = top + (bottom - top - totalH) / 2f;
        for (int i = 0; i < memCount; i++) {
            int col = i % cols;
            int row = i / cols;
            float l = left0 + col * (cw + gap);
            float tp = top0 + row * (ch + gap);
            cards[i].set(l, tp, l + cw, tp + ch);
        }
    }

    private void drawMemory(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        pText.setColor(0xFF00695C);
        pText.setTextSize(Math.min(w, h) * 0.052f);
        drawCenter(c, prompt, w / 2f, Math.max(homeBtn.bottom + dp(10), h * 0.112f));

        for (int i = 0; i < memCount; i++) {
            RectF r = cards[i];
            float sc = 1f + memPop[i] * 0.10f;
            c.save();
            c.translate(r.centerX(), r.centerY());
            c.scale(sc, sc);
            c.translate(-r.centerX(), -r.centerY());
            if (memMatched[i]) {
                drawCard(c, r, 0xFFE8F5E9);
                drawAnimalOnCard(c, memIds[i], r);
            } else if (memFlipped[i]) {
                drawCard(c, r, 0xFFFFFFFF);
                drawAnimalOnCard(c, memIds[i], r);
            } else {
                drawCard(c, r, 0xFFBBDEFB);
                pText.setColor(0xFF1565C0);
                pText.setTextSize(Math.min(r.width(), r.height()) * 0.52f);
                drawCenter(c, "?", r.centerX(), r.centerY());
            }
            c.restore();
        }
    }

    private void drawAnimalOnCard(Canvas c, int k, RectF r) {
        String e = ANIMALS[k][0];
        float size = Math.min(r.width(), r.height()) * 0.68f;
        if ("@moth".equals(e)) {
            drawMoth(c, r.centerX(), r.centerY(), size);
        } else if (e.startsWith("@")) {
            drawCustomAnimal(c, e, r.centerX(), r.centerY(), size);
        } else {
            pText.setColor(0xFF000000);
            pText.setTextSize(size);
            if (e.codePointCount(0, e.length()) > 1) {
                pText.setTextSize(size * 0.72f);
            }
            drawCenter(c, e, r.centerX(), r.centerY());
        }
    }

    private void memTap(int i) {
        if (nextRoundAt > 0L || memBusy) return;
        if (memMatched[i] || memFlipped[i]) return;
        memFlipped[i] = true;
        memPop[i] = 1f;
        invalidate();
        if (memFirst < 0) {
            memFirst = i;
            return;
        }
        int a = memFirst;
        memFirst = -1;
        if (memIds[a] == memIds[i]) {
            memMatched[a] = true;
            memMatched[i] = true;
            memMatches++;
            burst(cards[i].centerX(), cards[i].centerY(), 18);
            int ms = host.say("a" + memIds[i] + "c");
            if (memMatches >= memCount / 2) {
                streak++;
                totalRight++;
                nextRoundAt = System.currentTimeMillis() + Math.max(2800L, ms + 800L);
                if (streak >= 10) {
                    streak = 0;
                    partyPending = true;
                }
            }
        } else {
            memBusy = true;
            memBackAt = System.currentTimeMillis() + 900L;
            host.say("w" + rnd.nextInt(3));
        }
    }

    // ---------------------------------------------------------------- 分一分

    private void startSort() {
        screen = PLAY;
        opts.clear();
        correctIdx = -1;
        nextRoundAt = 0L;
        showShape = 0;
        roundStartAt = System.currentTimeMillis();
        reminded = false;
        repeatBtn.set(0f, 0f, 0f, 0f);
        curQuestionType = QT_NAME;

        sortBinCount = streak < 4 ? 2 : 3;
        // 只挑成员够多的组，保证每个筐都能拿出两张图
        List<Integer> groups = new ArrayList<Integer>();
        for (int g = 0; g < ANIMAL_GROUPS.length; g++) {
            if (ANIMAL_GROUPS[g].length >= 2) groups.add(g);
        }
        Collections.shuffle(groups);
        for (int i = 0; i < sortBinCount; i++) sortBins[i] = groups.get(i);

        List<Integer> deck = new ArrayList<Integer>();
        for (int i = 0; i < sortBinCount; i++) {
            List<Integer> members = new ArrayList<Integer>();
            for (int k : ANIMAL_GROUPS[sortBins[i]]) members.add(k);
            Collections.shuffle(members);
            deck.add(members.get(0));
            deck.add(members.get(1));
        }
        Collections.shuffle(deck);
        sortTotal = deck.size();
        for (int i = 0; i < sortTotal; i++) sortItems[i] = deck.get(i);
        sortIdx = 0;
        sortAnimal = sortItems[0];
        sortHeld = false;
        sortPointerId = -1;
        sortPop = 0f;
        prompt = "把小动物送回家";
        promptKey = "t0q";
        layoutSort();
        lastSayAt = System.currentTimeMillis();
        host.say(promptKey);
        invalidate();
    }

    private void layoutSort() {
        int w = getWidth();
        int h = getHeight();
        float pad = dp(16);
        float top = Math.max(homeBtn.bottom + dp(46), h * 0.14f);
        float cardH = Math.min(h * 0.23f, w * 0.44f);
        float cardW = cardH * 1.22f;
        sortCard.set((w - cardW) / 2f, top, (w + cardW) / 2f, top + cardH);
        sortX = sortCard.centerX();
        sortY = sortCard.centerY();

        float binTop = sortCard.bottom + dp(40);
        float binBottom = h - dp(28);
        float binH = Math.min((binBottom - binTop) * 0.72f, h * 0.20f);
        float gap = dp(14);
        float bw = (w - pad * 2f - gap * (sortBinCount - 1)) / sortBinCount;
        float bt = binTop + (binBottom - binTop - binH) / 2f;
        for (int i = 0; i < sortBinCount; i++) {
            float l = pad + i * (bw + gap);
            sortBinRects[i].set(l, bt, l + bw, bt + binH);
        }
    }

    private void drawSort(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        pText.setColor(0xFF00695C);
        pText.setTextSize(Math.min(w, h) * 0.052f);
        drawCenter(c, prompt, w / 2f, Math.max(homeBtn.bottom + dp(10), h * 0.112f));

        for (int i = 0; i < sortBinCount; i++) {
            RectF bin = sortBinRects[i];
            drawCard(c, bin, 0xFFFFF3E0);
            pText.setColor(0xFF8D4E1B);
            pText.setTextSize(Math.min(bin.width(), bin.height()) * 0.22f);
            pText.setStyle(Paint.Style.FILL);
            drawCenter(c, GROUP_NAMES[sortBins[i]], bin.centerX(), bin.centerY());
        }

        if (sortIdx >= sortTotal) {
            pText.setColor(0xFF2E7D32);
            pText.setTextSize(Math.min(w, h) * 0.070f);
            drawCenter(c, "都送好啦！", w / 2f, sortCard.centerY());
            return;
        }

        c.save();
        c.translate(sortX, sortY);
        c.scale(1f + sortPop * 0.12f, 1f + sortPop * 0.12f);
        c.translate(-sortX, -sortY);
        drawCard(c, sortCard, 0xFFFFFFFF);
        drawAnimalOnCard(c, sortAnimal, sortCard);
        c.restore();
    }

    private void sortDown(float x, float y) {
        if (nextRoundAt > 0L || sortIdx >= sortTotal) {
            return;
        }
        sortHeld = sortCard.contains(x, y);
        if (sortHeld) {
            sortOffX = sortX - x;
            sortOffY = sortY - y;
        }
        invalidate();
    }

    private void sortMove(float x, float y) {
        if (!sortHeld) return;
        sortX = x + sortOffX;
        sortY = y + sortOffY;
        invalidate();
    }

    private void sortUp(float x, float y) {
        if (!sortHeld) return;
        sortHeld = false;
        float homeX = sortCard.centerX();
        float homeY = sortCard.centerY();
        for (int i = 0; i < sortBinCount; i++) {
            if (!sortBinRects[i].contains(sortX, sortY)) continue;
            if (sortBins[i] == ANIMAL_GROUP_OF[sortAnimal]) {
                sortPop = 1f;
                burst(sortX, sortY, 16);
                int ms = host.say("a" + sortAnimal + "c");
                sortIdx++;
                if (sortIdx >= sortTotal) {
                    streak++;
                    totalRight++;
                    nextRoundAt = System.currentTimeMillis() + Math.max(2800L, ms + 800L);
                    if (streak >= 10) {
                        streak = 0;
                        partyPending = true;
                    }
                } else {
                    sortAnimal = sortItems[sortIdx];
                }
            } else {
                host.say("w" + rnd.nextInt(3));   // 放错了：弹回原位，不惩罚
            }
            sortX = homeX;
            sortY = homeY;
            invalidate();
            return;
        }
        sortX = homeX;
        sortY = homeY;
        invalidate();
    }

    private int pickPuzzlePic() {
        for (int i = 0; i < 20; i++) {
            int v = PUZZLE_PICS[rnd.nextInt(PUZZLE_PICS.length)];
            if (v != pzPic) {
                return v;
            }
        }
        return PUZZLE_PICS[rnd.nextInt(PUZZLE_PICS.length)];
    }

    private void startPuzzle() {
        screen = PLAY;
        opts.clear();
        correctIdx = -1;
        nextRoundAt = 0L;
        showShape = 0;
        roundStartAt = System.currentTimeMillis();
        reminded = false;

        pzN = streak < 2 ? 2 : 3;          // 拼好两个后从 4 块升到 9 块
        pzPic = pickPuzzlePic();
        pzBmp = puzzleBitmap(pzPic);
        pzDrag = null;
        pzPlaced = 0;

        prompt = "把图片拼好";
        promptKey = "a" + pzPic + "f";     // 复用「小狗，汪汪」：先听名字再拼
        layoutPuzzle();

        lastSayAt = System.currentTimeMillis();
        host.say(promptKey);
        invalidate();
    }

    private void layoutPuzzle() {
        int w = getWidth();
        int h = getHeight();
        float pad = dp(16);

        pzTitleY = Math.max(homeBtn.bottom + dp(30), h * 0.115f);
        float top = pzTitleY + dp(24);
        float side = Math.min(w - pad * 2 - dp(10), h * 0.46f);
        float bx = (w - side) / 2f;
        pzBoard.set(bx, top, bx + side, top + side);
        pzCell = side / pzN;

        // 托盘：底板下面剩下的空间，2x2 排一行、3x3 排两行
        float trayTop = pzBoard.bottom + dp(20);
        float trayBottom = h * 0.95f;
        int total = pzN * pzN;
        int cols = total <= 4 ? 2 : 5;     // 4 块排 2 列（碎片大），9 块排 5 列（铺满宽度）
        int rows = (total + cols - 1) / cols;
        float tw = (w - pad * 2) / cols;
        float th = (trayBottom - trayTop) / rows;
        float ps = Math.min(tw, th) * 0.90f;
        if (ps > pzCell) {
            ps = pzCell;                   // 托盘里的碎片不比格子大
        }
        pzTrayS = ps;
        // 列宽按碎片实际大小收紧，别让两列之间空出半个屏幕；
        // 同时留出左右边距，碎片别顶到屏幕边缘上
        float stepX = ps * 1.10f;
        float maxW = w - pad * 2f;
        if (cols * stepX > maxW) {
            stepX = maxW / cols;
            if (ps > stepX * 0.90f) {
                ps = stepX * 0.90f;
            }
        }

        // 打乱摆放顺序，否则碎片按原顺序排着，闭眼从左往右放也能拼完
        List<Integer> order = new ArrayList<Integer>();
        for (int i = 0; i < total; i++) {
            order.add(i);
        }
        Collections.shuffle(order, rnd);

        pzPieces.clear();
        for (int i = 0; i < total; i++) {
            Piece p = new Piece();
            p.idx = order.get(i);
            int col = i % cols;
            int row = i / cols;
            int inRow = Math.min(cols, total - row * cols);
            float cx = (w - inRow * stepX) / 2f + stepX * (col + 0.5f);
            float cy = trayTop + th * (row + 0.5f);
            p.x = p.tx = cx;
            p.y = p.ty = cy;
            p.s = p.ts = ps;
            pzPieces.add(p);
        }
    }

    private void drawPuzzle(Canvas c, long t) {
        int w = getWidth();
        int h = getHeight();

        pText.setColor(0xFF00695C);
        pText.setTextSize(Math.min(w, h) * 0.052f);
        drawCenter(c, "把图片拼好", w / 2f, pzTitleY);

        // 底板：阴影 + 白底
        pShadow.setColor(0x1F000000);
        RectF sh = new RectF(pzBoard);
        sh.offset(0f, dp(5));
        c.drawRoundRect(sh, dp(18), dp(18), pShadow);
        pFill.setColor(0xFFFFFFFF);
        c.drawRoundRect(pzBoard, dp(18), dp(18), pFill);

        // 半透明原图垫底：宝宝照着样子放，不用靠猜
        pzPaint.setStyle(Paint.Style.FILL);
        pzPaint.setAlpha(80);
        c.drawBitmap(pzBmp, null, pzBoard, pzPaint);
        pzPaint.setAlpha(255);

        // 格子线
        pzLine.setStyle(Paint.Style.STROKE);
        pzLine.setStrokeWidth(dp(2));
        pzLine.setColor(0x22000000);
        for (int i = 1; i < pzN; i++) {
            float gx = pzBoard.left + pzCell * i;
            c.drawLine(gx, pzBoard.top, gx, pzBoard.bottom, pzLine);
            float gy = pzBoard.top + pzCell * i;
            c.drawLine(pzBoard.left, gy, pzBoard.right, gy, pzLine);
        }
        pzLine.setColor(0x33000000);
        pzLine.setStrokeWidth(dp(3));
        c.drawRoundRect(pzBoard, dp(18), dp(18), pzLine);

        // 已归位的碎片（含完成动画期间）
        for (int i = 0; i < pzPieces.size(); i++) {
            Piece p = pzPieces.get(i);
            if (p.placed) {
                drawPiece(c, p, 1f);
            }
        }
        // 托盘里的碎片
        for (int i = 0; i < pzPieces.size(); i++) {
            Piece p = pzPieces.get(i);
            if (!p.placed && p != pzDrag) {
                drawPiece(c, p, 1f);
            }
        }
        // 正在拖的那块画最后，压在所有东西上面
        if (pzDrag != null) {
            drawPiece(c, pzDrag, 1.10f);
        }

        // 拼完了：图片正中间弹一个「拼好啦」，光有语音不够，画面也得给反馈
        if (nextRoundAt > 0L) {
            float bob = (float) Math.sin(t / 210.0) * dp(5);
            String s = "拼好啦！";
            pText.setTextSize(Math.min(w, h) * 0.075f);
            float tw = pText.measureText(s);
            float padX = dp(30);
            // 放在底板下方的空托盘区，别挡住刚拼好的画
            float cy = (pzBoard.bottom + h * 0.95f) / 2f + bob;
            RectF pill = new RectF(w / 2f - tw / 2f - padX, cy - dp(38),
                    w / 2f + tw / 2f + padX, cy + dp(38));
            pShadow.setColor(0x33000000);
            RectF sh2 = new RectF(pill);
            sh2.offset(0f, dp(5));
            c.drawRoundRect(sh2, dp(40), dp(40), pShadow);
            pFill.setColor(0xE643A047);
            c.drawRoundRect(pill, dp(40), dp(40), pFill);
            pText.setColor(0xFFFFFFFF);
            drawCenter(c, s, w / 2f, cy);
        }
    }

    private void drawPiece(Canvas c, Piece p, float scale) {
        float s = p.s * scale;
        float half = s / 2f;
        int n = pzN;
        float sw = pzBmp.getWidth() / (float) n;
        float shh = pzBmp.getHeight() / (float) n;
        int col = p.idx % n;
        int row = p.idx / n;
        pzSrc.set(col * (int) sw, row * (int) shh, (col + 1) * (int) sw, (row + 1) * (int) shh);
        pzDst.set(p.x - half, p.y - half, p.x + half, p.y + half);

        if (scale > 1f) {
            // 拖起来时加投影，看着像"拿在手上"
            pzPaint.setStyle(Paint.Style.FILL);
            pzPaint.setColor(0xFF000000);
            pzPaint.setAlpha(46);
            RectF sh = new RectF(pzDst);
            sh.offset(0f, dp(7));
            c.drawRoundRect(sh, dp(10), dp(10), pzPaint);
            pzPaint.setAlpha(255);
        }

        c.drawBitmap(pzBmp, pzSrc, pzDst, pzPaint);

        // 白边 + 细灰线：天空这类大片同色区域相邻时，不加边就分不清是几块
        pzLine.setStyle(Paint.Style.STROKE);
        pzLine.setStrokeWidth(dp(3f));
        pzLine.setColor(0xFFFFFFFF);
        c.drawRoundRect(pzDst, dp(6), dp(6), pzLine);
        pzLine.setStrokeWidth(dp(1f));
        pzLine.setColor(0x33000000);
        c.drawRoundRect(pzDst, dp(6), dp(6), pzLine);
    }

    private void pzDown(float x, float y) {
        pzDrag = null;
        if (nextRoundAt > 0L) {
            return;                        // 拼完的庆祝阶段不再收操作
        }
        for (int i = pzPieces.size() - 1; i >= 0; i--) {
            Piece p = pzPieces.get(i);
            if (p.placed) {
                continue;
            }
            float half = p.s * 0.62f;      // 判定比碎片本身大 24%，小手按不准也抓得到
            if (x > p.x - half && x < p.x + half && y > p.y - half && y < p.y + half) {
                pzDrag = p;
                p.offX = p.x - x;
                p.offY = p.y - y;
                p.ts = pzCell;             // 拿起来就长到格子大小，跟目标格子一样大
                pzPieces.remove(i);
                pzPieces.add(p);           // 挪到末尾，画在最上层
                host.dbg("pz down idx=" + p.idx);
                invalidate();
                return;
            }
        }
    }

    private void pzMove(float x, float y) {
        if (pzDrag == null) {
            return;
        }
        pzDrag.x = x + pzDrag.offX;
        pzDrag.y = y + pzDrag.offY;
        invalidate();
    }

    private void pzUp() {
        if (pzDrag == null) {
            return;
        }
        Piece p = pzDrag;
        pzDrag = null;
        host.dbg("pz up idx=" + p.idx + " at(" + (int) p.x + "," + (int) p.y
                + ") s=" + (int) p.s + " cell=" + (pzOnOwnCell(p) ? "hit" : "miss"));
        if (pzOnOwnCell(p)) {
            pzPlace(p);
        } else {
            // 没压到自己的格子：缩回托盘原位，不提示、不惩罚。
            // 以前是"只要落在底板里就吸附到正确位置"，随便一丢就能拼完，没有意义。
            p.ts = pzTrayS;
        }
        invalidate();
    }

    /**
     * 碎片是不是已经压到自己那个格子上了。
     * 判据：碎片矩形与自己目标格子的重叠面积 >= 碎片面积的 35%。
     * 也就是说必须真的拖到位置上，只是"扔进底板"不算。
     */
    private boolean pzOnOwnCell(Piece p) {
        int n = pzN;
        float cx = pzBoard.left + (p.idx % n + 0.5f) * pzCell;
        float cy = pzBoard.top + (p.idx / n + 0.5f) * pzCell;
        float half = p.s / 2f;
        float ch = pzCell / 2f;
        float ox = Math.min(p.x + half, cx + ch) - Math.max(p.x - half, cx - ch);
        float oy = Math.min(p.y + half, cy + ch) - Math.max(p.y - half, cy - ch);
        if (ox <= 0f || oy <= 0f) {
            return false;
        }
        return ox * oy >= p.s * p.s * 0.35f;
    }

    /** 碎片进底板：吸附到它自己的格子（不要求对准），放大到格子大小。 */
    private void pzPlace(Piece p) {
        int n = pzN;
        p.placed = true;
        p.tx = pzBoard.left + (p.idx % n + 0.5f) * pzCell;
        p.ty = pzBoard.top + (p.idx / n + 0.5f) * pzCell;
        p.ts = pzCell;
        pzPlaced++;
        host.dbg("pz place idx=" + p.idx + " placed=" + pzPlaced + "/" + (n * n));
        burst(p.tx, p.ty, 8);
        if (pzPlaced >= n * n) {
            pzComplete();
        }
    }

    private void pzComplete() {
        host.dbg("pz complete pic=" + pzPic + " n=" + pzN);
        streak++;
        totalRight++;
        burst(pzBoard.centerX(), pzBoard.centerY(), 60);
        // 复用「答对了！小狗汪汪叫」：既表扬又把这幅图的名字再说一遍
        int ms = host.say("a" + pzPic + "c");
        nextRoundAt = System.currentTimeMillis() + Math.max(2800L, ms + 800L);
        if (streak >= 10) {
            streak = 0;
            partyPending = true;
        }
    }

    private void drawParty(Canvas c, long t) {
        int w = getWidth();
        int h = getHeight();

        float bob = (float) Math.sin(t / 240.0) * dp(12);
        pText.setColor(0xFF000000);
        pText.setTextSize(Math.min(w, h) * 0.26f);
        drawCenter(c, "\uD83C\uDF89", w / 2f, h * 0.40f + bob);

        pText.setColor(0xFF2E7D32);
        pText.setTextSize(Math.min(w, h) * 0.090f);
        drawCenter(c, "太棒了！", w / 2f, h * 0.64f);

        pText.setColor(0xFF546E7A);
        pText.setTextSize(Math.min(w, h) * 0.055f);
        drawCenter(c, "一共答对 " + totalRight + " 个", w / 2f, h * 0.74f);
    }

    private void drawCard(Canvas c, RectF r, int color) {
        pShadow.setColor(0x1F000000);
        RectF sh = new RectF(r);
        sh.offset(0f, dp(4));
        c.drawRoundRect(sh, dp(24), dp(24), pShadow);
        pFill.setColor(color);
        c.drawRoundRect(r, dp(24), dp(24), pFill);
    }

    private void drawCenter(Canvas c, String s, float cx, float cy) {
        Paint.FontMetrics fm = pText.getFontMetrics();
        float by = cy - (fm.ascent + fm.descent) / 2f;
        c.drawText(s, cx, by, pText);
    }

    private void burst(float cx, float cy) {
        burst(cx, cy, 42);
    }

    private void burst(float cx, float cy, int n) {
        for (int i = 0; i < n; i++) {
            Part p = new Part();
            p.x = cx + (rnd.nextFloat() - 0.5f) * dp(50);
            p.y = cy + (rnd.nextFloat() - 0.5f) * dp(24);
            double a = rnd.nextDouble() * Math.PI * 2.0;
            float sp = 0.15f + rnd.nextFloat() * 0.55f;
            p.vx = (float) Math.cos(a) * sp;
            p.vy = (float) Math.sin(a) * sp - 0.45f;
            p.size = dp(5) + rnd.nextFloat() * dp(9);
            p.rot = rnd.nextFloat() * 360f;
            p.vrot = (rnd.nextFloat() - 0.5f) * 0.6f;
            p.life = 900f + rnd.nextFloat() * 600f;
            p.color = CONFETTI[rnd.nextInt(CONFETTI.length)];
            parts.add(p);
        }
    }

    private void drawParts(Canvas c) {
        for (int i = 0; i < parts.size(); i++) {
            Part p = parts.get(i);
            pFill.setColor(p.color);
            pFill.setAlpha((int) (255 * Math.min(1f, p.life / 700f)));
            c.save();
            c.translate(p.x, p.y);
            c.rotate(p.rot);
            c.drawRect(-p.size / 2f, -p.size / 2f, p.size / 2f, p.size / 2f, pFill);
            c.restore();
        }
        pFill.setAlpha(255);
    }
}

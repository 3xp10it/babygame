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
 *   M_SORT    喂小动物：把食物拖给爱吃它的动物（常识配对，2→4 只递进、高难度撤气泡加干扰）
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
    private static final int M_HIDE = 8;      // 捉迷藏：小动物藏在草丛里，找出是谁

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
            "圆形", "三角形", "正方形", "长方形", "椭圆形", "五角星形", "心形", "菱形"
    };

    /** 6 种情绪表情，桌面“情绪表情”图片裁切后放在 assets/face0..face5.png。
     *  用户要求删掉「高兴」（和「喜欢」太像），原「喜欢」那张改叫「开心」放 face0。
     *  「讨厌」（下标 4）已从出题池移除：题目念作「哪个小朋友讨厌？」有歧义，
     *  宝宝容易理解成「哪个小朋友惹人讨厌」。图片和语音保留占位，避免后面编号错位。 */
    private static final String[] FACE_NAMES = {
            "开心", "生气", "难过", "害怕", "讨厌", "困了"
    };

    /** 认一认表情题可用的下标，跳过有歧义的「讨厌」(4)。 */
    private static final int[] FACE_IDX = {0, 1, 2, 3, 5};

    /** 有清晰叫声的动物在 ANIMALS 里的下标；顺序和 prepare_sounds.py 的 SOURCES 一致。
     *  螃蟹没有稳定可辨认的叫声，已从叫声题库移除（名字认知题里仍有螃蟹）。
     *  鲸鱼（tgt 20）也已从出题池移除：真实鲸鸣离小朋友生活太远、辨识度低。
     *  这里保留数组不变，避免后面的猫头鹰(tgt 21)错位到鲸鱼的音效文件。 */
    private static final int[] SOUND_IDX = {
            0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 15, 18, 19, 23, 27, 28, 29, 37, 38, 39
    };

    /** 叫声题可用的下标，跳过鲸鱼 (20)；其余资源占位保留，编号不变。 */
    private static final int[] SOUND_TGT_IDX = {
            0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 21
    };

    /** 分类题的组名，和 ANIMAL_GROUPS 一一对应 */
    private static final String[] GROUP_NAMES = {
            "家里的", "大野兽", "鸟和飞虫", "爬的小虫", "水里游的",
            "职业", "车和工具", "吃的", "天气"
    };

    /** {emoji, 中文名, 叫声} */
    private static final String[][] ANIMALS = {
            {"🐕", "小狗", "汪汪"},
            {"🐱", "小猫", "喵喵"},   // 手绘改系统 emoji
            {"🐓", "小鸡", "叽叽"},
            {"🦆", "小鸭", "嘎嘎"},   // 换回系统 emoji 绿头鸭（用户更喜欢绿色脖子的鸭子；@duck 手绘版保留但不再使用）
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
            {"🦒", "长颈鹿", "嗯嗯"},  // 手绘改系统 emoji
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

    // ---- 喂小动物：食物类型（全 Canvas 现画，不用图片）----
    private static final int FOOD_BONE = 0;      // 骨头 → 小狗
    private static final int FOOD_FISH = 1;      // 小鱼 → 小猫
    private static final int FOOD_CARROT = 2;    // 胡萝卜 → 兔子
    private static final int FOOD_BAMBOO = 3;    // 竹子 → 熊猫
    private static final int FOOD_GRAIN = 4;     // 谷子 → 小鸡
    private static final int FOOD_BANANA = 5;    // 香蕉 → 猴子
    private static final int FOOD_GRASS = 6;     // 青草 → 小羊
    private static final int FOOD_CORN = 7;      // 玉米粒 → 鸽子
    private static final int FOOD_MOSQUITO = 8;  // 蚊子 → 青蛙
    private static final int FOOD_FROG = 9;      // 青蛙 → 蛇
    private static final int FOOD_SNAKE = 10;    // 蛇 → 猫头鹰
    private static final int FOOD_ACORN = 11;    // 松果 → 松鼠
    private static final int FOOD_HONEY = 12;    // 蜂蜜 → 熊
    private static final int FOOD_SHEEP = 13;    // 羊 → 狮子
    private static final int FOOD_BUG = 14;      // 虫子 → 小鸟
    private static final int FOOD_FLOWER = 15;   // 花 → 蝴蝶
    private static final int FOOD_MUSHROOM = 16; // （已弃用）蘑菇 → 刺猬，逻辑性不强已移除
    private static final int FOOD_GRAPE = 17;    // （已弃用）葡萄 → 狐狸，逻辑性不强已移除
    private static final int FOOD_APPLE = 18;    // （已弃用）苹果 → 马，逻辑性不强已移除
    private static final int FOOD_BRANCH = 19;   // 带叶嫩枝 → 长颈鹿
    private static final int FOOD_LEAF = 20;     // 树叶 → 毛毛虫
    private static final int FOOD_CABBAGE = 21;  // 白菜 → 蜗牛
    private static final int FOOD_WORM = 22;     // 蚯蚓 → 小鱼

    /** 20 组生活常识强对应的「动物 → 爱吃的食物」，品种多、宝宝不易玩腻。
     *  含一条食物链：蚊子→青蛙→蛇→猫头鹰。
     *  每对食物互不相同，避免两只动物抢同一食物。一轮最多出 9 只，数组够用。
     *  已移除「马→苹果」「狐狸→葡萄」「刺猬→蘑菇」（逻辑性不强，宝宝不好理解）。 */
    private static final int[] FEED_ANIMALS = {
            0, 1, 12, 13, 2, 11, 5, 28, 7, 18, 39,
            30, 23, 9, 15, 17, 33, 26, 35, 14
    };
    //   狗 猫 兔 熊 鸡 猴 羊 鸽 蛙 蛇 猫头鹰 松鼠 熊 狮 鸟 蝶 长颈鹿 虫 蜗牛 鱼
    private static final int[] FEED_FOODS = {
            FOOD_BONE, FOOD_FISH, FOOD_CARROT, FOOD_BAMBOO,
            FOOD_GRAIN, FOOD_BANANA, FOOD_GRASS, FOOD_CORN, FOOD_MOSQUITO,
            FOOD_FROG, FOOD_SNAKE,
            FOOD_ACORN, FOOD_HONEY, FOOD_SHEEP, FOOD_BUG, FOOD_FLOWER,
            FOOD_BRANCH, FOOD_LEAF, FOOD_CABBAGE, FOOD_WORM
    };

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
            "找一找，哪个是高的？", "找一找，哪个是矮的？",
            "找一找，哪个是胖的？", "找一找，哪个是瘦的？",
            "找一找，哪边多？",   "找一找，哪边少？",
            "找一找，哪个是长的？", "找一找，哪个是短的？",
            "找一找，哪个是粗的？", "找一找，哪个是细的？",
    };

    private static final int MAX_CARDS = 12;    // 认一认最多 9 个选项，翻翻牌最多 12 张
    private static final int HOME_CARDS = 8;
    /** 主页卡片 → 游戏模式。认数字已并入数一数，故删掉该入口；
     *  不再用卡片下标直接当 mode，避免删卡后索引错位。 */
    private static final int[] HOME_MODE = {
            M_ANIMAL, M_COLOR, M_COUNT, M_COMPARE,
            M_PUZZLE, M_MEMORY, M_SORT, M_HIDE
    };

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

    // ---- 随机模式 ----
    private boolean randomMode = false;      // true=随机混合模式，false=专注模式（单独进入板块）
    private boolean focusChosen = false;     // 主页是否已选「专注」：决定要不要显示 8 张板块卡
    private int randStep = 0;                // 随机模式本轮第几题（0~9），驱动难度递增
    private static final int RAND_ROUND = 10;
    private static final int[] RAND_MODES = {
            M_ANIMAL, M_COLOR, M_COUNT, M_COMPARE,
            M_PUZZLE, M_MEMORY, M_SORT, M_HIDE
    };
    // 随机模式难度曲线：每档 2 题，选项/数量 2/3/4/6/9，一轮 10 题
    private static final int[] RAND_OPTS = {2, 3, 4, 6, 9};
    private static final int RAND_PER_LEVEL = 2;
    private final RectF randBtn = new RectF();     // 随机模式按钮
    private final RectF focusBtn = new RectF();    // 专注模式按钮

    private int animalStep = 0;       // 认一认本轮第几题（0~9），决定这一题出几个选项
    private int countStep = 0;        // 数一数本轮第几题，用于「数数量/认数字」交替出题
    private int feedStep = 0;         // 喂小动物本轮第几题（0~9），决定这一题出几只动物
    private boolean partyPending = false;

    private long lastFrame = 0L;
    private long nextRoundAt = 0L;
    private long partyUntil = 0L;
    private long roundStartAt = 0L;
    private boolean reminded = false;   // 已停用：题目不再自动重播，只在出题时念一遍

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
    private final Paint pzPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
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
    // 滑块拼图：专注拼图每轮第 10 题，3x3 留一个空位，点相邻块挪一步。
    private boolean pzSlide = false;
    private final int[] slBoard = new int[9];   // 每格里的碎片下标，-1 = 空位
    private int slBlank = 8;                    // 空位所在格
    private int slMoves = 0;
    // 拼图目标图用的底色：单个大图案 + 纯色底，目标一眼可见
    private static final int[] SLIDE_BG = {
            0xFFFFCDD2, 0xFFFFE0B2, 0xFFFFF9C4,
            0xFFC8E6C9, 0xFFB2EBF2, 0xFFD1C4E9,
            0xFFF8BBD0, 0xFFD7CCC8, 0xFFC5CAE9
    };

    // ---- 翻翻牌状态 ----
    private int[] memIds = new int[MAX_CARDS];       // 每张牌底下的动物下标
    private boolean[] memFlipped = new boolean[MAX_CARDS];
    private boolean[] memMatched = new boolean[MAX_CARDS];
    private float[] memPop = new float[MAX_CARDS];
    private int memCount = 6;                         // 6 / 8 / 12 张
    private int memMatches = 0;
    // 盖回计时：0 = 没翻 / 已配对 / 正翻开等待配对（一直亮着）；>0 = 到点就盖回的截止时刻。
    // 翻开第一张后保持翻开等第二张，绝不马上盖回；不匹配的才倒计时盖回，且盖回不挡新点击。
    private long[] memOpenAt = new long[MAX_CARDS];
    // 配对成功后的消失计时：先让第二张完整亮出来，到点再把两张一起从桌面抹掉。
    private long[] memGoneAt = new long[MAX_CARDS];
    // 配对展示期的短锁：这两张亮着等消失时，不让第三张误配进来。
    private long memBusyUntil = 0L;

    // ---- 喂小动物状态 ----
    /** 难度曲线最高一档 9 只，所有数组按 9 分配。 */
    private static final int FEED_MAX = 9;
    private int feedAnimalN = 2;                              // 本轮几只动物（2/3/4/6/9）
    private int[] feedAnimals = new int[FEED_MAX];            // 上排动物的 ANIMALS 下标
    private int[] feedWant = new int[FEED_MAX];               // 每只动物想吃的 FOOD_*
    private boolean[] feedFull = new boolean[FEED_MAX];       // 已喂饱
    private float[] feedChew = new float[FEED_MAX];           // 咀嚼动画 0..1
    private final RectF[] feedAnimalRects = new RectF[FEED_MAX];

    private int feedFoodN = 0;                        // 下盘食物数 = 动物数，一一对应
    private final RectF feedTrayRect = new RectF();   // 食物托盘背景：厚度 = 食物高度 × 1.5
    private int[] feedFoods = new int[FEED_MAX];             // 每个食物的 FOOD_*
    private final RectF[] feedFoodRects = new RectF[FEED_MAX];
    private boolean[] feedEaten = new boolean[FEED_MAX];     // 已被吃掉的食物（不再显示、不可再拖）
    private float[] feedFoodHomeX = new float[FEED_MAX];     // 每个食物在托盘里的原始中心（喂错弹回用）
    private float[] feedFoodHomeY = new float[FEED_MAX];
    private int feedDrag = -1;                        // 正在拖的食物下标
    private int feedPointerId = -1;
    private float feedOffX = 0f, feedOffY = 0f;
    private int feedFullCount = 0;                    // 已喂饱几只
    private long feedDoneAt = 0L;                     // 全部喂饱时刻，用于收尾

    // 旧分一分字段（保留名字以免触碰其他分支，喂小动物不再使用）
    private int sortPointerId = -1;

    // ---- 捉迷藏状态 ----
    private int hideStep = 0;                          // 本轮第几题（0~9）
    private int hideTarget = 0;                        // 藏在灌木后的动物（ANIMALS 下标）
    private int hideLevel = 0;                         // 难度：0 露大半身 1 露耳朵/头顶 2 只露一点
    private float hidePop = 0f;                        // 找到后动物蹦出的弹跳 1->0
    private boolean hideFound = false;
    private long hideFoundAt = 0L;                     // 找到目标时刻，用于收尾进下一轮
    private final RectF hideRect = new RectF();        // 灌木丛（动物位置）

    /** 从 assets 加载图片（缓存），加载失败返回 null。 */
    private Bitmap img(String name) {
        Bitmap b = imgCache.get(name);
        if (b != null) return b;
        try {
            InputStream is = getContext().getAssets().open(name + ".png");
            b = BitmapFactory.decodeStream(is);
            is.close();
            if (b != null) {
                // 只对 emoji 图（e + 十六进制码点）标准化，face/shape/color 等保持原样
                if (name.length() > 1 && name.charAt(0) == 'e'
                        && isHex(name.substring(1))) {
                    b = normalizeEmoji(b);
                }
                imgCache.put(name, b);
            }
        } catch (Throwable t) {
            b = null;
        }
        return b;
    }

    /** name 去掉首字母后是否只含十六进制字符和下划线（emoji 码点文件名）。 */
    private boolean isHex(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')
                    || (c >= 'A' && c <= 'F') || c == '_';
            if (!ok) return false;
        }
        return true;
    }

    /**
     * 把 emoji 位图标准化：裁到实际内容框，按最长边统一缩放到固定画布的 86%，居中放回正方形。
     * 矢量渲染的图内容占比不一（有的 94%、有的 45%），不处理会导致有的动物画得溢出卡片、
     * 有的又偏小。标准化后所有图显示大小一致。
     */
    private Bitmap normalizeEmoji(Bitmap src) {
        int bbLeft, bbTop, bbRight, bbBottom;
        int W = src.getWidth(), H = src.getHeight();
        int[] px = new int[W * H];
        src.getPixels(px, 0, W, 0, 0, W, H);
        bbLeft = W; bbTop = H; bbRight = -1; bbBottom = -1;
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                if ((px[y * W + x] >>> 24) > 8) {
                    if (x < bbLeft) bbLeft = x;
                    if (x > bbRight) bbRight = x;
                    if (y < bbTop) bbTop = y;
                    if (y > bbBottom) bbBottom = y;
                }
            }
        }
        if (bbRight < bbLeft) return src;   // 全透明，原样返回
        int cw = bbRight - bbLeft + 1;
        int ch = bbBottom - bbTop + 1;
        Bitmap crop = Bitmap.createBitmap(src, bbLeft, bbTop, cw, ch);
        final float FRAC = 0.86f;           // 内容最长边占画布比例
        final int OUT = 512;
        float sc = (OUT * FRAC) / Math.max(cw, ch);
        int dw = Math.max(1, Math.round(cw * sc));
        int dh = Math.max(1, Math.round(ch * sc));
        Bitmap out = Bitmap.createBitmap(OUT, OUT, Bitmap.Config.ARGB_8888);
        Canvas oc = new Canvas(out);
        Paint np = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        RectF dst = new RectF((OUT - dw) / 2f, (OUT - dh) / 2f,
                (OUT - dw) / 2f + dw, (OUT - dh) / 2f + dh);
        oc.drawBitmap(crop, null, dst, np);
        if (crop != src) crop.recycle();
        return out;
    }

    /** 在指定矩形居中画图片（保持比例）。 */
    private void drawImg(Canvas c, String name, float cx, float cy, float boxW, float boxH) {
        Bitmap b = img(name);
        if (b == null) return;
        float scale = Math.min(boxW / b.getWidth(), boxH / b.getHeight());
        float w = b.getWidth() * scale;
        float h = b.getHeight() * scale;
        // 必须用带目标矩形的重载：两参数重载会按位图原始尺寸绘制，算出的 scale 不起作用
        RectF dst = new RectF(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f);
        c.drawBitmap(b, null, dst, pBmp);
    }

    // 位图绘制统一开双线性过滤，放大 emoji 时不出现颗粒/锯齿
    private final Paint pBmp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint pBg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pShadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pHint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pLine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pSceneLine = new Paint(Paint.ANTI_ALIAS_FLAG);  // 场景里的线条（STROKE）
    private final RectF pArcRect = new RectF();

    public GameView(Context ctx, Host host) {
        super(ctx);
        this.host = host;
        for (int i = 0; i < MAX_CARDS; i++) {
            cards[i] = new RectF();
        }
        for (int i = 0; i < feedAnimalRects.length; i++) {
            feedAnimalRects[i] = new RectF();
        }
        for (int i = 0; i < feedFoodRects.length; i++) {
            feedFoodRects[i] = new RectF();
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
        focusChosen = false;   // 回主页先展示模式选择（随机/专注），选专注再显示板块卡
        opts.clear();
        parts.clear();
        correctIdx = -1;
        nextRoundAt = 0L;
        partyPending = false;
        showShape = 0;
        pzDrag = null;
        pzPieces.clear();
        pzSlide = false;
        invalidate();
    }

    /** 启动随机混合模式：从全部板块随机抽题，一轮 10 题，难度递增。 */
    private void startRandom() {
        randomMode = true;
        randStep = 0;
        streak = 0;
        totalRight = 0;
        animalStep = 0;
        feedStep = 0;
        hideStep = 0;
        countStep = 0;
        parts.clear();
        lastTgt = -1;
        lastSayAt = 0L;
        // 先随机挑一个板块，再走它的出题逻辑
        nextRandomRound();
    }

    /** 随机模式：按 randStep 选板块并设好难度参数，然后走该板块的出题。 */
    private void nextRandomRound() {
        if (randStep >= RAND_ROUND) {
            // 满 10 题：庆祝后回主页
            screen = PARTY;
            burst(getWidth() / 2f, getHeight() * 0.40f);
            int ms = host.say("party");
            partyUntil = System.currentTimeMillis() + Math.max(3200L, ms + 900L);
            invalidate();
            return;
        }
        // 难度档：randStep 0~9 → 0~4，每档 2 题
        int level = Math.min(RAND_OPTS.length - 1, randStep / RAND_PER_LEVEL);
        int optsN = RAND_OPTS[level];

        // 随机选板块（尽量不和上一题相同）
        int pick = RAND_MODES[rnd.nextInt(RAND_MODES.length)];
        if (pick == lastRandMode && RAND_MODES.length > 1) {
            pick = RAND_MODES[rnd.nextInt(RAND_MODES.length)];
        }
        lastRandMode = pick;
        mode = pick;

        // 把难度参数按当前档位设置好，各板块原本的出题逻辑会读取这些参数
        animalStep = level * RAND_PER_LEVEL;   // 认一认：选项数 & 题型轮换
        feedStep = level * RAND_PER_LEVEL;     // 喂小动物：动物数
        hideStep = level * RAND_PER_LEVEL;     // 捉迷藏：遮挡程度
        countStep = randStep;                  // 数一数：数数量/认数字交替
        streak = level * RAND_PER_LEVEL;       // 拼图/翻翻牌/其他：难度档（2/6/12 等）
        randN = optsN;                         // 选择题选项数

        nextRound();
    }
    private int lastRandMode = -1;
    private int randN = 2;                     // 随机模式当前题的选项数

    private void startMode(int m) {
        mode = m;
        streak = 0;
        animalStep = 0;      // 认一认每次进来都从「2 选一」重新走一遍曲线
        feedStep = 0;        // 喂小动物同样从「2 只」重新走一遍曲线
        hideStep = 0;        // 捉迷藏从「露大半身」重新走难度曲线
        countStep = 0;       // 数一数从「数数量」题开始，和认数字交替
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
        if (mode == M_HIDE) {
            startHide();
            return;
        }
        screen = PLAY;
        opts.clear();
        correctIdx = -1;
        nextRoundAt = 0L;
        roundStartAt = System.currentTimeMillis();
        reminded = false;
        showShape = 0;

        // 选项数：随机模式按题号递增；数一数只支持 2/3 选项，clamp 到 3。
        // 认一认不用 n，它按 animalStep 走自己的 2/3/4/6/9 曲线。
        int n = randomMode ? (mode == M_COUNT ? Math.min(randN, 3) : randN)
                           : (streak < 2 ? 2 : 3);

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
                int tgt = FACE_IDX[rnd.nextInt(FACE_IDX.length)];
                curTgt = 2000 + tgt;
                List<Integer> idx = pickWithTarget(FACE_IDX, tgt, cnt);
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
                // 听叫声猜动物：屏幕不写字，语音先提示再播放真实动物叫声；
                // 选项仍是动物图，干扰项照旧从同类里挑
                int tgt = SOUND_TGT_IDX[rnd.nextInt(SOUND_TGT_IDX.length)];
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
            // 数一数：用户要求把「认数字」并进来，两种题型交替出：
            //   偶数题 = 数数量（苹果/鸡蛋/…），奇数题 = 认数字 1~10。
            boolean digitQuestion = (countStep % 2 == 1);
            if (digitQuestion) {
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
            } else {
                // 数数量：苹果/鸡蛋/面包/棒棒糖/三角形 五种物体混合出现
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
            }
            countStep++;
        } else if (mode == M_DIGIT) {
            // 认数字 1~10：从 10 个数字里抽 n 个，其中一个是答案
            // （主页入口已删除，此分支保留兼容，正常不会再触发）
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

    /** 从指定下标池里凑 n 个不同选项，保证 tgt 在里面（用于排除有歧义的表情）。 */
    private List<Integer> pickWithTarget(int[] pool, int tgt, int n) {
        List<Integer> chosen = new ArrayList<Integer>();
        chosen.add(tgt);
        List<Integer> rest = new ArrayList<Integer>();
        for (int k : pool) {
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
            if (pzSlide) {
                // 滑块拼图：不拖碎片，点空位上下左右的块挪一步。
                if (action == MotionEvent.ACTION_DOWN) {
                    downAt = System.currentTimeMillis();
                    if (homeBtn.contains(x, y)) {
                        goHome();
                        return true;
                    }
                    if (nextRoundAt == 0L) slTap(x, y);
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    downAt = 0L;
                }
                return true;
            }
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
            // 庆祝期所有牌都已配对，memTap 自己会忽略；不再在这里拦住宝宝的手指。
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

        if (mode == M_HIDE && screen == PLAY) {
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
            if (nextRoundAt > 0L || hideFoundAt > 0L) return true;
            // 捉迷藏选项用通用 cards 处理，落到下面的统一点击逻辑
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
            if (!focusChosen) {
                // 模式选择界面：点随机/专注
                if (randBtn.contains(x, y)) {
                    startRandom();
                } else if (focusBtn.contains(x, y)) {
                    focusChosen = true;
                    invalidate();
                }
                return true;
            }
            // 专注模式：点「返回选模式」或某张板块卡
            if (focusBtn.contains(x, y)) {
                focusChosen = false;
                invalidate();
                return true;
            }
            for (int i = 0; i < HOME_CARDS; i++) {
                if (cards[i] != null && cards[i].contains(x, y)) {
                    randomMode = false;   // 专注模式从板块进入
                    startMode(HOME_MODE[i]);
                    return true;
                }
            }
            return true;
        }

        if (screen == PARTY) {
            if (randomMode) {
                // 随机模式满 10 题庆祝时点屏幕 = 再玩一轮（randStep 必须归零，
                // 否则 randStep 停在 10，之后每答对一题都会又弹庆祝界面）。
                startRandom();
            } else {
                screen = PLAY;
                nextRound();
            }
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
            } else if (mode == M_COMPARE) {
                key = "p" + o.key + "c";       // 答对了！这个大，那个小
            } else if (mode == M_HIDE) {
                key = "a" + o.key + "c";       // 答对了！是XX（捕捉到躲着的动物）
                hideFound = true;
                hidePop = 1f;
                hideFoundAt = System.currentTimeMillis();
                burst(hideRect.centerX(), hideRect.top + hideRect.height() * 0.32f);
            } else if (mode == M_DIGIT || (mode == M_COUNT && o.kind == 3)) {
                // 认数字题（含并入数一数后的认数字交替题）
                key = "d" + o.count + "c";     // 答对了！3像耳朵听声音
                showShape = o.count;           // 播报期间展示「3像耳朵」的比喻图
            } else {
                // 数一数的答对语音是 {前缀}{数量}dc（gen_voice.py 生成），
                // 以前这里少写了 d，面包/棒棒糖/三角形三种根本没有 {数量}c，一直静音跳题。
                key = COUNT_KEYS[o.item] + o.count + "dc";   // 答对了！N个苹果/鸡蛋/面包…
            }
            // 等整段「答对了！…描述」播完再进下一题——描述句（叫声、安全提示、
            // 数字比喻）对认知很重要，不能掐。之前的停顿不是语音太长，而是
            // edge-tts 在每条语音尾部补了约 900ms 静音，加上这里又多等 400ms：
            // 答对语音已批量裁掉尾部静音，所以现在按真实时长 + 120ms 缓冲即可，
            // 语音一说完立刻进下一题，不再干等。
            int ms = host.say(key);
            if (mode != M_HIDE) {
                nextRoundAt = System.currentTimeMillis() + ms + 120L;
            }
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
        if (mode == M_HIDE && screen == PLAY && hideFoundAt > 0L) hot = true;
        if (hidePop > 0f) hot = true;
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
            // 配对成功的两张先亮够时间，让宝宝看清第二张是什么，再一起消失。
            for (int i = 0; i < memCount; i++) {
                if (memGoneAt[i] > 0L && t >= memGoneAt[i]) {
                    memGoneAt[i] = 0L;
                    memFlipped[i] = false;
                    memMatched[i] = true;
                    invalidate();
                }
            }
            // 不匹配的牌到点各自盖回——纯后台动作。期间宝宝新点的牌早已在
            // memTap 里立刻翻开并参与比对，不会被这段盖回挡住或排队。
            for (int i = 0; i < memCount; i++) {
                if (memOpenAt[i] > 0L && t >= memOpenAt[i] && !memMatched[i]) {
                    memFlipped[i] = false;
                    memOpenAt[i] = 0L;
                    invalidate();
                }
            }
        }

        if (mode == M_SORT && screen == PLAY) {
            // 咀嚼 + 肚子鼓起动画随时间回落
            boolean anim = false;
            for (int i = 0; i < feedAnimalN; i++) {
                if (feedChew[i] > 0f) {
                    feedChew[i] = Math.max(0f, feedChew[i] - dt / 900f);
                    anim = true;
                }
            }
            // 全部喂饱后只短暂停一下让彩花看得见，马上进下一轮。
            // 不再等表扬语音播完——宝宝不需要干等（语音会被下一轮的提示语自然接替）。
            if (feedDoneAt > 0L && t - feedDoneAt >= 600L) {
                feedDoneAt = 0L;
                totalRight++;
                if (randomMode) {
                    // 随机模式：本题完成，交给统一随机流程换板块
                    randStep++;
                    nextRandomRound();
                } else {
                    feedStep = (feedStep + 1) % ANIMAL_ROUND;   // 走完 9/9 那题回到 2 只
                    nextRoundAt = t + 60L;
                    if (feedStep == 0) partyPending = true;     // 满 10 题庆祝一次
                }
            }
            if (anim) invalidate();
        }

        if (mode == M_HIDE && screen == PLAY) {
            boolean anim = false;
            if (hidePop > 0f) {
                hidePop = Math.max(0f, hidePop - dt / 900f);
                anim = true;
            }
            // 找到后停约 1.5 秒看动物打招呼 + 听完表扬语音，再进下一题
            int ms = 0;
            if (hideFoundAt > 0L && t - hideFoundAt >= 1500L) {
                hideFoundAt = 0L;
                totalRight++;
                if (randomMode) {
                    // 随机模式：本题完成，交给统一随机流程换板块
                    randStep++;
                    nextRandomRound();
                } else {
                    hideStep = (hideStep + 1) % 10;
                    if (hideStep == 0) {
                        // 用户要求：捉迷藏满 10 题直接自动返回主页面
                        goHome();
                        return;
                    }
                    nextRoundAt = t + 60L;
                }
            }
            if (anim) invalidate();
        }

        if (nextRoundAt > 0L && t >= nextRoundAt) {
            nextRoundAt = 0L;
            if (randomMode) {
                // 随机模式：本题完成，题号+1，再随机抽下一板块（满 10 题进庆祝）
                randStep++;
                nextRandomRound();
            } else if (partyPending) {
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
        // 题目只在出题时念一遍（用户要求）。此前这里会在走神 15 秒后自动重念，
        // 做题过程中突然又响一遍很打扰，已移除；想再听由用户自己点「再听一遍」按钮。
    }

    private void drawHome(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        float pad = dp(16);

        pText.setColor(0xFFEF6C00);
        pText.setTextSize(Math.min(w, h) * 0.085f);
        drawCenter(c, "宝宝乐园", w / 2f, h * 0.115f);

        if (!focusChosen) {
            // 模式选择：两个大按钮
            float bw = w - pad * 2f;
            float bh = h * 0.22f;
            float gap = dp(20);
            randBtn.set(pad, h * 0.26f, pad + bw, h * 0.26f + bh);
            focusBtn.set(pad, randBtn.bottom + gap, pad + bw, randBtn.bottom + gap + bh);

            drawModeButton(c, randBtn, "🎲", "随机模式", "10题混合挑战", 0xFFEF6C00);
            drawModeButton(c, focusBtn, "🎯", "专注模式", "单独玩每个游戏", 0xFF1976D2);
            return;
        }

        // 专注模式：通用返回按钮（左上角圆形房子）+ 8 张板块卡
        drawHomeButton(c, pad);             // 画出左上角房子按钮，并设置 homeBtn
        focusBtn.set(homeBtn);              // 让返回点击区对齐房子按钮

        String[] icons = {"👀", "🎨", "🍎", "⚖️", "🧩", "🃏", "🍚", "🙈"};
        String[] names = {"认一认", "认颜色", "数一数", "比一比",
                "拼图", "翻翻牌", "喂小动物", "捉迷藏"};

        float top = h * 0.20f;
        float bottom = h * 0.92f;
        float gap = dp(12);
        float cw = (w - pad * 2 - gap) / 2f;
        // 8 张卡片 = 4 行 × 2 列（认数字已并入数一数）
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

    /** 主页的模式选择大按钮。 */
    private void drawModeButton(Canvas c, RectF r, String icon, String name,
                                String sub, int color) {
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(color);
        c.drawRoundRect(r, dp(24), dp(24), pFill);
        pText.setColor(0xFFFFFFFF);
        pText.setTextSize(Math.min(r.width(), r.height()) * 0.30f);
        drawCenter(c, icon, r.centerX(), r.top + r.height() * 0.32f);
        pText.setTextSize(Math.min(r.width(), r.height()) * 0.16f);
        drawCenter(c, name, r.centerX(), r.top + r.height() * 0.62f);
        pText.setTextSize(Math.min(r.width(), r.height()) * 0.085f);
        drawCenter(c, sub, r.centerX(), r.top + r.height() * 0.82f);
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

    /** 左上角回主页按钮。抽成方法，供捉迷藏在铺满全屏的草地之后再画一次。 */
    private void drawHomeButton(Canvas c, float pad) {
        float bs = dp(46);
        homeBtn.set(pad, pad, pad + bs, pad + bs);
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0x33000000);
        c.drawCircle(homeBtn.centerX(), homeBtn.centerY(), bs / 2f, pFill);
        pText.setColor(0xFFFFFFFF);
        pText.setTextSize(bs * 0.46f);
        drawCenter(c, "\uD83C\uDFE0", homeBtn.centerX(), homeBtn.centerY());
    }

    private void drawPlay(Canvas c, long t) {
        int w = getWidth();
        int h = getHeight();
        float pad = dp(16);

        // 左上角回主页（捉迷藏的草地会铺满全屏盖住它，drawHide 里会再画一次）
        if (mode != M_HIDE) drawHomeButton(c, pad);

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
        if (mode == M_HIDE) {
            drawHide(c, t);
            // 捉迷藏的提示文字画在草地之上
            float ty2 = Math.max(homeBtn.bottom + dp(10), h * 0.095f);
            pText.setColor(0xFF1B5E20);
            pText.setTextSize(Math.min(w, h) * 0.060f);
            drawCenter(c, prompt, w / 2f, ty2);
            // 不 return：下面接着画下半屏的动物选项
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
        if (mode != M_HIDE) {
            drawCenter(c, prompt, w / 2f, ty);
        }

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
        // 捉迷藏：选项只占下半屏，上半屏留给草地和灌木
        float top = (mode == M_HIDE) ? h * 0.56f : (ty + dp(20));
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
            // 动物选项统一走标准化 PNG：系统字体的 emoji 字形在部分设备墨迹偏右下，
            // 与走 PNG 兜底的动物位置不一致。统一 PNG 后所有动物都居中、大小一致。
            float size = Math.min(r.width(), r.height()) * 0.51f;
            drawEmojiBox(c, o.emoji, cx, cy, size);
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
                    drawTriangleCheese(c, sx, sy, sz);   // 三角形奶酪：系统无对应 emoji，保留手绘
                } else if (o.item == 2) {
                    drawBread(c, sx, sy, sz);            // 面包：保留手绘
                } else if (o.item == 1) {
                    drawEgg(c, sx, sy, sz);              // 鸡蛋：保留手绘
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
            float side = Math.min(r.width(), r.height()) * 0.84f;
            // AI 生成的表情图，特征夸张，孩子一眼能认出；图片缺失时退回手绘版
            if (img("face" + o.key) != null) {
                drawImg(c, "face" + o.key, cx, cy, side, side);
            } else {
                drawFace(c, cx, cy, Math.min(r.width(), r.height()), o.key);
            }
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
            // 高 / 矮：两个一样宽、一样颜色的小朋友，脚底对齐，只差身高
            drawCompareKid(c, cx, cy + h * 0.30f, w, h, side == 0);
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
            // 长 / 短：两根一样粗的木棍横着放，一根明显长一根明显短
            drawCompareLog(c, cx, cy, w * (side == 0 ? 0.86f : 0.40f),
                    Math.min(w, h) * 0.19f, false);
        } else {
            // 粗 / 细：两根一样长的木棍竖着放，一根明显粗一根明显细
            drawCompareLog(c, cx, cy, h * 0.60f,
                    w * (side == 0 ? 0.40f : 0.13f), true);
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

    /** 比一比·高矮专用：两个一样宽、一样颜色的小朋友，脚底对齐，只差身高。
     *  颜色/宽度/五官完全一致，唯一的差别就是高矮，避免宝宝靠颜色或胖瘦猜。 */
    private void drawCompareKid(Canvas c, float cx, float footY,
                                float w, float h, boolean tall) {
        float totalH = h * (tall ? 0.80f : 0.46f);   // 总身高，高矮差明显
        float topY = footY - totalH;
        float headR = totalH * 0.16f;                // 头随身高等比变化，比例不变
        float headY = topY + headR;
        float bodyTop = headY + headR * 0.92f;
        float bodyBot = footY - totalH * 0.16f;
        float bodyW = Math.max(dp(20), w * 0.30f);   // 身体同宽（两个都一样）
        float legTop = bodyBot;

        pFill.setStyle(Paint.Style.FILL);
        pFill.setAlpha(255);
        pFill.setShader(null);
        // 腿（深色短裤 + 小腿）
        pFill.setColor(0xFF37474F);
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(Math.max(dp(5), bodyW * 0.22f));
        c.drawLine(cx - bodyW * 0.20f, legTop, cx - bodyW * 0.20f, footY - dp(3), pFill);
        c.drawLine(cx + bodyW * 0.20f, legTop, cx + bodyW * 0.20f, footY - dp(3), pFill);
        // 鞋
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFF263238);
        c.drawOval(new RectF(cx - bodyW * 0.42f, footY - dp(9),
                cx - bodyW * 0.02f, footY), pFill);
        c.drawOval(new RectF(cx + bodyW * 0.02f, footY - dp(9),
                cx + bodyW * 0.42f, footY), pFill);
        // 身体（统一蓝色上衣）
        pFill.setColor(0xFF42A5F5);
        c.drawRoundRect(new RectF(cx - bodyW / 2f, bodyTop,
                cx + bodyW / 2f, bodyBot), bodyW * 0.26f, bodyW * 0.26f, pFill);
        // 手臂
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(Math.max(dp(4), bodyW * 0.18f));
        pFill.setColor(0xFFFFCCBC);
        c.drawLine(cx - bodyW / 2f, bodyTop + totalH * 0.04f,
                cx - bodyW / 2f - bodyW * 0.16f, bodyBot - totalH * 0.05f, pFill);
        c.drawLine(cx + bodyW / 2f, bodyTop + totalH * 0.04f,
                cx + bodyW / 2f + bodyW * 0.16f, bodyBot - totalH * 0.05f, pFill);
        // 头 + 五官
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFFFFCCBC);
        c.drawCircle(cx, headY, headR, pFill);
        // 头发
        pFill.setColor(0xFF4E342E);
        c.drawArc(new RectF(cx - headR, headY - headR, cx + headR, headY + headR),
                185f, 170f, true, pFill);
        // 眼睛 + 笑嘴
        pFill.setColor(0xFF3E2723);
        c.drawCircle(cx - headR * 0.34f, headY + headR * 0.06f, headR * 0.10f, pFill);
        c.drawCircle(cx + headR * 0.34f, headY + headR * 0.06f, headR * 0.10f, pFill);
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(Math.max(dp(1.5f), headR * 0.09f));
        c.drawArc(new RectF(cx - headR * 0.42f, headY + headR * 0.14f,
                cx + headR * 0.42f, headY + headR * 0.62f), 15f, 150f, false, pFill);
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

    /** 比一比·长短/粗细专用：一根立体小木棍，端面画年轮，宝宝一眼能认出是"一根木头"。
     *  vertical=true 竖直摆（粗细题：一样高，只差直径）；false 横着摆（长短题：一样粗，只差长度）。 */
    private void drawCompareLog(Canvas c, float cx, float cy,
                                float len, float thick, boolean vertical) {
        pFill.setStyle(Paint.Style.FILL);
        pFill.setAlpha(255);
        pFill.setShader(null);

        // 端面椭圆的"进深"（短轴）：竖直木棍顶面扁椭圆，横放木棍右端窄椭圆。
        // 关键：端面在长轴方向必须和木身等宽/等高（=thick），否则两侧会露出木身方角。
        float inset = thick * 0.42f;
        float bodyW, bodyH, capX, capY, capW, capH;
        RectF body;
        if (vertical) {
            capW = thick;  capH = inset;
            capX = cx;     capY = cy - len / 2f + inset / 2f;   // 顶面椭圆中心
            bodyW = thick; bodyH = len - inset / 2f;
            body = new RectF(cx - bodyW / 2f, capY, cx + bodyW / 2f, capY + bodyH);
        } else {
            capW = inset;  capH = thick;
            capX = cx + len / 2f - inset / 2f;  capY = cy;      // 右端椭圆中心
            bodyW = len - inset / 2f;  bodyH = thick;
            body = new RectF(cx - len / 2f, cy - thick / 2f,
                    cx - len / 2f + bodyW, cy + thick / 2f);
        }

        // 木身渐变（无阴影）：竖直棍横向渐变、横放棍纵向渐变，做出圆柱立体感
        int c0 = 0xFFC68A4E, c1 = 0xFFA6652F, c2 = 0xFF7E4A1E;
        Shader wood = vertical
                ? new LinearGradient(body.left, 0, body.right, 0,
                        new int[]{c2, c0, c1}, new float[]{0f, 0.34f, 1f}, Shader.TileMode.CLAMP)
                : new LinearGradient(0, body.top, 0, body.bottom,
                        new int[]{c0, c1, c2}, new float[]{0f, 0.42f, 1f}, Shader.TileMode.CLAMP);

        // 底端封口：用和木身完全相同的渐变画半椭圆，先画椭圆再让木身矩形盖住上半，
        // 露出的半圆和柱体同色无缝，圆润收尾（不是平底、也不是阴影）。
        float tailX = vertical ? cx : body.left;
        float tailY = vertical ? body.bottom : cy;
        pFill.setShader(wood);
        c.drawOval(new RectF(tailX - capW / 2f, tailY - capH / 2f,
                tailX + capW / 2f, tailY + capH / 2f), pFill);
        c.drawRect(body, pFill);
        pFill.setShader(null);

        // 端面（圆木横截面）：浅色椭圆 + 两圈年轮，和木身等宽所以没有多余角
        pFill.setColor(0xFFE8BF86);
        c.drawOval(new RectF(capX - capW / 2f, capY - capH / 2f,
                capX + capW / 2f, capY + capH / 2f), pFill);
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(Math.max(dp(1.5f), thick * 0.035f));
        pFill.setColor(0xFFB98345);
        c.drawOval(new RectF(capX - capW * 0.34f, capY - capH * 0.34f,
                capX + capW * 0.34f, capY + capH * 0.34f), pFill);
        c.drawOval(new RectF(capX - capW * 0.16f, capY - capH * 0.16f,
                capX + capW * 0.16f, capY + capH * 0.16f), pFill);
        pFill.setStyle(Paint.Style.FILL);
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
        } else if ("@giraffe".equals(marker)) {
            drawIconGiraffe(c, cx, cy, s);
        } else if ("@duck".equals(marker)) {
            drawIconDuck(c, cx, cy, s);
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

    /** 长颈鹿：黄色长脖子 + 棕色斑块 + 犄角 + 小脸，手绘保证任何字体下都能认出。 */
    /** 长颈鹿：侧身站姿，修长斜颈、头顶带毛球的角（ossicone）、叶形耳、
     *  真实的长颈鹿网状斑纹、颈鬃、四条腿和带毛球的尾巴。整体尽量精美像真。 */
    private void drawIconGiraffe(Canvas c, float cx, float cy, float s) {
        pFill.setStyle(Paint.Style.FILL);
        pFill.setAlpha(255);
        pFill.setShader(null);

        // ---- 尾巴（画在身体后面）：弯曲的尾杆 + 末端深色毛球 ----
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.028f);
        pFill.setStrokeCap(Paint.Cap.ROUND);
        pFill.setColor(0xFFD99A2B);
        Path tail = new Path();
        tail.moveTo(cx - s * 0.24f, cy + s * 0.14f);
        tail.quadTo(cx - s * 0.40f, cy + s * 0.20f, cx - s * 0.40f, cy + s * 0.38f);
        c.drawPath(tail, pFill);
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFF7A4A24);
        c.drawOval(new RectF(cx - s * 0.45f, cy + s * 0.34f,
                cx - s * 0.35f, cy + s * 0.46f), pFill);

        // ---- 四条腿：两前两后，细长圆角，深色蹄 ----
        float[][] legs = {
                {-0.26f, 0.30f, 0.50f}, {-0.12f, 0.32f, 0.51f},
                {0.04f, 0.30f, 0.50f}, {0.18f, 0.28f, 0.49f},
        };
        pFill.setColor(0xFFEBAE2E);
        for (float[] lg : legs) {
            float lx = cx + lg[0] * s;
            c.drawRoundRect(new RectF(lx - s * 0.045f, cy + lg[1] * s,
                    lx + s * 0.045f, cy + lg[2] * s), s * 0.03f, s * 0.03f, pFill);
        }
        pFill.setColor(0xFF6B3F1C);
        for (float[] lg : legs) {
            float lx = cx + lg[0] * s;
            c.drawRoundRect(new RectF(lx - s * 0.05f, cy + (lg[2] - 0.03f) * s,
                    lx + s * 0.05f, cy + (lg[2] + 0.01f) * s), s * 0.015f, s * 0.015f, pFill);
        }

        // ---- 身体：金黄椭圆，下缘一点橙色阴影 ----
        pFill.setColor(0xFFE8A52C);
        c.drawOval(new RectF(cx - s * 0.30f, cy + s * 0.02f,
                cx + s * 0.26f, cy + s * 0.36f), pFill);
        pFill.setColor(0xFFF5C344);
        c.drawOval(new RectF(cx - s * 0.29f, cy + s * 0.01f,
                cx + s * 0.25f, cy + s * 0.31f), pFill);

        // ---- 长脖子：从肩部斜升到头，上窄下宽 ----
        Path neck = new Path();
        neck.moveTo(cx + s * 0.06f, cy + s * 0.18f);   // 后根
        neck.lineTo(cx + s * 0.24f, cy - s * 0.36f);   // 后上
        neck.lineTo(cx + s * 0.44f, cy - s * 0.30f);   // 前上
        neck.lineTo(cx + s * 0.20f, cy + s * 0.20f);   // 前根
        neck.close();
        pFill.setColor(0xFFF5C344);
        c.drawPath(neck, pFill);
        // 颈部阴影（沿前缘一条深色带，增加立体感）
        pFill.setColor(0xFFE8A52C);
        Path neckShade = new Path();
        neckShade.moveTo(cx + s * 0.16f, cy + s * 0.20f);
        neckShade.lineTo(cx + s * 0.40f, cy - s * 0.30f);
        neckShade.lineTo(cx + s * 0.44f, cy - s * 0.30f);
        neckShade.lineTo(cx + s * 0.20f, cy + s * 0.20f);
        neckShade.close();
        c.drawPath(neckShade, pFill);

        // ---- 颈鬃：沿脖子后缘一排短深棕毛 ----
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.018f);
        pFill.setStrokeCap(Paint.Cap.ROUND);
        pFill.setColor(0xFF8A5326);
        for (int i = 0; i < 6; i++) {
            float t = i / 5f;
            float bx = cx + s * (0.08f + 0.16f * t);
            float by = cy + s * (0.16f - 0.52f * t);
            c.drawLine(bx, by, bx - s * 0.05f, by - s * 0.015f, pFill);
        }
        pFill.setStyle(Paint.Style.FILL);
        pFill.setStrokeCap(Paint.Cap.BUTT);

        // ---- 网状斑纹：身体和脖子上不规则多边形斑块，浅色描边 ----
        // {x, y, 半径, 相位}
        float[][] spots = {
                {-0.22f, 0.14f, 0.052f, 0f}, {-0.09f, 0.08f, 0.056f, 1f},
                {0.06f, 0.14f, 0.050f, 2f}, {-0.17f, 0.27f, 0.054f, 1f},
                {0.00f, 0.26f, 0.048f, 0f}, {0.15f, 0.22f, 0.042f, 2f},
                {0.12f, 0.02f, 0.040f, 1f}, {0.19f, -0.10f, 0.038f, 0f},
                {0.26f, -0.22f, 0.034f, 2f}, {0.33f, -0.32f, 0.028f, 1f},
                {0.30f, -0.02f, 0.030f, 0f}, {-0.25f, 0.34f, 0.030f, 2f},
        };
        pSceneLine.setColor(0xFFFBE0A8);
        pSceneLine.setStrokeWidth(Math.max(dp(1f), s * 0.012f));
        for (float[] sp : spots) {
            float x = cx + sp[0] * s, y = cy + sp[1] * s, r = sp[2] * s;
            Path poly = new Path();
            for (int i = 0; i < 6; i++) {
                double ang = i * Math.PI / 3 + sp[3] * 0.5;
                float rr = r * (0.86f + 0.14f * ((i + (int) sp[3]) % 3));
                float px = x + (float) (Math.cos(ang) * rr);
                float py = y + (float) (Math.sin(ang) * rr * 0.86f);
                if (i == 0) poly.moveTo(px, py); else poly.lineTo(px, py);
            }
            poly.close();
            pFill.setColor(0xFF9B5D2A);
            c.drawPath(poly, pFill);
            c.drawPath(poly, pSceneLine);
        }

        // ---- 头：从脖顶伸出的长头，口鼻朝右 ----
        Path head = new Path();
        head.moveTo(cx + s * 0.30f, cy - s * 0.42f);
        head.quadTo(cx + s * 0.46f, cy - s * 0.48f, cx + s * 0.54f, cy - s * 0.38f);
        head.quadTo(cx + s * 0.60f, cy - s * 0.32f, cx + s * 0.56f, cy - s * 0.26f);
        head.quadTo(cx + s * 0.40f, cy - s * 0.26f, cx + s * 0.30f, cy - s * 0.32f);
        head.close();
        pFill.setColor(0xFFF5C344);
        c.drawPath(head, pFill);
        // 口鼻（浅米色）
        pFill.setColor(0xFFEBD09A);
        c.drawOval(new RectF(cx + s * 0.48f, cy - s * 0.38f,
                cx + s * 0.59f, cy - s * 0.27f), pFill);
        // 鼻孔
        pFill.setColor(0xFF7A4A24);
        c.drawCircle(cx + s * 0.55f, cy - s * 0.31f, s * 0.012f, pFill);
        // 嘴缝
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.012f);
        pFill.setColor(0xFF8A5326);
        c.drawLine(cx + s * 0.50f, cy - s * 0.26f, cx + s * 0.57f, cy - s * 0.27f, pFill);
        pFill.setStyle(Paint.Style.FILL);

        // 耳朵（叶形，深棕内耳）
        pFill.setColor(0xFFE8A52C);
        Path ear = new Path();
        ear.moveTo(cx + s * 0.28f, cy - s * 0.40f);
        ear.quadTo(cx + s * 0.16f, cy - s * 0.48f, cx + s * 0.22f, cy - s * 0.28f);
        ear.quadTo(cx + s * 0.26f, cy - s * 0.30f, cx + s * 0.28f, cy - s * 0.40f);
        ear.close();
        c.drawPath(ear, pFill);
        pFill.setColor(0xFFC9843A);
        c.drawOval(new RectF(cx + s * 0.20f, cy - s * 0.41f,
                cx + s * 0.27f, cy - s * 0.31f), pFill);

        // 头顶两只带毛球的角（ossicone）
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(s * 0.030f);
        pFill.setStrokeCap(Paint.Cap.ROUND);
        pFill.setColor(0xFFB57A38);
        c.drawLine(cx + s * 0.36f, cy - s * 0.44f, cx + s * 0.35f, cy - s * 0.56f, pFill);
        c.drawLine(cx + s * 0.47f, cy - s * 0.41f, cx + s * 0.49f, cy - s * 0.53f, pFill);
        pFill.setStyle(Paint.Style.FILL);
        pFill.setStrokeCap(Paint.Cap.BUTT);
        pFill.setColor(0xFF7A4A24);
        c.drawCircle(cx + s * 0.35f, cy - s * 0.57f, s * 0.032f, pFill);
        c.drawCircle(cx + s * 0.49f, cy - s * 0.54f, s * 0.032f, pFill);

        // 眼睛：眼白 + 深色瞳孔 + 高光，长睫毛
        pFill.setColor(0xFFFFFFFF);
        c.drawOval(new RectF(cx + s * 0.40f, cy - s * 0.41f,
                cx + s * 0.50f, cy - s * 0.33f), pFill);
        pFill.setColor(0xFF3B2312);
        c.drawOval(new RectF(cx + s * 0.44f, cy - s * 0.40f,
                cx + s * 0.50f, cy - s * 0.34f), pFill);
        pFill.setColor(0xFFFFFFFF);
        c.drawCircle(cx + s * 0.455f, cy - s * 0.385f, s * 0.009f, pFill);
    }

    /** 小鸭：黄色圆身体 + 白脸 HT 扁嘴 + 小翅膀，手绘避免 🦆 在部分字体显示成 X。 */
    private void drawIconDuck(Canvas c, float cx, float cy, float s) {
        pFill.setStyle(Paint.Style.FILL);
        pFill.setAlpha(255);
        pFill.setShader(null);
        // 身体（椭圆，黄）
        pFill.setColor(0xFFFFD21A);
        c.drawOval(new RectF(cx - s * 0.34f, cy - s * 0.06f,
                cx + s * 0.34f, cy + s * 0.42f), pFill);
        // 尾巴（身体左上翘起的小尖）
        Path tail = new Path();
        tail.moveTo(cx - s * 0.30f, cy + s * 0.04f);
        tail.lineTo(cx - s * 0.48f, cy - s * 0.12f);
        tail.lineTo(cx - s * 0.26f, cy - s * 0.02f);
        tail.close();
        c.drawPath(tail, pFill);
        // 脖子 + 头（右上）
        Path neck = new Path();
        neck.moveTo(cx + s * 0.10f, cy - s * 0.02f);
        neck.lineTo(cx + s * 0.22f, cy - s * 0.34f);
        neck.lineTo(cx + s * 0.42f, cy - s * 0.30f);
        neck.lineTo(cx + s * 0.24f, cy + s * 0.06f);
        neck.close();
        c.drawPath(neck, pFill);
        pFill.setColor(0xFFFFDD33);
        c.drawCircle(cx + s * 0.30f, cy - s * 0.40f, s * 0.20f, pFill);
        // 扁嘴（橘色，向右伸出）
        pFill.setColor(0xFFFF8F24);
        c.drawOval(new RectF(cx + s * 0.38f, cy - s * 0.36f,
                cx + s * 0.64f, cy - s * 0.22f), pFill);
        pFill.setColor(0xFFE67A12);
        c.drawOval(new RectF(cx + s * 0.38f, cy - s * 0.29f,
                cx + s * 0.60f, cy - s * 0.20f), pFill);
        // 翅膀（身体上一片浅黄弧）
        pFill.setColor(0xFFFFE45C);
        Path wing = new Path();
        wing.moveTo(cx - s * 0.10f, cy + s * 0.14f);
        wing.quadTo(cx + s * 0.08f, cy + s * 0.10f, cx + s * 0.14f, cy + s * 0.28f);
        wing.quadTo(cx - s * 0.02f, cy + s * 0.34f, cx - s * 0.10f, cy + s * 0.14f);
        wing.close();
        c.drawPath(wing, pFill);
        // 眼睛
        pFill.setColor(0xFF3E2723);
        c.drawCircle(cx + s * 0.35f, cy - s * 0.44f, s * 0.026f, pFill);
        // 脚（橘色小蹼）
        pFill.setColor(0xFFFF8F24);
        c.drawOval(new RectF(cx - s * 0.06f, cy + s * 0.40f,
                cx + s * 0.08f, cy + s * 0.48f), pFill);
        c.drawOval(new RectF(cx + s * 0.12f, cy + s * 0.40f,
                cx + s * 0.26f, cy + s * 0.48f), pFill);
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

        // 天空按 3 列不同深浅，避免中间行两块纯天空完全一样
        float gTop = S * 0.66f;
        int[] skyCols = {0xFFB3E5FC, 0xFF81D4FA, 0xFF4FC3F7}; // 左浅 中 右深
        for (int col = 0; col < 3; col++) {
            p.setColor(skyCols[col]);
            c.drawRect(col * S / 3f, 0, (col + 1) * S / 3f, gTop, p);
        }

        // 太阳和云，让每个格子都有内容，不会出现大片空白碎片
        p.setColor(0xFFFFE082);
        c.drawCircle(S * 0.83f, S * 0.15f, S * 0.075f, p);
        p.setColor(0xCCFFFFFF);
        c.drawCircle(S * 0.20f, S * 0.17f, S * 0.060f, p);
        c.drawCircle(S * 0.28f, S * 0.145f, S * 0.072f, p);
        c.drawCircle(S * 0.36f, S * 0.175f, S * 0.055f, p);

        // 中行两格再各加一个小图案：中间气球、右边小鸟，彻底区分两块天空
        p.setColor(0xFFEF5350);
        c.drawCircle(S * 0.50f, S * 0.40f, S * 0.035f, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(S * 0.006f);
        p.setColor(0xFF616161);
        c.drawLine(S * 0.50f, S * 0.435f, S * 0.49f, S * 0.49f, p);
        p.setStrokeWidth(S * 0.012f);
        p.setColor(0xFF37474F);
        Path bird = new Path();
        bird.moveTo(S * 0.72f, S * 0.40f);
        bird.quadTo(S * 0.77f, S * 0.35f, S * 0.82f, S * 0.40f);
        bird.quadTo(S * 0.87f, S * 0.35f, S * 0.92f, S * 0.40f);
        c.drawPath(bird, p);
        p.setStyle(Paint.Style.FILL);

        // 草地：按 3 列用不同深浅的绿，让底部三块拼图各不相同
        // （原来整行纯色，切出来是 3 个一模一样的绿块，宝宝分不清放哪）
        int[] grassCols = {0xFFC5E8A0, 0xFFA5D66A, 0xFF8FC95A}; // 左浅 中 右深
        for (int col = 0; col < 3; col++) {
            p.setColor(grassCols[col]);
            c.drawRect(col * S / 3f, gTop, (col + 1) * S / 3f, S, p);
        }
        p.setColor(0xFF7CB342);
        c.drawRect(0, gTop, S, S * 0.685f, p);

        // 每列一个小图案，进一步区分三块（小花 / 蘑菇 / 小草丛），都在草地范围内
        drawPuzzleGrassDecor(c, p, S);

        // 主体
        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setTextSize(S * 0.60f);
        String e = ANIMALS[pic][0];
        String png = emojiPngName(e);
        Bitmap emo = png == null ? null : img(png);
        if (emo != null) {
            float es = S * 0.60f;
            float sc = es / emo.getHeight();
            float ew = emo.getWidth() * sc;
            Paint ep = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            RectF edst = new RectF(S / 2f - ew / 2f, S * 0.60f - es / 2f,
                    S / 2f + ew / 2f, S * 0.60f + es / 2f);
            c.drawBitmap(emo, null, edst, ep);
        } else {
            Paint.FontMetrics fm = tp.getFontMetrics();
            c.drawText(e, S / 2f, S * 0.60f - (fm.ascent + fm.descent) / 2f, tp);
        }

        return b;
    }

    /** 拼图专用目标图：一个大大清楚的图案 + 纯色底，没有天空/草地杂物，目标一眼可见。 */
    private Bitmap simplePuzzleBitmap(int pic) {
        final int S = 720;
        Bitmap b = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.FILL);
        p.setColor(SLIDE_BG[pic % SLIDE_BG.length]);
        c.drawRect(0, 0, S, S, p);

        // 一个大图案占满画面，每块都是它的一部分，拼回去的目标非常明确
        String e = ANIMALS[pic][0];
        String png = emojiPngName(e);
        Bitmap emo = png == null ? null : img(png);
        float es = S * 0.90f;
        if (emo != null) {
            float sc = es / emo.getHeight();
            float ew = emo.getWidth() * sc;
            if (ew > S * 0.94f) {
                sc = S * 0.94f / emo.getWidth();
                ew = S * 0.94f;
                es = emo.getHeight() * sc;
            }
            RectF dst = new RectF(S / 2f - ew / 2f, S / 2f - es / 2f,
                    S / 2f + ew / 2f, S / 2f + es / 2f);
            Paint ep = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            c.drawBitmap(emo, null, dst, ep);
        } else {
            p.setColor(0xFF263238);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(es);
            Paint.FontMetrics fm = p.getFontMetrics();
            c.drawText(e, S / 2f, S / 2f - (fm.ascent + fm.descent) / 2f, p);
        }
        return b;
    }

    /** 拼图草地三列各画一个不同小图案，避免底部三块拼图完全相同。 */
    private void drawPuzzleGrassDecor(Canvas c, Paint p, int S) {
        float gTop = S * 0.66f;
        // 左列：两朵小花（白 + 粉），放在左格中心 x=S/6
        float lx = S / 6f;
        p.setStyle(Paint.Style.FILL);
        puzzleFlower(c, p, lx - S * 0.05f, gTop + S * 0.14f, S * 0.045f, 0xFFFFFFFF);
        puzzleFlower(c, p, lx + S * 0.07f, gTop + S * 0.24f, S * 0.038f, 0xFFF48FB1);

        // 右列：一丛小草 + 一朵黄花，放在右格中心 x=5S/6
        float rx = S * 5f / 6f;
        p.setColor(0xFF66BB6A);
        for (int i = -2; i <= 2; i++) {
            float bx = rx + i * S * 0.022f;
            float tipX = rx + i * S * 0.045f;
            Path blade = new Path();
            blade.moveTo(bx - S * 0.008f, gTop + S * 0.30f);
            blade.quadTo(tipX, gTop + S * 0.18f, tipX + S * 0.01f, gTop + S * 0.14f);
            blade.quadTo(tipX, gTop + S * 0.20f, bx + S * 0.008f, gTop + S * 0.30f);
            blade.close();
            c.drawPath(blade, p);
        }
        puzzleFlower(c, p, rx + S * 0.02f, gTop + S * 0.10f, S * 0.042f, 0xFFFFD54F);

        // 中列：一个小蘑菇，放在中格中心 x=S/2、草地偏下（主体 emoji 底边在 ~0.90S，
        // 这里放 0.86S 处，多数动物脚下仍能看到一点）
        float mx = S / 2f;
        float my = gTop + S * 0.26f;
        p.setColor(0xFFFFF3E0);
        c.drawRect(mx - S * 0.018f, my, mx + S * 0.018f, my + S * 0.045f, p);
        p.setColor(0xFFE57373);
        c.drawArc(new RectF(mx - S * 0.045f, my - S * 0.030f,
                mx + S * 0.045f, my + S * 0.018f), 180f, 180f, true, p);
        p.setColor(0xFFFFFFFF);
        c.drawCircle(mx - S * 0.018f, my - S * 0.008f, S * 0.007f, p);
        c.drawCircle(mx + S * 0.016f, my - S * 0.012f, S * 0.006f, p);
    }

    /** 拼图草地装饰用小花：五瓣 + 黄色花芯。 */
    private void puzzleFlower(Canvas c, Paint p, float cx, float cy, float r, int color) {
        p.setColor(color);
        for (int k = 0; k < 5; k++) {
            double a = k * Math.PI * 2.0 / 5.0;
            c.drawCircle(cx + (float) Math.cos(a) * r * 0.55f,
                    cy + (float) Math.sin(a) * r * 0.55f, r * 0.45f, p);
        }
        p.setColor(0xFFFFD54F);
        c.drawCircle(cx, cy, r * 0.38f, p);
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
            memOpenAt[i] = 0L;
            memGoneAt[i] = 0L;
        }
        memMatches = 0;
        memBusyUntil = 0L;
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
            if (memMatched[i]) {
                // 配对成功：两张卡连同淡色空位一起消失，这里什么都不画。
                continue;
            }
            float sc = 1f + memPop[i] * 0.10f;
            c.save();
            c.translate(r.centerX(), r.centerY());
            c.scale(sc, sc);
            c.translate(-r.centerX(), -r.centerY());
            if (memFlipped[i]) {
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
        drawAnimalOnCard(c, k, r, 1f);
    }

    /** scale：喂小动物卡片里动物偏小，用 >1 放大；其它玩法保持 1。 */
    private void drawAnimalOnCard(Canvas c, int k, RectF r, float scale) {
        String e = ANIMALS[k][0];
        float size = Math.min(r.width(), r.height()) * 0.68f * scale;
        if ("@moth".equals(e)) {
            drawMoth(c, r.centerX(), r.centerY(), size);
        } else if (e.startsWith("@")) {
            drawCustomAnimal(c, e, r.centerX(), r.centerY(), size);
        } else {
            // 和选项卡、翻翻牌、喂小动物统一走标准化 PNG：
            // 系统字体在 MuMu 上的 🐛 是橙红色那条，打包 PNG 是绿色带条纹那条，
            // 同一个动物在两处显示不同版本，宝宝会认成两只不同的虫。
            drawEmojiBox(c, e, r.centerX(), r.centerY(), size * 0.82f);
        }
    }

    private void memTap(int i) {
        if (memMatched[i] || memFlipped[i]) return;
        // 全部配对后的庆祝期，牌都已经亮着；点了也只忽略，不会卡住游戏。
        if (nextRoundAt > 0L) return;
        // 配对成功后的短暂展示期：让两张亮完再消失，期间第三张点不进来。
        if (System.currentTimeMillis() < memBusyUntil) return;

        // 第一动作永远是「立刻翻开这张」，绝不为语音或计时让路。
        memFlipped[i] = true;
        memPop[i] = 1f;
        memOpenAt[i] = 0L;   // 0 = 正翻开等配对，保持亮着，不盖回
        invalidate();

        // 找另一张翻着、还没配对、也正等着配对的牌来比对。
        int a = -1;
        for (int j = 0; j < memCount; j++) {
            if (j != i && memFlipped[j] && !memMatched[j] && memOpenAt[j] == 0L) {
                a = j;
                break;
            }
        }
        if (a < 0) return;   // 场上只有这一张翻着，保持翻开等宝宝点下一张
        if (memIds[a] == memIds[i]) {
            // 先让第二张完整亮出来（含翻开缩放动画），再安排两张一起消失。
            long now = System.currentTimeMillis();
            long goneAt = now + 600L;
            memGoneAt[a] = goneAt;
            memGoneAt[i] = goneAt;
            memBusyUntil = goneAt;
            memMatches++;
            burst(cards[i].centerX(), cards[i].centerY(), 18);
            int ms = host.say("a" + memIds[i] + "c");
            if (memMatches >= memCount / 2) {
                streak++;
                totalRight++;
                // 至少等卡牌消失后再进下一轮；语音更长就等语音播完。
                nextRoundAt = Math.max(goneAt + 80L, now + ms + 120L);
                if (streak >= 10) {
                    streak = 0;
                    partyPending = true;
                }
            }
        } else {
            // 不匹配：两张各自延时盖回。这里不设全局 busy、不排队，
            // 宝宝在这 600ms 里点任何别的牌都会立刻翻开、正常参与配对。
            long backAt = System.currentTimeMillis() + 600L;
            memOpenAt[a] = backAt;
            memOpenAt[i] = backAt;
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

        // 难度只体现在动物数，固定 10 题曲线：2/2/3/3/4/4/6/6/9/9（和认一认一致）。
        // 复用 ANIMAL_OPTS={2,3,4,6,9}、每档 2 题，第 11 题回到 2 只。
        int level = Math.min(ANIMAL_OPTS.length - 1, feedStep / ANIMAL_PER_LEVEL);
        feedAnimalN = ANIMAL_OPTS[level];

        // 随机抽不重复的动物-食物对
        List<Integer> pairs = new ArrayList<Integer>();
        for (int i = 0; i < FEED_ANIMALS.length; i++) pairs.add(i);
        Collections.shuffle(pairs);
        for (int i = 0; i < feedAnimalN; i++) {
            int p = pairs.get(i);
            feedAnimals[i] = FEED_ANIMALS[p];
            feedWant[i] = FEED_FOODS[p];
            feedFull[i] = false;
            feedChew[i] = 0f;
        }

        // 食物盘：动物几只就几个食物，一一对应，没有多余食物
        List<Integer> foods = new ArrayList<Integer>();
        for (int i = 0; i < feedAnimalN; i++) foods.add(feedWant[i]);
        Collections.shuffle(foods);
        feedFoodN = foods.size();
        for (int i = 0; i < feedFoodN; i++) {
            feedFoods[i] = foods.get(i);
            feedEaten[i] = false;
            feedFoodRects[i].set(0f, 0f, 0f, 0f);
        }

        feedDrag = -1;
        feedPointerId = -1;
        feedFullCount = 0;
        feedDoneAt = 0L;
        prompt = "把好吃的喂给小动物";
        promptKey = "fd0q";
        layoutSort();
        lastSayAt = System.currentTimeMillis();
        host.say(promptKey);
        invalidate();
    }

    // ---------------------------------------------------------------- 捉迷藏

    /** 捉迷藏出题：一只动物藏在灌木后只露局部，下方给动物选项，
     *  让宝宝选出「躲在里面的是谁」。一轮 10 题，难度递进：
     *  选项数按 2/3/4/6/9 走（和认一认同一条曲线），目标从全部动物里挑，
     *  干扰项同类优先；遮挡程度 0/1/2 = 露一半/约四成/约三成。
     *  再少就完全看不清了（之前实测过），所以靠选项数和目标池加难度。
     *  第 11 题回到第 1 档。 */
    private void startHide() {
        screen = PLAY;
        opts.clear();
        correctIdx = -1;
        nextRoundAt = 0L;
        showShape = 0;
        roundStartAt = System.currentTimeMillis();
        reminded = false;
        repeatBtn.set(0f, 0f, 0f, 0f);
        curQuestionType = QT_NAME;

        int level = Math.min(ANIMAL_OPTS.length - 1, hideStep / ANIMAL_PER_LEVEL);
        int cnt = ANIMAL_OPTS[level];
        // 遮挡：0~1 档露一半，2~3 档露约四成，4 档露约三成
        hideLevel = level < 2 ? 0 : (level < 4 ? 1 : 2);

        // 目标从全部动物里挑（ANIMALS 前 40 项是动物，后面是职业/车工具/食物/天气），
        // 别把玉米、葡萄这种「吃的东西」当成「谁躲在里面」的答案。
        List<Integer> pool = new ArrayList<Integer>();
        for (int i = 0; i < 40; i++) pool.add(i);
        hideTarget = pickTarget(pool, ANIMALS.length);
        curTgt = hideTarget;

        // 选项：目标 + 同类干扰项，打乱；correctIdx 指向目标
        List<Integer> idx = animalOptions(hideTarget, cnt);
        for (int k : idx) {
            Opt o = new Opt();
            o.kind = 0;
            o.key = k;
            o.emoji = ANIMALS[k][0];
            o.name = ANIMALS[k][1];
            o.sound = ANIMALS[k][2];
            opts.add(o);
            if (k == hideTarget) correctIdx = opts.size() - 1;
        }

        hideFound = false;
        hidePop = 0f;
        hideFoundAt = 0L;
        layoutHide();
        promptKey = "h0q";
        prompt = "找一找，谁躲在里面？";
        lastSayAt = System.currentTimeMillis();
        host.say(promptKey);
        invalidate();
    }

    /** 灌木丛区域：上半屏中间，动物从灌木后探出。 */
    private void layoutHide() {
        int w = getWidth();
        int h = getHeight();
        float pad = dp(16);
        float top = Math.max(homeBtn.bottom + dp(10), h * 0.14f);
        float bottom = h * 0.54f;                 // 上半屏给草地场景
        float cw = w * 0.52f;
        float ch = bottom - top;
        hideRect.set((w - cw) / 2f, top, (w + cw) / 2f, top + ch);
    }

    private void layoutSort() {
        int w = getWidth();
        int h = getHeight();
        float pad = dp(16);

        // 动物坐在餐桌前，按数量分行：
        //   2/3 只 → 1 行，4/6 只 → 2 行，9 只 → 3 行。
        // 每格取正方形居中，行数多时卡片自动变小，绝不溢出。
        int rows = feedAnimalN <= 3 ? 1 : (feedAnimalN <= 6 ? 2 : 3);
        int cols = (feedAnimalN + rows - 1) / rows;   // 向上取整
        float top = Math.max(homeBtn.bottom + dp(70), h * 0.18f);
        float animalBottom = h * 0.62f;
        float gap = dp(8);
        float cellW = (w - pad * 2f - gap * (cols - 1)) / cols;
        float cellH = (animalBottom - top - gap * (rows - 1)) / rows;
        float side = Math.min(cellW, cellH);          // 正方形卡片
        for (int i = 0; i < feedAnimalN; i++) {
            int row = i / cols, col = i % cols;
            float gx = pad + col * (cellW + gap);
            float gy = top + row * (cellH + gap);
            float gcx = gx + cellW / 2f, gcy = gy + cellH / 2f;
            feedAnimalRects[i].set(gcx - side / 2f, gcy - side / 2f,
                    gcx + side / 2f, gcy + side / 2f);
        }

        // 下排：食物托盘。用户要的是「宽度」= 托盘竖直方向的厚度变小，
        // 不是横向长度。所以横向恢复铺满，纵向收窄到食物高度的 1.5 倍。
        int foodCols = feedFoodN;
        // 单个食物格子按列数自适应：2 只时和原来一样大（w*0.20），9 只时自动缩小，
        // 保证 foodCols 个食物 + 间隔正好铺满屏幕宽度，绝不溢出。
        float avail = w - dp(20) * 2f;                  // 左右各留一点边
        float gapRatio = 0.20f;                         // 间隔 = 格子 × 0.20
        float fsize = Math.min(Math.min(w * 0.20f, h * 0.18f),
                avail / (foodCols + (foodCols - 1) * gapRatio));
        float foodGap = fsize * gapRatio;               // 食物之间的小间隔
        float trayH = fsize * 1.5f;                     // 托盘厚度 = 食物高度 × 1.5
        float trayCy = h * 0.80f;                       // 托盘中心固定在下半区
        float trayTop = trayCy - trayH / 2f;
        float trayBottom = trayCy + trayH / 2f;
        feedTrayRect.set(dp(10), trayTop, w - dp(10), trayBottom);  // 横向恢复铺满

        float foodsSpan = foodCols * fsize + (foodCols - 1) * foodGap;
        float firstCx = (w - foodsSpan) / 2f + fsize / 2f;
        for (int i = 0; i < feedFoodN; i++) {
            float cx = firstCx + i * (fsize + foodGap);
            float cy = trayCy;
            feedFoodHomeX[i] = cx;
            feedFoodHomeY[i] = cy;
            if (feedEaten[i]) continue;
            feedFoodRects[i].set(cx - fsize / 2f, cy - fsize / 2f,
                    cx + fsize / 2f, cy + fsize / 2f);
        }
    }

    /** 捉迷藏画面：纯净草地+小花，动物藏在精美灌木后只露一部分。 */
    private void drawHide(Canvas c, long t) {
        int w = getWidth();
        int h = getHeight();
        // 草地铺满整屏（纯净草地，不加天空/太阳/云/波浪草坡）
        pFill.setShader(new LinearGradient(0, 0, 0, h,
                0xFFC8E6A0, 0xFF8BC34A, Shader.TileMode.CLAMP));
        pFill.setColor(0xFF000000);
        c.drawRect(0, 0, w, h, pFill);
        pFill.setShader(null);

        // 草地小野花（放中部两侧，避开顶部题面文字和中间灌木）
        float fy = h * 0.26f;
        drawHideFlower(c, w * 0.08f, fy, dp(7), 0xFFFFFFFF);
        drawHideFlower(c, w * 0.19f, fy + dp(14), dp(6), 0xFFFFD54F);
        drawHideFlower(c, w * 0.79f, fy + dp(6), dp(7), 0xFFF8BBD0);
        drawHideFlower(c, w * 0.91f, fy + dp(18), dp(6), 0xFFFFFFFF);
        drawHideFlower(c, w * 0.05f, h * 0.34f, dp(6), 0xFFFFD54F);
        drawHideFlower(c, w * 0.95f, h * 0.36f, dp(7), 0xFFF8BBD0);

        RectF r = hideRect;
        float cx = r.centerX();
        float baseY = r.bottom;
        float bushW = r.width() * 0.92f;
        float bushH = Math.min(r.height() * 0.62f, bushW * 0.85f);
        float by = baseY - bushH * 0.42f;
        float bushCrest = by - bushH * 0.42f;   // 灌木视觉上缘

        float animalSize = Math.min(r.width(), r.height()) * 0.66f;
        float acx = cx;
        float acy;
        if (hideFound || hidePop > 0f) {
            // 答对后整只蹦出灌木
            acy = bushCrest - animalSize * 0.42f;
            if (hidePop > 0f) {
                float jump = (float) Math.sin((1f - hidePop) * Math.PI) * bushH * 0.5f;
                acy -= jump;
            }
        } else {
            // 难度递进：动物中心相对灌木上缘的偏移 up，露出比例 = up + 0.5。
            // 用户反馈露太多一看就知道：前面档位往下压，但最难档保持能认出头顶/条纹。
            // level0 露约0.40(up=-0.10)、level1 露约0.34(up=-0.16)、level2 露约0.28(up=-0.22)。
            // 实测 up=-0.24 时最难档只剩一点点头顶、认不出是什么动物，所以取 -0.22 收在 28%。
            float up = hideLevel == 0 ? -0.10f : (hideLevel == 1 ? -0.16f : -0.22f);
            acy = bushCrest - animalSize * up;
        }
        drawAnimalOnCard(c, hideTarget,
                new RectF(acx - animalSize / 2f, acy - animalSize / 2f,
                        acx + animalSize / 2f, acy + animalSize / 2f));
        if (hideFound && hidePop > 0f) {
            pText.setColor(0xFF2E7D32);
            pText.setTextSize(dp(22));
            drawCenter(c, "你好！", acx, acy - animalSize * 0.60f);
        }

        // 精美灌木：不规则剪影打底 + 多层叶片 + 小花，盖住动物下半身
        drawHideBush(c, cx, baseY, bushCrest, bushW, bushH);

        // 草地铺满全屏会盖住 drawPlay 里先画的返回键，这里在最顶层补画一次
        drawHomeButton(c, dp(16));

        if (hidePop > 0f) invalidate();
    }

    /** 草地小野花。 */
    private void drawHideFlower(Canvas c, float x, float y, float r, int color) {
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(color);
        for (int k = 0; k < 5; k++) {
            double a = k * Math.PI * 2.0 / 5.0;
            c.drawCircle(x + (float) Math.cos(a) * r * 0.52f,
                    y + (float) Math.sin(a) * r * 0.52f, r * 0.46f, pFill);
        }
        pFill.setColor(0xFFFFD54F);
        c.drawCircle(x, y, r * 0.38f, pFill);
    }

    /** 一片卵形叶（可旋转），带浅色叶脉高光。 */
    private void drawHideLeaf(Canvas c, float x, float y, float lw, float lh,
                              float deg, int color) {
        c.save();
        c.translate(x, y);
        c.rotate(deg);
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(color);
        Path leaf = new Path();
        leaf.moveTo(0, -lh * 0.50f);
        leaf.quadTo(lw * 0.66f, -lh * 0.08f, 0, lh * 0.50f);
        leaf.quadTo(-lw * 0.66f, -lh * 0.08f, 0, -lh * 0.50f);
        leaf.close();
        c.drawPath(leaf, pFill);
        pSceneLine.setStyle(Paint.Style.STROKE);
        pSceneLine.setColor(0x4DFFFFFF);
        pSceneLine.setStrokeWidth(Math.max(dp(0.8f), lw * 0.05f));
        c.drawLine(0, lh * 0.30f, 0, -lh * 0.32f, pSceneLine);
        c.restore();
    }

    /** 精美灌木丛：不规则剪影打底 + 多层叶片 + 小花，不再用几个大椭圆堆叠。 */
    private void drawHideBush(Canvas c, float cx, float baseY, float topY,
                              float bw, float bh) {
        // 关键：灌木任何部分都不能越过 topY(=bushCrest) 这条遮挡线，
        // 否则会把本该露出的动物头顶也盖掉，导致最难档完全看不出答案。
        // 用 clipRect 兜底：叶片旋转后的尖端也不越线。
        c.save();
        c.clipRect(cx - bw * 0.75f, topY, cx + bw * 0.75f, baseY + bh * 0.35f);

        // 1) 剪影打底：用一块圆角底 + 一排相互重叠的椭圆拼出灌木冠。
        // 同色椭圆叠加没有接缝，边缘是连续圆弧，比之前 quadTo 拼出来的尖角平滑。
        // 所有椭圆顶端都留在 topY 下方，绝不越线盖掉动物头顶。
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFF2E7D32);
        c.drawRoundRect(new RectF(cx - bw * 0.52f, topY + bh * 0.30f,
                cx + bw * 0.52f, baseY + bh * 0.05f),
                bw * 0.26f, bw * 0.26f, pFill);
        float[][] blobs = {
                {-0.40f, 0.44f, 0.20f, 0.28f},
                {-0.22f, 0.38f, 0.24f, 0.30f},
                { 0.00f, 0.36f, 0.28f, 0.30f},
                { 0.22f, 0.38f, 0.24f, 0.30f},
                { 0.40f, 0.44f, 0.20f, 0.28f},
        };
        for (float[] b : blobs) {
            float bx = cx + b[0] * bw, by = topY + b[1] * bh;
            c.drawOval(bx - b[2] * bw, by - b[3] * bh,
                    bx + b[2] * bw, by + b[3] * bh, pFill);
        }

        // 2) 多层叶片（深浅交错，带叶脉高光）
        // 顶部两排的 cy 抬到 0.32~0.44，保证叶片最高点不低于 topY。
        int[] greens = {0xFF43A047, 0xFF388E3C, 0xFF4CAF50,
                0xFF66BB6A, 0xFF2E7D32, 0xFF4CAF50};
        float[][] layout = {
                {-0.40f, 0.74f,  26f}, {-0.26f, 0.82f, -18f},
                {-0.10f, 0.72f,  34f}, { 0.06f, 0.84f, -24f},
                { 0.22f, 0.72f,  20f}, { 0.38f, 0.80f, -30f},
                {-0.34f, 0.56f, -14f}, {-0.18f, 0.60f,  28f},
                {-0.02f, 0.54f, -22f}, { 0.14f, 0.58f,  24f},
                { 0.32f, 0.56f, -28f},
                {-0.26f, 0.42f,  22f}, {-0.10f, 0.40f, -32f},
                { 0.08f, 0.42f,  18f}, { 0.26f, 0.44f, -24f},
                {-0.14f, 0.34f,  30f}, { 0.04f, 0.32f, -20f},
                { 0.20f, 0.36f,  26f},
        };
        float lw = bw * 0.22f, lh = bh * 0.34f;
        for (int i = 0; i < layout.length; i++) {
            drawHideLeaf(c,
                    cx + layout[i][0] * bw,
                    topY + layout[i][1] * bh,
                    lw, lh, layout[i][2], greens[i % greens.length]);
        }

        // 3) 小花点缀
        float[][] fl = {{-0.30f, 0.50f}, {0.13f, 0.44f},
                        {0.36f, 0.66f}, {-0.05f, 0.38f}};
        int[] fc = {0xFFFFFFFF, 0xFFFFD54F, 0xFFF8BBD0, 0xFFFFFFFF};
        for (int i = 0; i < fl.length; i++) {
            drawHideFlower(c, cx + fl[i][0] * bw, topY + fl[i][1] * bh,
                    bw * 0.045f, fc[i]);
        }
        c.restore();
    }

    private void drawSort(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        pText.setColor(0xFF00695C);
        pText.setTextSize(Math.min(w, h) * 0.052f);
        drawCenter(c, prompt, w / 2f, Math.max(homeBtn.bottom + dp(10), h * 0.112f));

        // 餐桌：上排动物
        for (int i = 0; i < feedAnimalN; i++) {
            drawDiner(c, i);
        }

        // 食物托盘：竖直厚度 = 食物高度 × 1.5（layoutSort 里算好）
        drawCard(c, feedTrayRect, 0xFFFFE0B2);
        for (int i = 0; i < feedFoodN; i++) {
            if (feedEaten[i]) continue;               // 已被吃掉的不再画
            if (i == feedDrag) continue;              // 正在拖的那个单独画在最上层
            RectF r = feedFoodRects[i];
            drawFood(c, feedFoods[i], r.centerX(), r.centerY(), Math.min(r.width(), r.height()));
        }
        if (feedDrag >= 0) {
            RectF r = feedFoodRects[feedDrag];
            c.save();
            c.scale(1.15f, 1.15f);
            c.translate(-r.centerX() * 0.15f, -r.centerY() * 0.15f);
            drawFood(c, feedFoods[feedDrag], r.centerX(), r.centerY(),
                    Math.min(r.width(), r.height()));
            c.restore();
        }

        // 全部喂饱不再显示「都吃饱啦」文字：宝宝不识字，
        // 收尾改由 sortUp 里最后一只喂对时撒一大把彩花来表达。
    }

    /** 画一只坐在餐桌前的动物：盘子、身体、肚子(吃饱鼓起)、表情、想吃什么气泡。 */
    private void drawDiner(Canvas c, int i) {
        RectF r = feedAnimalRects[i];
        float cx = r.centerX();
        float cy = r.centerY();
        float unit = Math.min(r.width(), r.height());
        boolean full = feedFull[i];

        // 座位盘子
        pFill.setColor(full ? 0xFFC8E6C9 : 0xFFFFF3E0);
        c.drawRoundRect(r, dp(20), dp(20), pFill);

        float chew = feedChew[i];
        float bob = chew > 0f ? (float) Math.sin(chew * Math.PI * 6) * unit * 0.03f * (1f - chew) : 0f;

        // 动物本体（不画"饿/饱"的圆圈，喂对只保留右上角打勾）
        // 放大动物：卡片里原本只占约 43%，宝宝看不清；放宽内缩 + scale=1.3
        RectF ar = new RectF(r.left + unit * 0.03f, r.top + unit * 0.06f + bob,
                r.right - unit * 0.03f, r.bottom - unit * 0.04f + bob);
        drawAnimalOnCard(c, feedAnimals[i], ar, 1.3f);

        // 吃饱打勾
        if (full) {
            pFill.setColor(0xFF66BB6A);
            c.drawCircle(r.right - unit * 0.20f, r.top + unit * 0.16f, unit * 0.11f, pFill);
            pSceneLine.setColor(0xFFFFFFFF);
            pSceneLine.setStrokeWidth(dp(3));
            c.drawLine(r.right - unit * 0.25f, r.top + unit * 0.16f,
                    r.right - unit * 0.21f, r.top + unit * 0.21f, pSceneLine);
            c.drawLine(r.right - unit * 0.21f, r.top + unit * 0.21f,
                    r.right - unit * 0.14f, r.top + unit * 0.10f, pSceneLine);
        }
    }

    /** 食物图标：直接用系统 emoji 标准图形，ColorOS 上清晰又像。 */
    private static final String[] FOOD_EMOJI = {
            "🦴",  // bone
            "🐟",  // fish
            "🥕",  // carrot
            "🎋",  // bamboo
            "",    // grain：手绘
            "🍌",  // banana
            "",    // grass：手绘
            "🌽",  // corn：改用 emoji 玉米（和认一认里的玉米图一致）
            "🦟",  // mosquito：系统 emoji
            "🐸",  // frog：蛇的食物（食物链）
            "🐍",  // snake：猫头鹰的食物（食物链）
            "",    // pinecone：手绘松果（松鼠，emoji 🌰 是栗子不像松果）
            "🍯",  // honey：熊
            "",    // sheep：手绘（狮子吃羊）
            "🐛",  // caterpillar：改用系统 emoji 绿头毛毛虫（用户觉得比手绘版好看）
            "🌸",  // flower：蝴蝶
            "🍄",  // mushroom：刺猬
            "🍇",  // grape：狐狸
            "🍎",  // apple：马
            "",    // branch：手绘带叶嫩枝（长颈鹿）
            "🍃",  // leaf：毛毛虫
            "🥬",  // cabbage：蜗牛
            "",    // worm：手绘蚯蚓（小鱼，鱼吃蚯蚓是强常识）
    };

    private void drawFood(Canvas c, int type, float cx, float cy, float s) {
        float size = s * 0.60f;   // 点击格子保持原大小，只缩小画出来的图形
        if (type == FOOD_GRASS) {
            drawGrass(c, cx, cy, size);   // 🌿 画出来是叶子，羊吃的是一丛青草
            return;
        }
        if (type == FOOD_GRAIN) {
            drawGrain(c, cx, cy, size);   // 谷子：一小堆黄色谷粒
            return;
        }
        if (type == FOOD_BRANCH) {
            drawBranch(c, cx, cy, size);    // 带叶嫩枝：棕色树枝+几片绿叶（长颈鹿）
            return;
        }
        if (type == FOOD_SHEEP) {
            // 羊：直接用动物卡片上的同一只 🐑，和动物里的羊长得完全一样（用户反馈手绘不像）
            pText.setColor(0xFF000000);
            pText.setTextSize(size);
            drawCenter(c, "🐑", cx, cy);
            return;
        }
        if (type == FOOD_ACORN) {
            drawPinecone(c, cx, cy, size);  // 松果：棕色带层叠鳞片（松鼠）
            return;
        }
        if (type == FOOD_WORM) {
            drawWorm(c, cx, cy, size);      // 蚯蚓：细长弯曲的身体（小鸭）
            return;
        }
        if (type == FOOD_BUG) {
            // 毛毛虫：强制走标准化 PNG，和认一认里的毛毛虫是同一只。
            // 不能用 drawCenter——MuMu 有系统 🐛 字形会画成红棕多足虫，和认一认不一致。
            drawEmojiBox(c, "🐛", cx, cy, size * 1.05f);
            return;
        }
        if (type == FOOD_CORN) {
            // 玉米：各设备系统字形大小差很多（MuMu 偏大、ColorOS 偏小），
            // 强制走 Noto 标准化 PNG，和其它食物一样大小一致。
            drawEmojiBox(c, "🌽", cx, cy, size * 0.92f);
            return;
        }
        pText.setColor(0xFF000000);
        pText.setTextSize(size);
        drawFoodEmoji(c, FOOD_EMOJI[type], cx, cy, size);
    }

    /** 食物盘 emoji：按字形实际边界缩放到统一视觉大小。
     *  不同 emoji 字形本身差很多（🌽 饱满、🐟 扁），同一个 textSize 会让玉米显得特别大。
     *  系统有字形就量边界缩放；没有就回退标准化 PNG。 */
    private void drawFoodEmoji(Canvas c, String s, float cx, float cy, float box) {
        String png = emojiPngName(s);
        boolean sysHas = false;
        try {
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                String probe = (s.indexOf('‍') >= 0)
                        ? s
                        : new String(Character.toChars(s.codePointAt(0)));
                sysHas = pText.hasGlyph(probe);
            }
        } catch (Throwable ignored) {
        }
        if (!sysHas && png != null && img(png) != null) {
            drawEmojiBox(c, s, cx, cy, box * 0.90f);
            return;
        }
        // 大小：getTextBounds 量字形高度做归一化（只对无系统字形时的兜底字号有效，
        // 但保留无妨）；玉米这种系统字形偏大的在调用处单独系数处理。
        float base = 100f;
        pText.setTextSize(base);
        Rect tb = new Rect();
        pText.getTextBounds(s, 0, s.length(), tb);
        int gh = tb.height();
        float ts = (gh > 0) ? (base * (box * 0.92f) / gh) : (box * 0.92f);

        // 水平居中：用 setTextAlign(CENTER) 让系统按 emoji 字形自然居中。
        // 不能用 getTextBounds 的 centerX 修正——它对 emoji 量的是默认字体边界，
        // 与 fallback 实际绘制位置不符，会把食物整体推向左。
        Paint.Align oldAlign = pText.getTextAlign();
        pText.setTextAlign(Paint.Align.CENTER);
        pText.setTextSize(ts);
        Paint.FontMetrics fm = pText.getFontMetrics();
        c.drawText(s, cx, cy - (fm.ascent + fm.descent) / 2f, pText);
        pText.setTextAlign(oldAlign);
    }

    /** 谷子：一把金黄谷粒撒在地上（无碗、无地面斑，托盘底色就是地）。
     *  每粒是饱满的卵形（一端略尖一端圆）、很小、没有中缝，带深浅和高光；
     *  中心堆成小丘、周围零星散落几粒，严格按真实谷粒的形态画。 */
    private void drawGrain(Canvas c, float cx, float cy, float s) {
        float u = s * 0.46f;

        // {x, y, 角度, 大小} —— 中心密集成堆，边缘零星散落
        float[][] g = {
                // 底层（最密）
                {-0.48f, 0.42f, -28f, 1.00f}, {-0.28f, 0.48f, 14f, 0.95f},
                {-0.08f, 0.44f, -12f, 1.05f}, { 0.13f, 0.50f, 22f, 0.92f},
                { 0.33f, 0.45f, -20f, 1.00f}, { 0.52f, 0.40f, 30f, 0.96f},
                {-0.38f, 0.22f, 32f, 1.00f}, {-0.18f, 0.26f, -22f, 0.94f},
                { 0.02f, 0.24f, 10f, 1.02f}, { 0.23f, 0.28f, -32f, 0.92f},
                { 0.43f, 0.22f, 18f, 1.00f},
                // 中层
                {-0.28f, 0.03f, -16f, 1.00f}, {-0.08f, 0.06f, 26f, 0.96f},
                { 0.13f, 0.02f, -24f, 1.04f}, { 0.33f, 0.06f, 12f, 0.94f},
                {-0.18f, -0.16f, 20f, 1.00f}, { 0.02f, -0.14f, -18f, 0.96f},
                { 0.22f, -0.18f, 28f, 1.00f},
                {-0.08f, -0.34f, -10f, 0.98f}, { 0.12f, -0.32f, 16f, 0.94f},
                { 0.00f, -0.50f, 6f, 1.00f},
                // 周围零星散落
                {-0.74f, 0.28f, -42f, 0.90f}, { 0.72f, 0.32f, 38f, 0.88f},
                {-0.62f, -0.30f, 48f, 0.86f}, { 0.64f, -0.26f, -44f, 0.90f},
                {-0.44f, -0.56f, 24f, 0.84f}, { 0.46f, -0.52f, -30f, 0.88f},
        };
        float len = u * 0.125f;  // 谷粒半长（饱满卵形，比上一版短、不再细长）
        float wid = u * 0.088f;  // 谷粒半宽
        for (int i = 0; i < g.length; i++) {
            float x = cx + g[i][0] * u;
            float y = cy + g[i][1] * u;
            c.save();
            c.rotate(g[i][2], x, y);
            float L = len * g[i][3], W = wid * g[i][3];
            // 谷粒：一端略尖、一端圆的饱满卵形（Path 水滴形，无中缝）
            Path p = new Path();
            p.moveTo(x, y - L);
            p.quadTo(x + W, y - L * 0.25f, x + W * 0.82f, y + L * 0.48f);
            p.quadTo(x + W * 0.45f, y + L, x, y + L);
            p.quadTo(x - W * 0.45f, y + L, x - W * 0.82f, y + L * 0.48f);
            p.quadTo(x - W, y - L * 0.25f, x, y - L);
            p.close();
            pFill.setColor(i % 3 == 0 ? 0xFFFFCA28 : (i % 3 == 1 ? 0xFFFFD54F : 0xFFFFB300));
            c.drawPath(p, pFill);
            // 高光：一小点，让谷粒有立体感（不画中缝）
            pFill.setColor(0xFFFFE082);
            c.drawOval(new RectF(x - W * 0.42f, y - L * 0.42f,
                    x - W * 0.02f, y - L * 0.02f), pFill);
            c.restore();
        }
    }

    /** 玉米：一根完整的玉米棒，竖立、上尖下粗，整齐排列的饱满玉米粒，
     *  顶端一撮玉米须，底部两片绿苞叶。和「一碗小米」形态完全不同。 */
    private void drawCorn(Canvas c, float cx, float cy, float s) {
        float u = s * 0.46f;
        float top = cy - u * 0.94f;
        float bottom = cy + u * 0.94f;
        float halfW = u * 0.46f;

        // 玉米芯（棒子主体，上窄下宽的圆角长条）
        pFill.setColor(0xFFF9A825);
        c.drawRoundRect(new RectF(cx - halfW, top, cx + halfW, bottom),
                halfW * 0.9f, halfW * 0.9f, pFill);

        // 玉米粒：3 列 × 5 行，交错排列，圆润饱满带高光
        float kw = halfW * 0.62f, kh = (bottom - top) / 5.6f;
        for (int row = 0; row < 5; row++) {
            for (int col = -1; col <= 1; col++) {
                float x = cx + col * kw + ((row & 1) == 0 ? 0f : kw * 0.16f);
                float y = top + kh * (row + 0.72f);
                pFill.setColor(((row + col + 3) & 1) == 0 ? 0xFFFFCA28 : 0xFFFFB300);
                c.drawOval(new RectF(x - kw * 0.48f, y - kh * 0.44f,
                        x + kw * 0.48f, y + kh * 0.44f), pFill);
                pFill.setColor(0xFFFFE082);
                c.drawOval(new RectF(x - kw * 0.26f, y - kh * 0.30f,
                        x + kw * 0.10f, y - kh * 0.02f), pFill);
            }
        }

        // 顶端玉米须：几根浅褐细丝向外散开
        pSceneLine.setColor(0xFFBCAAA4);
        pSceneLine.setStrokeWidth(dp(1.6f));
        for (int i = -2; i <= 2; i++) {
            float sx = cx + i * halfW * 0.28f;
            c.drawLine(sx, top + u * 0.06f, sx + i * u * 0.13f,
                    top - u * (0.22f + (2 - Math.abs(i)) * 0.05f), pSceneLine);
        }

        // 底部两片绿苞叶，从下往上包住玉米下半部
        pFill.setColor(0xFF66BB6A);
        Path l = new Path();
        l.moveTo(cx - halfW * 0.10f, bottom + u * 0.02f);
        l.quadTo(cx - halfW * 1.45f, cy + u * 0.55f, cx - halfW * 1.05f, cy - u * 0.10f);
        l.quadTo(cx - halfW * 0.55f, cy + u * 0.45f, cx - halfW * 0.10f, bottom + u * 0.02f);
        l.close();
        c.drawPath(l, pFill);
        Path r = new Path();
        r.moveTo(cx + halfW * 0.10f, bottom + u * 0.02f);
        r.quadTo(cx + halfW * 1.45f, cy + u * 0.55f, cx + halfW * 1.05f, cy - u * 0.10f);
        r.quadTo(cx + halfW * 0.55f, cy + u * 0.45f, cx + halfW * 0.10f, bottom + u * 0.02f);
        r.close();
        pFill.setColor(0xFF4CAF50);
        c.drawPath(r, pFill);
    }

    /** 蚊子：侧视，灰褐细身体分节、圆头大眼、向左的长口针、一对透明翅膀和细腿。 */
    private void drawMosquito(Canvas c, float cx, float cy, float s) {
        float u = s * 0.46f;
        // 身体沿水平方向：头在左、腹在右，略微上翘
        float headX = cx - u * 0.52f, headY = cy - u * 0.10f;
        float bodyY = cy;

        // 一对透明翅膀（画在身体后面，先画）
        pFill.setColor(0x88B3E5FC);
        Path wing1 = new Path();
        wing1.moveTo(cx - u * 0.10f, cy - u * 0.18f);
        wing1.quadTo(cx + u * 0.30f, cy - u * 1.02f, cx + u * 0.78f, cy - u * 0.60f);
        wing1.quadTo(cx + u * 0.36f, cy - u * 0.28f, cx - u * 0.10f, cy - u * 0.18f);
        wing1.close();
        c.drawPath(wing1, pFill);
        Path wing2 = new Path();
        wing2.moveTo(cx - u * 0.02f, cy - u * 0.14f);
        wing2.quadTo(cx + u * 0.34f, cy - u * 0.78f, cx + u * 0.66f, cy - u * 0.34f);
        wing2.quadTo(cx + u * 0.30f, cy - u * 0.16f, cx - u * 0.02f, cy - u * 0.14f);
        wing2.close();
        c.drawPath(wing2, pFill);

        // 6 条细长腿
        pSceneLine.setColor(0xFF5D4037);
        pSceneLine.setStrokeWidth(dp(1.4f));
        float[][] legs = {
                {-0.30f, 0.72f}, {-0.10f, 0.86f}, {0.10f, 0.90f},
                {0.30f, 0.86f}, {0.48f, 0.74f}, {0.62f, 0.58f}
        };
        for (float[] lg : legs) {
            float lx = cx + lg[1] * u * 0.9f;
            float kneeX = cx + (lg[1] + 0.18f) * u * 0.9f;
            c.drawLine(cx + lg[0] * u, bodyY + u * 0.16f, kneeX, cy + u * 0.52f, pSceneLine);
            c.drawLine(kneeX, cy + u * 0.52f, lx, cy + u * lg[1], pSceneLine);
        }

        // 分节腹部：胸口 + 腹节，灰褐色
        pFill.setColor(0xFF795548);
        c.drawOval(new RectF(cx - u * 0.18f, bodyY - u * 0.30f,
                cx + u * 0.30f, bodyY + u * 0.30f), pFill);
        pFill.setColor(0xFF8D6E63);
        for (int i = 0; i < 4; i++) {
            float bx = cx + (0.10f + i * 0.17f) * u;
            float bw = u * (0.20f - i * 0.028f);
            c.drawOval(new RectF(bx, bodyY - bw * 0.72f, bx + bw * 1.25f, bodyY + bw * 0.72f), pFill);
        }
        // 腹部末端的暗色尾尖
        pFill.setColor(0xFF5D4037);
        c.drawOval(new RectF(cx + u * 0.62f, bodyY - u * 0.13f,
                cx + u * 0.84f, bodyY + u * 0.13f), pFill);

        // 头：圆形，深褐色
        pFill.setColor(0xFF6D4C41);
        c.drawCircle(headX, headY, u * 0.30f, pFill);
        // 大眼睛（红褐色，蚊子特征）
        pFill.setColor(0xFFD84315);
        c.drawCircle(headX - u * 0.06f, headY - u * 0.06f, u * 0.17f, pFill);
        pFill.setColor(0xFF3E2723);
        c.drawCircle(headX - u * 0.09f, headY - u * 0.06f, u * 0.08f, pFill);

        // 长口针（向左下伸出，叮人的针）
        pSceneLine.setColor(0xFF37474F);
        pSceneLine.setStrokeWidth(dp(1.6f));
        c.drawLine(headX - u * 0.18f, headY + u * 0.14f,
                headX - u * 0.92f, headY + u * 0.52f, pSceneLine);
        // 两根触角
        pSceneLine.setStrokeWidth(dp(1.2f));
        c.drawLine(headX - u * 0.02f, headY - u * 0.24f,
                headX - u * 0.34f, headY - u * 0.70f, pSceneLine);
        c.drawLine(headX + u * 0.10f, headY - u * 0.22f,
                headX - u * 0.10f, headY - u * 0.74f, pSceneLine);
    }

    /** 带叶嫩枝：一根弯曲的棕色枝条，生动地长着几片有叶脉的绿叶和嫩芽，
     *  是长颈鹿爱吃的树叶。和毛毛虫单片 🍃 落叶形态完全不同，同框不混淆。 */
    private void drawBranch(Canvas c, float cx, float cy, float s) {
        float u = s * 0.46f;

        // ---- 主枝：一条从右下弯向左上的木质枝条（用描边曲线）----
        Path branch = new Path();
        branch.moveTo(cx - u * 0.52f, cy + u * 0.86f);
        branch.quadTo(cx - u * 0.10f, cy + u * 0.24f, cx + u * 0.10f, cy - u * 0.20f);
        branch.quadTo(cx + u * 0.24f, cy - u * 0.58f, cx + u * 0.36f, cy - u * 0.84f);
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeCap(Paint.Cap.ROUND);
        pFill.setStrokeWidth(dp(5f));
        pFill.setColor(0xFF7A5230);
        c.drawPath(branch, pFill);
        // 枝条高光（细的浅棕线）
        pFill.setStrokeWidth(dp(1.8f));
        pFill.setColor(0xFFB18355);
        c.drawPath(branch, pFill);
        pFill.setStyle(Paint.Style.FILL);
        pFill.setStrokeCap(Paint.Cap.BUTT);

        // ---- 两处分枝细梗 ----
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeWidth(dp(3f));
        pFill.setStrokeCap(Paint.Cap.ROUND);
        pFill.setColor(0xFF7A5230);
        c.drawLine(cx - u * 0.08f, cy + u * 0.30f, cx - u * 0.44f, cy + u * 0.10f, pFill);
        c.drawLine(cx + u * 0.14f, cy - u * 0.34f, cx + u * 0.52f, cy - u * 0.30f, pFill);
        pFill.setStyle(Paint.Style.FILL);
        pFill.setStrokeCap(Paint.Cap.BUTT);

        // ---- 叶片：{x, y, 角度, 长度系数, 深浅} ----
        // 每片画成两端尖的柳叶形（两条二次贝塞尔），带主脉、2 对侧脉和高光
        float[][] leaves = {
                {-0.46f, 0.06f, 168f, 1.05f, 1f},
                {-0.30f, 0.48f, 205f, 1.00f, 0f},
                {0.04f, 0.14f, -30f, 1.10f, 0f},
                {-0.06f, -0.24f, 158f, 1.02f, 1f},
                {0.32f, -0.26f, 16f, 1.06f, 0f},
                {0.34f, -0.62f, 200f, 0.96f, 1f},
        };
        for (float[] lf : leaves) {
            float x = cx + lf[0] * u;
            float y = cy + lf[1] * u;
            float L = u * 0.42f * lf[3];
            float W = u * 0.20f * lf[3];
            c.save();
            c.translate(x, y);          // 先把原点移到叶柄处，再旋转（否则叶子会跑出画面）
            c.rotate(lf[2]);
            // 叶身：整片先用深绿打底
            Path leaf = new Path();
            leaf.moveTo(0f, 0f);
            leaf.quadTo(L * 0.45f, -W, L, 0f);
            leaf.quadTo(L * 0.45f, W, 0f, 0f);
            leaf.close();
            pFill.setColor(lf[4] == 1f ? 0xFF3E8229 : 0xFF509B33);
            c.drawPath(leaf, pFill);
            // 上半片覆浅绿，形成干净的两色叶面（不画细侧脉，小尺寸下会像划痕）
            Path upper = new Path();
            upper.moveTo(0f, 0f);
            upper.quadTo(L * 0.45f, -W, L, 0f);
            upper.lineTo(0f, 0f);
            upper.close();
            pFill.setColor(lf[4] == 1f ? 0xFF63B542 : 0xFF7CC84E);
            c.drawPath(upper, pFill);
            // 一条主脉
            pSceneLine.setColor(0xFF2F6B20);
            pSceneLine.setStrokeWidth(dp(1.5f));
            c.drawLine(0f, 0f, L * 0.94f, 0f, pSceneLine);
            // 一片高光
            pFill.setColor(0xFFCFEEA8);
            c.drawOval(new RectF(L * 0.26f, -W * 0.50f, L * 0.66f, -W * 0.16f), pFill);
            c.restore();
        }

        // ---- 枝顶嫩芽：一小簇浅绿新叶 ----
        pFill.setColor(0xFF8ED14F);
        c.drawOval(new RectF(cx + u * 0.30f, cy - u * 0.96f,
                cx + u * 0.46f, cy - u * 0.76f), pFill);
        pFill.setColor(0xFFB6E878);
        c.drawOval(new RectF(cx + u * 0.40f, cy - u * 0.90f,
                cx + u * 0.54f, cy - u * 0.72f), pFill);
    }

    /** 小羊：白色蓬松卷毛身体、灰色脸和耳朵、两只小角、四条腿（狮子吃羊）。 */
    private void drawSheep(Canvas c, float cx, float cy, float s) {
        float u = s * 0.46f;
        // 四条腿
        pFill.setColor(0xFF9E9E9E);
        c.drawRoundRect(new RectF(cx - u * 0.44f, cy + u * 0.30f, cx - u * 0.24f, cy + u * 0.78f),
                u * 0.08f, u * 0.08f, pFill);
        c.drawRoundRect(new RectF(cx + u * 0.24f, cy + u * 0.30f, cx + u * 0.44f, cy + u * 0.78f),
                u * 0.08f, u * 0.08f, pFill);
        // 蓬松卷毛身体：一圈白绒球
        float[][] wool = {
                {-0.50f, 0.02f, 0.26f}, {-0.30f, -0.18f, 0.30f}, {-0.02f, -0.26f, 0.32f},
                {0.26f, -0.18f, 0.30f}, {0.48f, 0.02f, 0.26f}, {-0.42f, 0.24f, 0.26f},
                {-0.12f, 0.22f, 0.30f}, {0.20f, 0.24f, 0.28f}, {0.42f, 0.26f, 0.24f},
        };
        pFill.setColor(0xFFFFFFFF);
        for (float[] w : wool) c.drawCircle(cx + w[0] * u, cy + w[1] * u, w[2] * u, pFill);
        // 灰色脸（伸在身体右前方）
        pFill.setColor(0xFFBDBDBD);
        c.drawOval(new RectF(cx + u * 0.34f, cy - u * 0.26f,
                cx + u * 0.86f, cy + u * 0.34f), pFill);
        // 耳朵
        pFill.setColor(0xFF9E9E9E);
        Path ear = new Path();
        ear.moveTo(cx + u * 0.42f, cy - u * 0.18f);
        ear.quadTo(cx + u * 0.30f, cy - u * 0.46f, cx + u * 0.56f, cy - u * 0.34f);
        ear.close();
        c.drawPath(ear, pFill);
        // 两只小角
        pSceneLine.setColor(0xFF8D6E63);
        pSceneLine.setStrokeWidth(dp(2f));
        c.drawLine(cx + u * 0.50f, cy - u * 0.24f, cx + u * 0.44f, cy - u * 0.52f, pSceneLine);
        c.drawLine(cx + u * 0.70f, cy - u * 0.24f, cx + u * 0.76f, cy - u * 0.50f, pSceneLine);
        // 眼睛 + 鼻子
        pFill.setColor(0xFF3E2723);
        c.drawCircle(cx + u * 0.56f, cy - u * 0.02f, u * 0.055f, pFill);
        c.drawCircle(cx + u * 0.74f, cy - u * 0.02f, u * 0.055f, pFill);
        pFill.setColor(0xFF616161);
        c.drawOval(new RectF(cx + u * 0.62f, cy + u * 0.10f,
                cx + u * 0.76f, cy + u * 0.22f), pFill);
    }

    /** 松果（松塔）：细长卵形，表面一层层圆钝的叠瓦状鳞片，每片下半嵌一块浅棕盾面 + 小脐点。
     *  鳞片是圆角瓦片不是尖菱形，一片压一片——这是真实松果的质感。 */
    private void drawPinecone(Canvas c, float cx, float cy, float s) {
        float u = s * 0.46f;
        // 细长卵形底：上收尖、中下部最宽、底部圆
        float hw = u * 0.52f;
        Path silhouette = new Path();
        silhouette.moveTo(cx, cy - u * 1.16f);
        silhouette.cubicTo(cx + hw * 0.55f, cy - u * 1.02f, cx + hw, cy - u * 0.40f,
                cx + hw, cy + u * 0.22f);
        silhouette.cubicTo(cx + hw, cy + u * 0.78f, cx + hw * 0.55f, cy + u * 1.10f,
                cx, cy + u * 1.12f);
        silhouette.cubicTo(cx - hw * 0.55f, cy + u * 1.10f, cx - hw, cy + u * 0.78f,
                cx - hw, cy + u * 0.22f);
        silhouette.cubicTo(cx - hw, cy - u * 0.40f, cx - hw * 0.55f, cy - u * 1.02f,
                cx, cy - u * 1.16f);
        silhouette.close();
        pFill.setColor(0xFF4A2E18);
        c.drawPath(silhouette, pFill);

        // 圆钝叠瓦状鳞片：从下往上画，上排盖住下排上缘，左右交错
        int rows = 9;
        pSceneLine.setColor(0xFF3A2412);
        pSceneLine.setStrokeWidth(Math.max(dp(1.2f), u * 0.024f));
        for (int r = rows - 1; r >= 0; r--) {
            float t = r / (float) (rows - 1);          // 0 顶 → 1 底
            float y = cy + u * (-0.88f + 1.82f * t);
            float halfW = hw * (0.30f + 0.70f * (float) Math.sin(Math.PI * (0.12f + 0.80f * t)));
            int cnt = Math.max(2, Math.round(halfW * 2f / (u * 0.34f)));
            if ((r & 1) == 1) cnt = Math.max(2, cnt - 1);   // 交错
            float spacing = halfW * 2f / cnt;
            float sw = spacing * 0.56f;                // 瓦片半宽
            float sh = u * 0.21f;                      // 瓦片半高
            for (int k = 0; k < cnt; k++) {
                float x = cx - halfW + spacing * (k + 0.5f);
                // 单片圆钝瓦片：上缘圆弧、下缘圆弧收成宽钝边
                Path sc = new Path();
                sc.moveTo(x - sw, y - sh * 0.20f);
                sc.quadTo(x - sw * 0.92f, y - sh * 0.96f, x, y - sh * 0.92f);
                sc.quadTo(x + sw * 0.92f, y - sh * 0.96f, x + sw, y - sh * 0.20f);
                sc.quadTo(x + sw * 0.92f, y + sh * 0.72f, x, y + sh * 0.88f);
                sc.quadTo(x - sw * 0.92f, y + sh * 0.72f, x - sw, y - sh * 0.20f);
                sc.close();
                pFill.setColor(((r + k) & 1) == 0 ? 0xFF8A5C32 : 0xFF7C5029);
                c.drawPath(sc, pFill);
                c.drawPath(sc, pSceneLine);
                // 下半部浅棕盾面：横向宽椭圆（真实松果每片末端的木盾）
                RectF shield = new RectF(x - sw * 0.80f, y - sh * 0.04f,
                        x + sw * 0.80f, y + sh * 0.86f);
                pFill.setColor(0xFFCCA672);
                c.drawOval(shield, pFill);
                // 盾面顶端一个小脐点（深棕）
                pFill.setColor(0xFF6B4526);
                c.drawCircle(x, y + sh * 0.30f,
                        Math.max(dp(1.2f), sw * 0.10f), pFill);
            }
        }
        // 顶端短果柄
        pFill.setColor(0xFF4A2E18);
        c.drawRoundRect(new RectF(cx - u * 0.08f, cy - u * 1.30f,
                cx + u * 0.08f, cy - u * 1.06f), u * 0.07f, u * 0.07f, pFill);
    }

    /** 毛毛虫：一条连续饱满、微微弯曲的黄绿色身体，一节节靠色块和弧形分界线体现，
     *  背上带橙色小斑点；圆圆的大头有两只大眼睛、微笑和两只带圆球的触角。
     *  不画一排明显的腿，避免像蜈蚣（小鸟的食物）。 */
    private void drawCaterpillar(Canvas c, float cx, float cy, float s) {
        float u = s * 0.46f;
        int segN = 6;                       // 身体节数（不含头）
        float[] sx = new float[segN], sy = new float[segN], sr = new float[segN];
        for (int i = 0; i < segN; i++) {
            float t = i / (float) (segN - 1);            // 0 尾 → 1 靠头
            sx[i] = cx + (t - 0.56f) * u * 1.50f;
            sy[i] = cy + (float) Math.sin(t * Math.PI * 0.9f) * u * 0.14f;
            sr[i] = u * (0.24f + 0.10f * t);             // 越靠近头越粗
        }
        // 身体：相邻圆球大幅重叠，连成一条饱满的虫身（没有一根根的腿）
        pFill.setStyle(Paint.Style.FILL);
        for (int i = 0; i < segN; i++) {
            pFill.setColor(i % 2 == 0 ? 0xFF9CCC45 : 0xFF8BC034);
            c.drawCircle(sx[i], sy[i], sr[i], pFill);
        }
        // 背上的橙色小斑点（每节一个，毛毛虫常见特征）
        pFill.setColor(0xFFF2A03C);
        for (int i = 0; i < segN; i++) {
            c.drawCircle(sx[i], sy[i] - sr[i] * 0.28f, sr[i] * 0.16f, pFill);
        }
        // 节间弧形分界线（深色细弧，只在身体下缘淡淡示意，不是切断的圆）
        pSceneLine.setColor(0xFF6FA32A);
        pSceneLine.setStrokeWidth(dp(1.5f));
        for (int i = 0; i < segN - 1; i++) {
            float mx = (sx[i] + sx[i + 1]) * 0.5f;
            float my = (sy[i] + sy[i + 1]) * 0.5f;
            float mr = (sr[i] + sr[i + 1]) * 0.5f;
            Path div = new Path();
            div.moveTo(mx, my - mr * 0.82f);
            div.quadTo(mx + mr * 0.30f, my, mx, my + mr * 0.82f);
            c.drawPath(div, pSceneLine);
        }
        // 身体高光：沿上缘一条浅色带
        pFill.setColor(0xFFD5EC9E);
        for (int i = 0; i < segN; i++) {
            c.drawOval(new RectF(sx[i] - sr[i] * 0.42f, sy[i] - sr[i] * 0.66f,
                    sx[i] + sr[i] * 0.20f, sy[i] - sr[i] * 0.30f), pFill);
        }

        // 头：最右端一个更大的圆
        float hx = cx + u * 0.44f, hy = cy - u * 0.06f, hr = u * 0.36f;
        pFill.setColor(0xFFA5D54C);
        c.drawCircle(hx, hy, hr, pFill);
        pFill.setColor(0xFFD5EC9E);
        c.drawOval(new RectF(hx - hr * 0.55f, hy - hr * 0.66f,
                hx + hr * 0.10f, hy - hr * 0.22f), pFill);
        // 两只大眼睛：眼白 + 瞳孔 + 高光
        pFill.setColor(0xFFFFFFFF);
        c.drawCircle(hx - hr * 0.34f, hy - hr * 0.10f, hr * 0.30f, pFill);
        c.drawCircle(hx + hr * 0.34f, hy - hr * 0.10f, hr * 0.30f, pFill);
        pFill.setColor(0xFF3E2723);
        c.drawCircle(hx - hr * 0.30f, hy - hr * 0.06f, hr * 0.15f, pFill);
        c.drawCircle(hx + hr * 0.38f, hy - hr * 0.06f, hr * 0.15f, pFill);
        pFill.setColor(0xFFFFFFFF);
        c.drawCircle(hx - hr * 0.34f, hy - hr * 0.12f, hr * 0.05f, pFill);
        c.drawCircle(hx + hr * 0.34f, hy - hr * 0.12f, hr * 0.05f, pFill);
        // 微笑
        pSceneLine.setColor(0xFF5E8B22);
        pSceneLine.setStrokeWidth(dp(1.6f));
        Path smile = new Path();
        smile.moveTo(hx - hr * 0.20f, hy + hr * 0.26f);
        smile.quadTo(hx, hy + hr * 0.48f, hx + hr * 0.20f, hy + hr * 0.26f);
        c.drawPath(smile, pSceneLine);
        // 两根触角，顶端带小圆球
        pSceneLine.setColor(0xFF6FA32A);
        pSceneLine.setStrokeWidth(dp(2f));
        c.drawLine(hx - hr * 0.28f, hy - hr * 0.86f,
                hx - hr * 0.52f, hy - hr * 1.42f, pSceneLine);
        c.drawLine(hx + hr * 0.28f, hy - hr * 0.86f,
                hx + hr * 0.52f, hy - hr * 1.42f, pSceneLine);
        pFill.setColor(0xFFFF7043);
        c.drawCircle(hx - hr * 0.52f, hy - hr * 1.42f, dp(3f), pFill);
        c.drawCircle(hx + hr * 0.52f, hy - hr * 1.42f, dp(3f), pFill);
    }

    /** 蚯蚓（小虫）：一条粉棕色细长身体，弯曲成 S 形，带一圈圈环节纹和小眼睛。
     *  鸭子捉虫吃是宝宝绘本里的强常识；细长弯曲的形态和毛毛虫的绿色胖分节球完全不同。 */
    private void drawWorm(Canvas c, float cx, float cy, float s) {
        float u = s * 0.46f;
        // 蚯蚓身体中心线：一条 S 形弯曲的软虫
        Path body = new Path();
        body.moveTo(cx - u * 0.60f, cy + u * 0.58f);
        body.cubicTo(cx - u * 0.92f, cy + u * 0.14f, cx - u * 0.12f, cy + u * 0.20f,
                cx + u * 0.04f, cy - u * 0.18f);
        body.cubicTo(cx + u * 0.18f, cy - u * 0.56f, cx + u * 0.84f, cy - u * 0.42f,
                cx + u * 0.64f, cy - u * 0.66f);

        // 1) 虫身主体：较粗的粉棕色描边，圆头端点
        pFill.setStyle(Paint.Style.STROKE);
        pFill.setStrokeCap(Paint.Cap.ROUND);
        pFill.setStrokeWidth(u * 0.40f);
        pFill.setColor(0xFFBE7357);   // 真实蚯蚓的暗粉棕色
        c.drawPath(body, pFill);
        // 2) 体上高光：偏上侧的一条浅色细线，让身体有圆润立体感
        Path shine = new Path();
        shine.moveTo(cx - u * 0.56f, cy + u * 0.44f);
        shine.cubicTo(cx - u * 0.86f, cy + u * 0.04f, cx - u * 0.10f, cy + u * 0.10f,
                cx + u * 0.06f, cy - u * 0.26f);
        shine.cubicTo(cx + u * 0.20f, cy - u * 0.62f, cx + u * 0.80f, cy - u * 0.48f,
                cx + u * 0.62f, cy - u * 0.70f);
        pFill.setStrokeWidth(u * 0.12f);
        pFill.setColor(0xFFE8A98B);
        c.drawPath(shine, pFill);

        // 3) 环节纹：沿虫身一圈圈密集排列的深红棕细环，是蚯蚓最典型的特征。
        //    用 PathMeasure 沿路径等距取点，环线垂直于身体方向，两端略收窄。
        android.graphics.PathMeasure pm = new android.graphics.PathMeasure(body, false);
        float total = pm.getLength();
        int rings = 13;
        float[] pos = new float[2];
        float[] tan = new float[2];
        pSceneLine.setColor(0xFF8E4B35);
        pSceneLine.setStrokeWidth(dp(1.8f));
        pFill.setStyle(Paint.Style.FILL);
        for (int i = 1; i < rings; i++) {
            float d = total * i / rings;
            pm.getPosTan(d, pos, tan);
            // 垂直于切线的法线方向画短横线
            float nx = -tan[1], ny = tan[0];
            // 两端环节略短，中间最长（身体中间粗）
            float t = (float) i / rings;
            float half = u * (0.13f + 0.09f * (float) Math.sin(Math.PI * t));
            // 每个环节用一条深色缝 + 一条浅色高光边，形成一节节的立体感
            c.drawLine(pos[0] - nx * half, pos[1] - ny * half,
                    pos[0] + nx * half, pos[1] + ny * half, pSceneLine);
        }
        pFill.setStrokeCap(Paint.Cap.BUTT);
    }

    /** 手绘一小丛青草：中间高两边矮，根部带一点泥土。 */
    private void drawGrass(Canvas c, float cx, float cy, float s) {
        float half = s * 0.46f;
        float baseY = cy + half * 0.78f;

        pFill.setColor(0xFF43A047);
        for (int i = -3; i <= 3; i++) {
            float t = i / 3f;                       // -1 ~ 1
            float bx = cx + t * half * 0.10f;
            float tipX = cx + t * half * 0.92f;
            float tipY = cy - half * (0.92f - Math.abs(t) * 0.30f);
            float midX = (bx + tipX) * 0.5f + t * half * 0.10f;
            float midY = (baseY + tipY) * 0.5f;
            Path leaf = new Path();
            leaf.moveTo(bx - s * 0.035f, baseY);
            leaf.quadTo(midX - s * 0.045f, midY, tipX, tipY);
            leaf.quadTo(midX + s * 0.045f, midY, bx + s * 0.035f, baseY);
            leaf.close();
            c.drawPath(leaf, pFill);
        }

        pFill.setColor(0xFF8D6E63);
        c.drawOval(new RectF(cx - half * 0.38f, baseY - s * 0.03f,
                cx + half * 0.38f, baseY + s * 0.07f), pFill);
    }

    private void sortDown(float x, float y) {
        if (nextRoundAt > 0L || feedFullCount >= feedAnimalN) {
            return;
        }
        for (int i = feedFoodN - 1; i >= 0; i--) {
            if (feedEaten[i]) continue;
            if (feedFoodRects[i].contains(x, y)) {
                feedDrag = i;
                feedPointerId = sortPointerId;
                feedOffX = feedFoodRects[i].centerX() - x;
                feedOffY = feedFoodRects[i].centerY() - y;
                invalidate();
                return;
            }
        }
    }

    private void sortMove(float x, float y) {
        if (feedDrag < 0) return;
        RectF r = feedFoodRects[feedDrag];
        float cx = x + feedOffX;
        float cy = y + feedOffY;
        float hw = r.width() / 2f, hh = r.height() / 2f;
        r.set(cx - hw, cy - hh, cx + hw, cy + hh);
        invalidate();
    }

    private void sortUp(float x, float y) {
        if (feedDrag < 0) return;
        int k = feedDrag;
        feedDrag = -1;
        feedPointerId = -1;
        RectF r = feedFoodRects[k];
        float fx = r.centerX(), fy = r.centerY();
        int food = feedFoods[k];

        int hit = -1;
        for (int i = 0; i < feedAnimalN; i++) {
            if (feedAnimalRects[i].contains(fx, fy)) { hit = i; break; }
        }
        if (hit >= 0 && !feedFull[hit] && feedWant[hit] == food) {
            feedFull[hit] = true;
            feedFullCount++;
            feedChew[hit] = 1f;
            burst(fx, fy, 18);
            host.say("fa" + feedAnimals[hit]);
            feedEaten[k] = true;
            if (feedFullCount >= feedAnimalN) {
                feedDoneAt = System.currentTimeMillis();
                // 宝宝不识字：喂完不弹文字，改成从最后一只动物处撒一大把彩花表达"完成"
                burst(fx, fy, 46);
            }
        } else {
            r.set(feedFoodHomeX[k] - r.width() / 2f, feedFoodHomeY[k] - r.height() / 2f,
                    feedFoodHomeX[k] + r.width() / 2f, feedFoodHomeY[k] + r.height() / 2f);
            if (hit >= 0) host.say("w" + rnd.nextInt(3));
        }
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

        // 专注拼图每轮第 10 题换成滑块拼图：只挪一步，靠很多步拼回原图。
        pzSlide = !randomMode && streak >= 9;
        pzN = pzSlide ? 3 : (streak < 2 ? 2 : 3);
        pzPic = pickPuzzlePic();
        pzBmp = simplePuzzleBitmap(pzPic);
        pzDrag = null;
        pzPlaced = 0;

        prompt = pzSlide ? "挪一挪，把图拼好" : "把图片拼好";
        promptKey = "a" + pzPic + "f";     // 复用「小狗，汪汪」：先听名字再拼
        if (pzSlide) {
            scrambleSliding();
            layoutSliding();
        } else {
            layoutPuzzle();
        }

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

    /** 滑块拼图：从完成态倒着走若干步合法移动来打乱，保证一定可解。 */
    private void scrambleSliding() {
        for (int i = 0; i < 9; i++) slBoard[i] = i;
        slBlank = 8;
        int last = -1;
        for (int step = 0; step < 16; step++) {
            List<Integer> opts = new ArrayList<Integer>();
            int br = slBlank / 3;
            int bc = slBlank % 3;
            if (br > 0) opts.add(slBlank - 3);
            if (br < 2) opts.add(slBlank + 3);
            if (bc > 0) opts.add(slBlank - 1);
            if (bc < 2) opts.add(slBlank + 1);
            if (last >= 0 && opts.size() > 1) opts.remove(Integer.valueOf(last));
            int pick = opts.get(rnd.nextInt(opts.size()));
            slBoard[slBlank] = slBoard[pick];
            slBoard[pick] = -1;
            last = slBlank;
            slBlank = pick;
        }
        if (slSolved()) {
            int br = slBlank / 3;
            int pick = br > 0 ? slBlank - 3 : slBlank + 3;
            slBoard[slBlank] = slBoard[pick];
            slBoard[pick] = -1;
            slBlank = pick;
        }
        slMoves = 0;
    }

    private boolean slSolved() {
        for (int i = 0; i < 8; i++) {
            if (slBoard[i] != i) return false;
        }
        return slBoard[8] == -1;
    }

    private void layoutSliding() {
        int w = getWidth();
        int h = getHeight();
        float pad = dp(16);
        pzTitleY = Math.max(homeBtn.bottom + dp(30), h * 0.115f);
        float top = pzTitleY + dp(24);
        float side = Math.min(w - pad * 2f - dp(10), h * 0.48f);
        float bx = (w - side) / 2f;
        pzBoard.set(bx, top, bx + side, top + side);
        pzCell = side / 3f;
        pzPieces.clear();
        pzDrag = null;
    }

    private void slTap(float x, float y) {
        if (x < pzBoard.left || x > pzBoard.right
                || y < pzBoard.top || y > pzBoard.bottom) {
            return;
        }
        int col = (int) ((x - pzBoard.left) / pzCell);
        int row = (int) ((y - pzBoard.top) / pzCell);
        if (col < 0 || col > 2 || row < 0 || row > 2) return;
        int idx = row * 3 + col;
        if (idx == slBlank) return;
        int br = slBlank / 3;
        int bc = slBlank % 3;
        if (Math.abs(row - br) + Math.abs(col - bc) != 1) return;   // 只能挪一步
        slBoard[slBlank] = slBoard[idx];
        slBoard[idx] = -1;
        slBlank = idx;
        slMoves++;
        host.dbg("slide move idx=" + idx + " moves=" + slMoves);
        invalidate();
        if (slSolved()) pzComplete();
    }

    private void drawSliding(Canvas c, long t) {
        int w = getWidth();
        int h = getHeight();
        pText.setColor(0xFF00695C);
        pText.setTextSize(Math.min(w, h) * 0.052f);
        drawCenter(c, prompt, w / 2f, pzTitleY);

        pShadow.setColor(0x1F000000);
        RectF sh = new RectF(pzBoard);
        sh.offset(0f, dp(5));
        c.drawRoundRect(sh, dp(18), dp(18), pShadow);
        pFill.setStyle(Paint.Style.FILL);
        pFill.setColor(0xFFFFFFFF);
        c.drawRoundRect(pzBoard, dp(18), dp(18), pFill);

        int sw = pzBmp.getWidth() / 3;
        int shh = pzBmp.getHeight() / 3;
        pzPaint.setStyle(Paint.Style.FILL);
        pzPaint.setAlpha(255);
        for (int i = 0; i < 9; i++) {
            int col = i % 3;
            int row = i / 3;
            RectF r = new RectF(pzBoard.left + col * pzCell,
                    pzBoard.top + row * pzCell,
                    pzBoard.left + (col + 1) * pzCell,
                    pzBoard.top + (row + 1) * pzCell);
            int tile = slBoard[i];
            if (tile < 0) {
                // 空位：直接用页面顶部的淡蓝背景色填充，不写字、不画深色边框，
                // 看起来就是页面背景透出来的一个缺口。
                pFill.setColor(0xFFE1F5FE);
                c.drawRoundRect(r, dp(8), dp(8), pFill);
                continue;
            }
            int tc = tile % 3;
            int tr = tile / 3;
            pzSrc.set(tc * sw, tr * shh, (tc + 1) * sw, (tr + 1) * shh);
            pzDst.set(r);
            c.drawBitmap(pzBmp, pzSrc, pzDst, pzPaint);
            pzLine.setStyle(Paint.Style.STROKE);
            pzLine.setStrokeWidth(dp(2.5f));
            pzLine.setColor(0xFFFFFFFF);
            c.drawRoundRect(r, dp(6), dp(6), pzLine);
            pzLine.setStrokeWidth(dp(1f));
            pzLine.setColor(0x33000000);
            c.drawRoundRect(r, dp(6), dp(6), pzLine);
        }

        // 目标图放大到原来的 2 倍，方便宝宝看清完整图案
        float ts = Math.min(pzCell * 1.9f, dp(240));
        float thumbTop = pzBoard.bottom + dp(50);
        RectF thumb = new RectF(w / 2f - ts / 2f, thumbTop,
                w / 2f + ts / 2f, thumbTop + ts);
        pText.setColor(0xFF00695C);
        pText.setTextSize(Math.min(w, h) * 0.032f);
        drawCenter(c, "目标图", w / 2f, thumb.top - dp(16));
        c.drawBitmap(pzBmp, null, thumb, pzPaint);
        pzLine.setStrokeWidth(dp(2));
        pzLine.setColor(0xFF43A047);
        c.drawRoundRect(thumb, dp(8), dp(8), pzLine);
        pText.setColor(0xFF757575);
        pText.setTextSize(Math.min(w, h) * 0.030f);
        drawCenter(c, "挪了 " + slMoves + " 步", w / 2f, thumb.bottom + dp(28));

        if (nextRoundAt > 0L) {
            float bob = (float) Math.sin(t / 210.0) * dp(5);
            String s = "拼好啦！";
            pText.setTextSize(Math.min(w, h) * 0.075f);
            float tw = pText.measureText(s);
            float padX = dp(30);
            float cy = pzBoard.centerY() + bob;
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

    private void drawPuzzle(Canvas c, long t) {
        if (pzSlide) {
            drawSliding(c, t);
            return;
        }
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

        // 简单的白色分块线就够了，不加彩色边框
        pzLine.setStyle(Paint.Style.STROKE);
        pzLine.setStrokeWidth(dp(2.5f));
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
        // 语音尾部静音已裁掉，播完即进下一轮，不再多等
        int ms = host.say("a" + pzPic + "c");
        nextRoundAt = System.currentTimeMillis() + ms + 120L;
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

    /** 纯 emoji 字符串返回它的资源名（如 🦆 -> e1f986），否则 null。
     *  代码里所有 emoji 都由 gen_emoji_png.py 生成同名 PNG，MuMu 等缺字设备也能显示。 */
    private String emojiPngName(String s) {
        if (s == null || s.length() == 0) return null;
        int cp = s.codePointAt(0);
        boolean allEmoji = true;
        for (int i = 0; i < s.length(); ) {
            int c = s.codePointAt(i);
            // emoji 主码点、变体选择符 FE0F、零宽连接符 200D、肤色、性别符号都算
            if (!((c >= 0x1F000 && c <= 0x1FAFF) || (c >= 0x2600 && c <= 0x27BF)
                    || (c >= 0x2B00 && c <= 0x2BFF) || c == 0xFE0F || c == 0x200D
                    || c == 0x2640 || c == 0x2642 || (c >= 0x1F3FB && c <= 0x1F3FF))) {
                allEmoji = false;
                break;
            }
            i += Character.charCount(c);
        }
        if (!allEmoji) return null;
        // ZWJ 组合 emoji（👨‍🚒/👨‍⚕️/👨‍🍳）首码点都是 👨，只按首码点命名会三张撞成一张；
        // 含 200D 的用整串码点拼名区分（e1f468_200d_1f692），其余维持首码点不变。
        if (s.indexOf('‍') >= 0) {
            StringBuilder sb = new StringBuilder("e");
            for (int i = 0; i < s.length(); ) {
                int c = s.codePointAt(i);
                if (sb.length() > 1) sb.append('_');
                sb.append(Integer.toHexString(c));
                i += Character.charCount(c);
            }
            return sb.toString();
        }
        return "e" + Integer.toHexString(cp);
    }

    /** 在给定方框里居中画 emoji：始终用标准化 PNG（内容已居中），尺寸由 box 决定。 */
    private void drawEmojiBox(Canvas c, String s, float cx, float cy, float box) {
        String png = emojiPngName(s);
        Bitmap b = png == null ? null : img(png);
        if (b != null) {
            float sc = box / (float) b.getHeight();
            float w = b.getWidth() * sc;
            RectF dst = new RectF(cx - w / 2f, cy - box / 2f,
                    cx + w / 2f, cy + box / 2f);
            c.drawBitmap(b, null, dst, pBmp);
            return;
        }
        float old = pText.getTextSize();
        pText.setTextSize(box);
        Paint.FontMetrics fm = pText.getFontMetrics();
        c.drawText(s, cx, cy - (fm.ascent + fm.descent) / 2f, pText);
        pText.setTextSize(old);
    }

    private void drawCenter(Canvas c, String s, float cx, float cy) {
        String png = emojiPngName(s);
        // 系统字体有这个 emoji 就直接用字符画（真机/平板效果最好、圆润无描边）；
        // 系统缺字（如 MuMu）才回退到打包的 PNG，保证任何设备都能显示。
        boolean sysHas = false;
        try {
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                String probe = (s.indexOf('‍') >= 0)
                        ? s
                        : new String(Character.toChars(s.codePointAt(0)));
                sysHas = pText.hasGlyph(probe);
            }
        } catch (Throwable ignored) {
        }
        if (png != null && img(png) != null && !sysHas) {
            Bitmap b = img(png);
            float size = pText.getTextSize() * 0.82f;
            float scale = size / (float) b.getHeight();
            float w = b.getWidth() * scale;
            RectF dst = new RectF(cx - w / 2f, cy - size / 2f,
                    cx + w / 2f, cy + size / 2f);
            c.drawBitmap(b, null, dst, pBmp);
            return;
        }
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

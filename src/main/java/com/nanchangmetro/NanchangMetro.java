package com.nanchangmetro;

import com.mojang.logging.LogUtils;
import com.nanchangmetro.data.PidsTimeStyleEvents;
import com.nanchangmetro.net.NcmNetwork;
import net.fabricmc.api.ModInitializer;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;

/**
 * Nanchang Metro - High Platform Screen Doors for Minecraft Transit Railway.
 * <p>
 * Fabric 入口（原 Forge 版是 {@code @Mod} + 构造器 + {@code DeferredRegister.register(modBus)}）。
 * 顺序要求：{@link ModRegistry#init()} 必须在最前面 —— 它触发注册表静态初始化（方块 / 物品 /
 * 方块实体 / 创造标签），Fabric 是立即注册，必须赶在注册表冻结之前完成。
 */
public class NanchangMetro implements ModInitializer {
    public static final String MOD_ID = "nanchangmetro";
    public static final Logger LOGGER = LogUtils.getLogger();

    @Override
    public void onInitialize() {
        LOGGER.info("NanchangMetro build 20261201-perf1201: "
                + "客户端 tick 数据指纹合并（原先吊板站名 / 玻璃吊板 / 线路色三处各扫一遍全部车站、线路，"
                + "现在由 ClientData.refresh() 在本 tick 开头算一次，三个消费者只读结果 —— 判定公式不变）；"
                + "PIDS 屏面朝向判断的 y 旋转三角函数改为查表（每帧每屏省 2 次 sin/cos）；"
                + "删除未使用的 Mtr.voxelShapeByDirection 与两处无用 import");
        LOGGER.info("NanchangMetro build 20261201-pidsuv1201: "
                + "PIDS 视频 / 白框 / 红条 / 右上角 NC Metro logo 的叠层 UV 改回 1.20.1 的 0~16 模型像素单位"
                + "（1.20.4 的 TextureAtlasSprite#getU/#getV 只收归一化 0~1，本版若照抄再除以 16 会被二次缩小，"
                + "采样范围只剩 1/16 —— 表现就是视频区域放大成大色块、信息栏白底变红、logo 采到透明角消失）；"
                + "动态文字不受影响（文字不走图集 UV）");
        LOGGER.info("NanchangMetro build 20261125-pids-clock4: "
                + "PIDS 时间样式（石斧右键「PIDS时间样式」UI：游戏时间 / 现实时间，全局同步到所有客户端与服务端，"
                + "首次默认游戏时间、游戏时间只显示时间不显示日期）；"
                + "PIDS 动态文字按两块斜屏各自的外法线判断可见性（站在下方两面都画，不再丢一面）；"
                + "PIDS 屏幕视频叠层修正 TextureAtlasSprite UV 单位（0~16，不再只采左上角一小块）；"
                + "动态文字 / 视频外移量改为近处 0.005 模型像素贴合、远处按深度精度递增，不再悬浮；"
                + "文字平面贴到真实屏面（框面绕自身原点旋转后与视频面 6.43394/9.56606 共面，"
                + "旧值 6.3/9.7 会让文字整体外浮 0.134 模型像素，红条上看得出来）；"
                + "滚动字幕改为从右往左滚（速度不变，1 秒 1 字，平滑连续）；"
                + "PIDS 屏幕视频区域叠一层全亮（屏幕内容按满光照绘制）");
        // 构建标记：用来在 latest.log 里确认游戏实际加载的是哪一次构建
        // （PCL 版本隔离时游戏读的是 versions/<版本>/mods，容易替换错位置）
        LOGGER.info("NanchangMetro build 20261124-pids2uv v1.1.11201.test: "
                + "PIDS 动态文字：右侧本次/下次列车终点站与倒计时（剩余≥30秒四舍五入到分钟、最少1分钟，"
                + "所以2分05秒仍是2分钟；<30秒本次即将进站/下次即将到达，到站本次已经到站）、"
                + "日期时间、按 MC 天气变化的底部滚动字幕（平滑滚动，速度1秒1字）；"
                + "右上角显示南昌地铁图标（3/logo 的 NC Metro，贴图 pids_logo，前后两面都有）；"
                + "动态文字改用随模组打包的 3/ziti 字体（font/pids.json → psd_sign.ttf）；"
                + "保留司机门性能优化与 PIDS 碰撞箱；"
                + "① pids_ncm 整台显示屏 = **双格结构**，放一次出两格：玩家点的主格 + 自动拼在"
                + " facing 逆时针一侧（面对屏幕的右手边）的 180° 旋转版 `pids_ncm_partner`，"
                + "两格拼成的造型与用户手动「一块正常放 + 一块转 180° 放右边」一致；"
                + "拆任意一格另一格同时消失、整台只掉 1 个物品；"
                + "② pids杆子 同样双格一放；"
                + "③ 原来的 `pids2_ncm` 不再是独立方块，改成显示屏上的**屏内容**"
                + "（框 + dt1/dt2 两张 300 帧动画 + logo），已按「左右半格」切好烘进两个半格模型，"
                + "前后两面各一份（双面显示，贴图由原版动画系统自动播放）；"
                + "本版按 3/new/pids2.json 重算上下红条 UV：正面 伙伴1.2~1.75/主格0~1.2、"
                + "背面 伙伴0~1.2/主格1.2~1.75，整条首尾不再断色；"
                + "④ 物品图标换成 3/new 里的简化模型（pids_ncm_item = pids物品模型.json，"
                + "pids_pole_ncm_item = pids杆子.json）；PIDS 物品贴图改用专用 pids_item.png"
                + "（动态贴图 pids_dt1 第一帧 + 红框/信息栏/logo 合成），不再是 block/pids 深色占位图导致物品栏黑块；"
                + "⑤ 保留上一版修复：HorizontalDirectionalBlock 只声明 FACING 常量、不注册属性，"
                + "必须自己 createBlockStateDefinition(builder.add(FACING, MIRROR))，"
                + "否则 getShape 读 facing 抛 Cannot get property ... as it does not exist，"
                + "客户端在加载遮罩的方块状态烘焙阶段就崩；"
                + "① 屏蔽门左右下扇模型换成用户 20261123 的 Blockbench 版（左：22 元素，bbb 在 y15~18、厚度 0.01、"
                + "5 个面；右：21 元素，无 bbb），贴图引用仍指向 nanchangmetro:block/psd1|psd2|psd4；"
                + "② 终点站牌：只看「本站是不是线路终点站」（站序最后一站）——中间站无论玻璃变体都显示"
                + "「往XX方向 / 下一站」，只有真正的终点站方向部分才显示居中两行「终点站 / Terminus」"
                + "（无中间线路色横线 / 圆圈 / 箭头，按整排宽度居中，与焊了几块玻璃无关）；"
                + "③ 终点站的线路图不再按「剩余站数」掉头，保持线路自身方向（站序递增）。"
                + "保留 mapperf1：线路图烘焙 / 整排缓存提速（blendImage 只遍历落在贴图内的像素、"
                + "glassTopRun / glassSegmentIndex 一次扫描填满整段、方向牌布局缓存改原始 int 键）。"
                + "保留 glassrun1：修「3 格以上屏蔽玻璃刷一起后吊板线路图空一块」："
                + "① 刷子改成沿墙焊完整段同变体玻璃（旧版只焊点击列 + 相邻两列，4 格以上远端仍是 single、"
                + "吊板不显示内容）；② countRun 只数真正会显示的格子（SIGNED 或 side!=single），"
                + "不再把不显示的格子算进整排切片；③ 线路图单张纹理宽度上限固定 8192（高动态纹理分辨率下 "
                + "3 格会到 8329px，光影/Oculus 部分设备会整块不上传），单格超像素预算时循环降 layoutH；"
                + "④ LRU 淘汰的吊板贴图延到本帧 AFTER_LEVEL 再 release（光影的批处理会攒到帧末，"
                + "提前释放会让已进缓冲的牌子采到已删纹理）。"
                + "保留 seamfix2：换乘矩形压吊板边缘黑竖线（含单格屏蔽玻璃）：重写牌组排版——牌组按站点 x 归属格、"
                + "只在格内排；格内所有组中心均匀分布，牌保持原尺寸、空间不够就所有牌一起分担重叠"
                + "（不是只挤边缘），整组 clamp 在格内不压线。"
                + "保留 perf1：同一站的 measureInterchange 只量一遍、复用结果"
                + "（原来预计算与绘制各量一遍，同样参数同样结果都走 AWT 排版），"
                + "measureInterchange 去掉没人读的 sizes 二维数组返回值改 void、内联 interchangeBadgeSize。"
                + "保留此前："
                + "屏蔽门警示牌（psd_door_left_lower element 18）厚度从 0 恢复成 0.01："
                + "from z=0.988 不变、to z 改成 0.998，保留 north 单面；"
                + "（原来压成 0 是为了修和杆子重叠，现在按用户要求恢复厚度）；"
                + "换乘牌组水平避让：相邻两站的换乘矩形组之间必须留空隙，重叠就各往左/右让一半"
                + "（对称推开迭代到收敛 + 整体平移留在画布内；站点圆/链/站名不动）。"
                + "修复换乘矩形里「号线」等中文下沿被水平切平：renderRotatedUncached 在 0°/水平排版时"
                + "基线压到画布底部（anchorY=bh-2），中文下降部（竖钩/斜钩）被裁；改为按 ascent+2 定位，"
                + "墨迹完整（实测「号线」30px 墨迹高 28→30，英文/数字不变，60° 站名分支不动）；"
                + "（原来那里只认剪刀、刷子直接 PASS，所以「和玻璃连在一起的门吊板刷了没反应」）；"
                + "四档朝向按档位绝对决定（左0/右1/双2/空3：左双空=内容朝左、右=内容朝右）——"
                + "方向牌 swap=档位==右；线路图 flip=自然方向!=档位要求（双向/空白原来跟着线路自身方向走）；"
                + "刷箭头档位跨玻璃变体整条线一起改（混合/线路图/目的地/空 + 门洞吊板 + 角落吊板）；"
                + "旋转变排文字（线路图斜排站名 / 方向牌）加 LRU 缓存，同一(文本,字号,角度,粗体)不再重复走 AWT 排版，"
                + "资源重载时作废；"
                + "线路图缩距模式（车站数 > 玻璃格数×7 时全部画上、只压缩站间距，"
                + "字号/圆圈/色带/换乘牌尺寸不变；3 格=21 站、2 格=14 站）；"
                + "站台物品图标改用「压了屏蔽门」的顶面（platform_ncm_door）；"
                + "屏蔽门警示牌（psd_door_left_lower element 18，psd4 右下灰区文字）压成 z=0.988 单层面片，"
                + "不再与门扇右侧竖杆（0.998 起）叠在一起；"
                + "新增 MTR「香港站台方块」复制品 ×2 "
                + "（nanchangmetro:platform / platform_indented）—— 直接继承 mtr.block.BlockPlatform，"
                + "门类型自动切换（psd/apg/none）/ 内凹碰撞箱 / 列车站台判定全部保留；"
                + "南昌站台在屏蔽门（或低站台门）压顶时顶面换成 platform_na_2（黑面+黄线），"
                + "箭头换成 pic 里的 platform_arrow；"
                + "箭头只保留门洞正下方那 2 格（side 2/3），基类给 MTR 1 格门洞两侧画的 side 1/4 已清零；"
                + "MTR 原版站台维持自己的贴图与 4 格箭头逻辑不变；"
                + "性能：内凹站台的四向 VoxelShape 预计算（原先每次 getShape 都现算，射线追踪/碰撞每帧都问）；"
                + "资源：删掉不再被引用的 platform_psd/platform_apg 模型与 rock_1/rock_2/transparent/platform_hk_2 贴图；"
                + "物品栏顺序为最后两项；同时保留上一轮：站名（墙上）六联 —— "
                + "白/灰/黑 × 字体A(楷体)/字体B(行书)；站名牌二维吸附（cols×rows 一整块牌子）"
                + "，整块牌子共用一份设定：石斧 UI / 渲染器都读左下角那一格、写整块矩形，贴着放的新方块继承邻居设定；"
                + "性能：贴图缓存改 LRU（不再把在屏幕上的那张挤掉重烘）、站名吸附矩形按 tick 缓存；"
                + "模型：左上门扇绿色应急把手恢复建模原值（柱子厚度中间 z 1.298~1.398）；"
                + "全屏「站名设定」UI（四个等大颜色按钮 方块色/车站/线路/RGB应用，RGB 不足 6 位补 0、"
                + "空着当 000000）；车站/线路/RGB 颜色原色直给。"
                + " If this line is not in latest.log, a different jar is loaded.");
        ModRegistry.init();
        NcmNetwork.register();
        // PIDS 时间样式：玩家进服时同步一次（原 Forge 的 @EventBusSubscriber + PlayerLoggedInEvent）
        PidsTimeStyleEvents.init();
        // 自检（用户 20261123「南昌地铁标签里没有」）：把本模组注册的物品数 + PIDS 三个 id
        // 直接打进日志。以后只要看这一行，就能分清「加载的是旧 jar」和「物品真没注册 /
        // 标签真没加」，不用再猜。
        LOGGER.info("[NanchangMetro] 自检：已注册方块 {} 个 / 物品 {} 个；创造标签含 PIDS = {} / {}",
                ModRegistry.BLOCK_LIST.size(),
                ModRegistry.ITEM_LIST.size(),
                ModRegistry.PIDS_ITEM.getId(), ModRegistry.PIDS_POLE_ITEM.getId());
    }

    public static ResourceLocation id(String path) {
        return new ResourceLocation(MOD_ID, path);
    }
}

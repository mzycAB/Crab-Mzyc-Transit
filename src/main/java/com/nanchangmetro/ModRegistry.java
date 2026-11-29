package com.nanchangmetro;

import com.nanchangmetro.block.BlockNanchangPSDDiaoban;
import com.nanchangmetro.block.BlockNanchangPSDDiaobanLight;
import com.nanchangmetro.block.BlockNanchangPSDDoor;
import com.nanchangmetro.block.BlockNanchangPSDGlass;
import com.nanchangmetro.block.BlockNanchangPSDGlassTop;
import com.nanchangmetro.block.BlockNcmDriverDoor;
import com.nanchangmetro.block.BlockNcmDriverDoorLight;
import com.nanchangmetro.block.BlockNcmDriverDoorTop;
import com.nanchangmetro.block.BlockNcmPids;
import com.nanchangmetro.block.BlockNcmPlatform;
import com.nanchangmetro.block.BlockNcmStationNameWall;
import com.nanchangmetro.block.TileEntityNanchangPSDDiaoban;
import com.nanchangmetro.block.TileEntityNanchangPSDDoor;
import com.nanchangmetro.block.TileEntityNanchangPSDGlassTop;
import com.nanchangmetro.block.TileEntityNcmDriverDoor;
import com.nanchangmetro.block.TileEntityNcmDriverDoorTop;
import com.nanchangmetro.block.TileEntityNcmPids;
import com.nanchangmetro.block.TileEntityNcmStationName;
import com.nanchangmetro.item.ItemNanchangPSDDoor;
import com.nanchangmetro.item.ItemNanchangPSDGlass;
import com.nanchangmetro.item.ItemNcmDriverDoor;
import com.nanchangmetro.reg.RegObj;
import net.fabricmc.fabric.api.itemgroup.v1.FabricItemGroup;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.phys.shapes.Shapes;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

public class ModRegistry {
    /*
     * ==================================================================
     * mzycBetterMTR 兼容：方块注册名必须以 psd_ / apg_ 开头
     * ==================================================================
     * 对方不认识我们的类，也不按 instanceof 判（它编译期不依赖 MTR），
     * 而是按 **方块注册名的 path**（BuiltInRegistries.BLOCK.getKey(...).getPath()，
     * 忽略 namespace）做白名单：
     *
     *   SmoothLift.isPsdDoor(state)        -> path.startsWith("psd_door" | "apg_door")
     *   PsdDoorTracker.isPsdFamily(state)  -> path.startsWith("psd_"      | "apg_")
     *
     * 前者决定「石斧右键能不能开屏蔽门菜单」「门开合值采不采集」（铃声 / 到站播报 /
     * 进站报站的唯一数据来源），后者决定「门 + 幕墙 + 幕墙尾部连成的一串」怎么归并配置身份。
     * 原来的 ncm_psd_* 两个判据都不命中，所以菜单只能靠反射兜底、播报则完全静默。
     *
     * 这里把 5 个 **Block** 的注册名改成 psd_*_ncm：
     *   - 命名空间仍是 nanchangmetro，不会和 MTR 的 mtr:psd_door 撞 ID；
     *   - 只改 path，对方两个白名单同时命中，不需要 mixin / 反射 / 改对方的 jar；
     *   - 门必须叫 psd_door*，其余玻璃 / 吊板叫 psd_* 但**不能**以 psd_door 开头，
     *     这样它们才会被当成「幕墙成员」参与播报声源与射程，而不是被当成会响铃的门。
     *
     * Item 与 BlockEntityType 的注册名保持 ncm_psd_* 不变（物品是独立注册的自定义 Item，
     * 与方块 ID 无关）。
     */

    /*
     * ==================================================================
     * Fabric 化说明（1.20.4）
     * ==================================================================
     * Forge 的 DeferredRegister 在 RegisterEvent 时才建对象；Fabric 是**立即注册**：
     * 静态字段初始化按声明顺序执行，所以下面的字段顺序就是注册顺序，不能随意调整 ——
     *   - Block 必须早于引用它的 BlockEntityType / BlockItem；
     *   - 创造标签（CREATIVE_TAB）必须在 TAB_ICON 之后。
     * 注册进原版注册表用 Registry.register(BuiltInRegistries.X, id, value)。
     */

    /** 已注册方块（只用于自检日志 / 调试计数）。 */
    public static final List<Block> BLOCK_LIST = new ArrayList<>();

    /** 已注册物品（只用于自检日志 / 调试计数）。 */
    public static final List<Item> ITEM_LIST = new ArrayList<>();

    private static <T> RegObj<T> reg(Registry<T> registry, String path, Supplier<T> factory) {
        ResourceLocation key = NanchangMetro.id(path);
        return new RegObj<>(key, Registry.register(registry, key, factory.get()));
    }

    private static RegObj<Block> block(String path, Supplier<Block> factory) {
        RegObj<Block> obj = reg(BuiltInRegistries.BLOCK, path, factory);
        BLOCK_LIST.add(obj.get());
        return obj;
    }

    private static RegObj<Item> item(String path, Supplier<Item> factory) {
        RegObj<Item> obj = reg(BuiltInRegistries.ITEM, path, factory);
        ITEM_LIST.add(obj.get());
        return obj;
    }

    private static <T extends BlockEntity> RegObj<BlockEntityType<T>> blockEntity(
            String path, Supplier<BlockEntityType<T>> factory) {
        ResourceLocation key = NanchangMetro.id(path);
        BlockEntityType<T> value = factory.get();
        // 原版注册表是 Registry<BlockEntityType<?>>，实例类型 BlockEntityType<T> 是其子类型
        Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, key, value);
        return new RegObj<>(key, value);
    }

    /**
     * 站名墙方块 → 物品。
     * <p>
     * {@code Block.asItem()} 要靠 {@code Item.BY_BLOCK} 这张表（中键选取、掉落 / 配方显示都会用到），
     * 而原版 {@code BlockItem} 的构造函数不保证把方块登记进去。
     * 这里自己记一份，方块 {@code asItem()} 直接查这张表，不依赖注册顺序。
     */
    private static final Map<Block, Item> STATION_NAME_ITEMS = new IdentityHashMap<>();

    public static Item stationNameItem(Block block) {
        Item item = STATION_NAME_ITEMS.get(block);
        return item != null ? item : Items.AIR;
    }

    private static RegObj<Item> registerStationNameItem(String id, RegObj<Block> block) {
        Block b = block.get();
        return item(id, () -> {
            BlockItem blockItem = new BlockItem(b, new Item.Properties());
            STATION_NAME_ITEMS.put(b, blockItem);
            return blockItem;
        });
    }

    /**
     * 站台方块 → 物品，理由同上（站名墙那张表）。
     */
    private static final Map<Block, Item> PLATFORM_ITEMS = new IdentityHashMap<>();

    public static Item platformItem(Block block) {
        Item item = PLATFORM_ITEMS.get(block);
        return item != null ? item : Items.AIR;
    }

    private static RegObj<Item> registerPlatformItem(String id, RegObj<Block> block) {
        Block b = block.get();
        return item(id, () -> {
            BlockItem blockItem = new BlockItem(b, new Item.Properties());
            PLATFORM_ITEMS.put(b, blockItem);
            return blockItem;
        });
    }

    /**
     * PIDS 两块 → 物品，理由同上（{@link #STATION_NAME_ITEMS}）。
     */
    private static final Map<Block, Item> PIDS_ITEMS = new IdentityHashMap<>();

    public static Item pidsItem(Block block) {
        Item item = PIDS_ITEMS.get(block);
        return item != null ? item : Items.AIR;
    }

    private static RegObj<Item> registerPidsItem(String id, RegObj<Block> block) {
        Block b = block.get();
        return item(id, () -> {
            BlockItem blockItem = new BlockItem(b, new Item.Properties());
            PIDS_ITEMS.put(b, blockItem);
            return blockItem;
        });
    }

    // ------------------------------------------------------------------ 站台（香港）
    // MTR 原版 mtr:platform / mtr:platform_indented 的两份复制品，方块属性逐项照抄：
    //   platform          : of().requiresCorrectToolForDrops().strength(2.0F)
    //   platform_indented : 同上 + noOcclusion()（内凹模型不是整格）
    // 注册名保持 platform / platform_indented（命名空间不同，不会撞 ID），这样和原版
    // 一一对应、比对资源时一眼能认出来；物品沿用本模组的 ncm_ 前缀。
    // 注：mzycBetterMTR 的白名单只认 psd_ / apg_ 前缀，站台不该命中，这里也不需要。

    /** 站台方块（香港）——整格版。 */
    public static final RegObj<Block> PLATFORM =
            block("platform", () -> new BlockNcmPlatform(
                    new org.mtr.mapping.holder.BlockSettings(BlockBehaviour.Properties.of()
                            .requiresCorrectToolForDrops().strength(2.0F)), false));

    /** 站台方块（香港）——内凹版，模型比整格浅 6 像素。 */
    public static final RegObj<Block> PLATFORM_INDENTED =
            block("platform_indented", () -> new BlockNcmPlatform(
                    new org.mtr.mapping.holder.BlockSettings(BlockBehaviour.Properties.of()
                            .requiresCorrectToolForDrops().strength(2.0F).noOcclusion()), true));

    public static final RegObj<Item> PLATFORM_ITEM =
            registerPlatformItem("ncm_platform", PLATFORM);

    public static final RegObj<Item> PLATFORM_INDENTED_ITEM =
            registerPlatformItem("ncm_platform_indented", PLATFORM_INDENTED);

    public static final RegObj<Block> PSD_DOOR =
            block("psd_door_ncm", BlockNanchangPSDDoor::new);

    public static final RegObj<Item> PSD_DOOR_ITEM =
            item("ncm_psd_door", () -> new ItemNanchangPSDDoor(new Item.Properties()));

    public static final RegObj<BlockEntityType<TileEntityNanchangPSDDoor>> PSD_DOOR_BE =
            blockEntity("ncm_psd_door",
                    () -> BlockEntityType.Builder.of(TileEntityNanchangPSDDoor::new, PSD_DOOR.get()).build(null));

    // ------------------------------------------------------------------ 司机门（手动，用户 20261124）
    // 模型来自工作区根目录 `3/new`（司机门(左下/左上/右下/右上).json + 吊板 + 双态门灯）。
    // 它**不是**普通屏蔽门：不跟列车联动，只有玩家手持 MTR 原版司机钥匙右键才开关，
    // 所以方块注册名故意不带 psd_ 前缀 —— 别让 mzycBetterMTR 把它当成自动门去采集开合值。
    // 一套 = 1 格宽 × 3 格高（下扇 + 上扇 + 吊板），两个物品只区分铰链在左还是右。
    public static final RegObj<Block> DRIVER_DOOR =
            block("ncm_driver_door", BlockNcmDriverDoor::new);

    /** 司机门上方那格吊板（含开关两态的中间门灯），随门物品一起放下，没有单独物品。 */
    public static final RegObj<Block> DRIVER_DOOR_TOP =
            block("ncm_driver_door_top", BlockNcmDriverDoorTop::new);

    public static final RegObj<Item> DRIVER_DOOR_LEFT_ITEM =
            item("ncm_driver_door_left",
                    () -> new ItemNcmDriverDoor(new Item.Properties(), true));
    public static final RegObj<Item> DRIVER_DOOR_RIGHT_ITEM =
            item("ncm_driver_door_right",
                    () -> new ItemNcmDriverDoor(new Item.Properties(), false));

    public static final RegObj<BlockEntityType<TileEntityNcmDriverDoor>> DRIVER_DOOR_BE =
            blockEntity("ncm_driver_door",
                    () -> BlockEntityType.Builder.of(TileEntityNcmDriverDoor::new, DRIVER_DOOR.get()).build(null));

    /** 门灯的模型提供者：只给吊板门灯 BER 取模型用，世界里不会出现。 */
    public static final RegObj<Block> DRIVER_DOOR_LIGHT =
            block("ncm_driver_door_light", BlockNcmDriverDoorLight::new);

    /** 吊板方块实体：只作为门灯 BER 的挂载点。 */
    public static final RegObj<BlockEntityType<TileEntityNcmDriverDoorTop>> DRIVER_DOOR_TOP_BE =
            blockEntity("ncm_driver_door_top",
                    () -> BlockEntityType.Builder.of(TileEntityNcmDriverDoorTop::new,
                            DRIVER_DOOR_TOP.get()).build(null));


    /** 吊板指示灯的"模型提供者"，只给灯的 BER 取模型用，世界里不会出现。 */
    public static final RegObj<Block> PSD_DIAOBAN_LIGHT =
            block("psd_diaoban_light_ncm", BlockNanchangPSDDiaobanLight::new);

    /** 门洞上方的吊板（吊箱 + 指示灯），由门物品一起放下来，没有单独的物品。 */
    public static final RegObj<Block> PSD_DIAOBAN =
            block("psd_diaoban_ncm", BlockNanchangPSDDiaoban::new);

    /**
     * 玻璃墙体（NCM3 包里的「玻璃门部分」）：门洞与门洞之间那一截 2 格高的墙。
     * 放下时一律是独立一格（{@code single}），只有拿 MTR 刷子右键才连成一片，
     * 形态（连体左/中/右、独立、尾端左右）见 {@link BlockNanchangPSDGlass}。
     */
    public static final RegObj<Block> PSD_GLASS =
            block("psd_glass_ncm", BlockNanchangPSDGlass::new);

    /** 玻璃墙顶上那格吊板，随玻璃一起放下，没有单独的物品。 */
    public static final RegObj<Block> PSD_GLASS_TOP =
            block("psd_glass_top_ncm", BlockNanchangPSDGlassTop::new);

    /** 玻璃吊板的方块实体：只给线路色带的 BER 当挂载点（见 TileEntityNanchangPSDGlassTop）。 */
    public static final RegObj<BlockEntityType<TileEntityNanchangPSDGlassTop>> PSD_GLASS_TOP_BE =
            blockEntity("ncm_psd_glass_top",
                    () -> BlockEntityType.Builder.of(TileEntityNanchangPSDGlassTop::new, PSD_GLASS_TOP.get()).build(null));

    public static final RegObj<Item> PSD_GLASS_ITEM =
            item("ncm_psd_glass", () -> new ItemNanchangPSDGlass(new Item.Properties()));

    /** 「尾端玻璃」：和普通玻璃是同一个方块，只是放出来就是 side=end_left / end_right 的收头柱。 */
    public static final RegObj<Item> PSD_GLASS_END_ITEM =
            item("ncm_psd_glass_end",
                    () -> new ItemNanchangPSDGlass(new Item.Properties(), true));

    /** 只用「往XX方向」牌子的玻璃（用户 20261118）。 */
    public static final RegObj<Item> PSD_GLASS_DEST_ITEM =
            item("ncm_psd_glass_dest",
                    () -> new ItemNanchangPSDGlass(new Item.Properties(), false,
                            BlockNanchangPSDGlass.SignMode.DEST));

    /** 只用「线路图」牌子的玻璃（用户 20261118）。 */
    public static final RegObj<Item> PSD_GLASS_ROUTE_ITEM =
            item("ncm_psd_glass_route",
                    () -> new ItemNanchangPSDGlass(new Item.Properties(), false,
                            BlockNanchangPSDGlass.SignMode.ROUTE));

    /** 吊板上什么都不画的玻璃（用户 20261119）—— 线路色带照画，只是没有牌子内容。 */
    public static final RegObj<Item> PSD_GLASS_NONE_ITEM =
            item("ncm_psd_glass_none",
                    () -> new ItemNanchangPSDGlass(new Item.Properties(), false,
                            BlockNanchangPSDGlass.SignMode.NONE));


    public static final RegObj<BlockEntityType<TileEntityNanchangPSDDiaoban>> PSD_DIAOBAN_BE =
            blockEntity("ncm_psd_diaoban",
                    () -> BlockEntityType.Builder.of(TileEntityNanchangPSDDiaoban::new, PSD_DIAOBAN.get()).build(null));

    // ------------------------------------------------------------------ PIDS（乘客信息显示屏）
    // 用户 20261123 的两套 Blockbench 模型（Nanchang Metro Mod/pids）：
    //   pids.json     整台 PIDS（杆子 + 双面 22.5° 斜屏）
    //   pids杆子.json 单独一根 16 像素高的杆子
    // pids2.json 不是独立方块了（用户 20261123 晚）：它是显示屏上的**屏内容**
    // （框 + dt1/dt2 逐帧动画 + logo），已经烘进 pids_ncm / pids_ncm_partner 两个半格模型里。
    // 两块都是**双格结构**：放一次 = 两格（主格 + 180° 旋转版拼在右边），见 BlockNcmPids。
    // 注册名不用 psd_ / apg_ 前缀：mzycBetterMTR 的白名单只认那两类，
    // PIDS 不是屏蔽门 / 幕墙，不该被它当成门去采集开合值。

    /**
     * 整台 PIDS（双格：杆子 + 双面斜屏，屏面 = dt1 / dt2 动画）。选择框 / 碰撞箱：杆子 + 屏体。
     * 发光照抄 MTR {@code BlockPIDSBaseHorizontal}：{@code lightLevel(state -> 5)} —— 等级和范围
     * 都和 MTR 一致（5 级光照按原版衰减，曼哈顿半径 5 格），MTR 的 Vertical 基类同样是 5。
     * lightLevel 是方块级属性，对 mirror=false/true 两格（姐妹）都生效，不用各加一次；
     * 杆子 PIDS_POLE 和 MTR 的 pids_pole 一样不发光。
     */
    public static final RegObj<Block> PIDS =
            block("pids_ncm", () -> new BlockNcmPids(
                    pidsProperties().lightLevel(state -> 5),
                    // 选择框 / 碰撞箱直接按模型包围盒：杆子 + 整块屏体（含 22.5° 斜屏和顶部两侧翼板），
                    // 不再是只覆盖中间薄薄一层的窄框。
                    Shapes.or(Block.box(8, 0, 7.5, 9, 16, 8.5),
                            Block.box(0, 0, 3.1, 12.2, 13.8, 12.9))));

    /** 单独的 PIDS 杆子（同样双格一放）。 */
    public static final RegObj<Block> PIDS_POLE =
            block("pids_pole_ncm", () -> new BlockNcmPids(pidsProperties(),
                    Block.box(8, 0, 7.5, 9, 16, 8.5)));

    public static final RegObj<Item> PIDS_ITEM = registerPidsItem("ncm_pids", PIDS);
    public static final RegObj<Item> PIDS_POLE_ITEM = registerPidsItem("ncm_pids_pole", PIDS_POLE);

    /**
     * PIDS 屏幕动态文字用的方块实体；杆子也共用同一个类型（渲染器会跳过杆子）。
     * <p>
     * ★ 这个 BE 继承的是 MTR 的 {@code IPIDS$TileEntityPIDS}（不是裸 BlockEntity），
     * 这样刷子右键才能直接打开 MTR 原版的 PIDS 配置界面：MTR 的
     * {@code openPIDSConfigScreenS2C} / {@code receivePIDSMessageC2S} 全按
     * {@code IPIDS$TileEntityPIDS} 判类型，继承后「界面 + 保存 + 同步」都白拿。
     */
    public static final RegObj<BlockEntityType<TileEntityNcmPids>> PIDS_BE =
            blockEntity("ncm_pids",
                    () -> BlockEntityType.Builder.of(TileEntityNcmPids::new,
                            PIDS.get(), PIDS_POLE.get()).build(null));

    /** 金属外壳，镐子挖（tag 见 data/minecraft/tags/blocks/mineable/pickaxe.json）。 */
    private static BlockBehaviour.Properties pidsProperties() {
        return BlockBehaviour.Properties.of()
                .requiresCorrectToolForDrops()
                .strength(2.0F)
                .sound(SoundType.METAL)
                .noOcclusion();
    }

    // ------------------------------------------------------------------ 站名（墙上）
    // MTR 原版 mtr:station_name_wall / _gray / _black 的六份复制品：
    // 三种文字颜色 × 两套随模组打包的字体（A 楷体 / B 行书）。
    // 物品栏顺序按用户要求：白A、灰A、黑A、白B、灰B、黑B。

    public static final RegObj<Block> STATION_NAME_WALL_A_WHITE =
            block("station_name_wall_a_white",
                    () -> new BlockNcmStationNameWall(BlockNcmStationNameWall.NameColor.WHITE,
                            BlockNcmStationNameWall.FontSet.A));
    public static final RegObj<Block> STATION_NAME_WALL_A_GRAY =
            block("station_name_wall_a_gray",
                    () -> new BlockNcmStationNameWall(BlockNcmStationNameWall.NameColor.GRAY,
                            BlockNcmStationNameWall.FontSet.A));
    public static final RegObj<Block> STATION_NAME_WALL_A_BLACK =
            block("station_name_wall_a_black",
                    () -> new BlockNcmStationNameWall(BlockNcmStationNameWall.NameColor.BLACK,
                            BlockNcmStationNameWall.FontSet.A));
    public static final RegObj<Block> STATION_NAME_WALL_B_WHITE =
            block("station_name_wall_b_white",
                    () -> new BlockNcmStationNameWall(BlockNcmStationNameWall.NameColor.WHITE,
                            BlockNcmStationNameWall.FontSet.B));
    public static final RegObj<Block> STATION_NAME_WALL_B_GRAY =
            block("station_name_wall_b_gray",
                    () -> new BlockNcmStationNameWall(BlockNcmStationNameWall.NameColor.GRAY,
                            BlockNcmStationNameWall.FontSet.B));
    public static final RegObj<Block> STATION_NAME_WALL_B_BLACK =
            block("station_name_wall_b_black",
                    () -> new BlockNcmStationNameWall(BlockNcmStationNameWall.NameColor.BLACK,
                            BlockNcmStationNameWall.FontSet.B));

    public static final RegObj<Item> STATION_NAME_WALL_A_WHITE_ITEM =
            registerStationNameItem("station_name_wall_a_white", STATION_NAME_WALL_A_WHITE);
    public static final RegObj<Item> STATION_NAME_WALL_A_GRAY_ITEM =
            registerStationNameItem("station_name_wall_a_gray", STATION_NAME_WALL_A_GRAY);
    public static final RegObj<Item> STATION_NAME_WALL_A_BLACK_ITEM =
            registerStationNameItem("station_name_wall_a_black", STATION_NAME_WALL_A_BLACK);
    public static final RegObj<Item> STATION_NAME_WALL_B_WHITE_ITEM =
            registerStationNameItem("station_name_wall_b_white", STATION_NAME_WALL_B_WHITE);
    public static final RegObj<Item> STATION_NAME_WALL_B_GRAY_ITEM =
            registerStationNameItem("station_name_wall_b_gray", STATION_NAME_WALL_B_GRAY);
    public static final RegObj<Item> STATION_NAME_WALL_B_BLACK_ITEM =
            registerStationNameItem("station_name_wall_b_black", STATION_NAME_WALL_B_BLACK);

    /** 六个站名墙变体共用一个方块实体类型（颜色 / 字体从方块实例读）。 */
    public static final RegObj<BlockEntityType<TileEntityNcmStationName>> STATION_NAME_WALL_BE =
            blockEntity("ncm_station_name_wall",
                    () -> BlockEntityType.Builder.of(TileEntityNcmStationName::new,
                            STATION_NAME_WALL_A_WHITE.get(), STATION_NAME_WALL_A_GRAY.get(),
                            STATION_NAME_WALL_A_BLACK.get(), STATION_NAME_WALL_B_WHITE.get(),
                            STATION_NAME_WALL_B_GRAY.get(), STATION_NAME_WALL_B_BLACK.get()).build(null));

    /**
     * Hidden item that only exists to give the creative tab a custom icon
     * ({@link CreativeModeTab#icon} takes an {@link ItemStack}, not a texture).
     * It is never added to any tab, so players only ever see it as the tab icon.
     */
    public static final RegObj<Item> TAB_ICON =
            item("tab_icon", () -> new Item(new Item.Properties()));

    /**
     * Dedicated creative tab for this mod, placed right after MTR's own tabs.
     * <p>
     * 原 Forge 版用 {@code DeferredRegister<CreativeModeTab>} + 末尾静态块注册；
     * Fabric 用 {@link FabricItemGroup#builder()} 立即注册（必须在 {@link #TAB_ICON} 之后）。
     */
    public static final RegObj<CreativeModeTab> CREATIVE_TAB =
            reg(BuiltInRegistries.CREATIVE_MODE_TAB, "main", () -> FabricItemGroup.builder()
                    .title(Component.translatable("itemGroup." + NanchangMetro.MOD_ID))
                    .icon(() -> new ItemStack(TAB_ICON.get()))
                    .displayItems((parameters, output) -> {
                        // 排序：屏蔽门 → 屏蔽玻璃 → 终点站 → 线路图 → 无信息 → 屏蔽玻璃拐角 → 司机门（左/右）。
                        // 「终点站 / 线路图 / 无信息」紧跟在「屏蔽玻璃」右侧，不放在「屏蔽玻璃角落」右边。
                        output.accept(PSD_DOOR_ITEM.get());
                        output.accept(PSD_GLASS_ITEM.get());
                        output.accept(PSD_GLASS_DEST_ITEM.get());
                        output.accept(PSD_GLASS_ROUTE_ITEM.get());
                        output.accept(PSD_GLASS_NONE_ITEM.get());
                        output.accept(PSD_GLASS_END_ITEM.get());
                        // 司机门（用户 20261124）：手动平开门，左 / 右两种铰链，排在屏蔽玻璃拐角后面
                        output.accept(DRIVER_DOOR_LEFT_ITEM.get());
                        output.accept(DRIVER_DOOR_RIGHT_ITEM.get());
                        // PIDS（用户 20261123）：整台显示屏 → 单独杆子（都是一放两格）
                        output.accept(PIDS_ITEM.get());
                        output.accept(PIDS_POLE_ITEM.get());
                        // 站名（墙上）：白A → 灰A → 黑A → 白B → 灰B → 黑B（用户指定顺序）
                        output.accept(STATION_NAME_WALL_A_WHITE_ITEM.get());
                        output.accept(STATION_NAME_WALL_A_GRAY_ITEM.get());
                        output.accept(STATION_NAME_WALL_A_BLACK_ITEM.get());
                        output.accept(STATION_NAME_WALL_B_WHITE_ITEM.get());
                        output.accept(STATION_NAME_WALL_B_GRAY_ITEM.get());
                        output.accept(STATION_NAME_WALL_B_BLACK_ITEM.get());
                        // 站台（香港）放最后（用户 20261122）。
                        output.accept(PLATFORM_ITEM.get());
                        output.accept(PLATFORM_INDENTED_ITEM.get());
                    })
                    .build());

    /**
     * 供入口类触发本类静态初始化用。
     * <p>
     * Fabric 没有 {@code DeferredRegister.register(modBus)} 这一步：注册发生在静态字段初始化时，
     * 只要保证 GameStart 前类被加载一次（下面这些字段被读到）即可。
     */
    public static void init() {
        // 无内容：目的就是让 JVM 加载本类、执行静态初始化
    }
}

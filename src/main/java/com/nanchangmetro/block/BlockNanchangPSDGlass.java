package com.nanchangmetro.block;

import com.nanchangmetro.ModRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.core.registries.BuiltInRegistries;

import java.util.ArrayList;
import java.util.List;

/**
 * 南昌地铁高屏蔽门的**玻璃墙体**（NCM3 包里的 `玻璃门部分`），门洞与门洞之间那一截墙。
 * <p>
 * 模型是 2 格高（下扇 / 上扇各一格），顶上还有一格 {@link BlockNanchangPSDGlassTop}（玻璃吊板），
 * 和门洞（下扇 + 上扇 + 吊板）一样高。
 * <p>
 * <b>默认互不相连</b>：刚放下的每一格都是 {@code single}（两端都带立柱），摆得再密也不会自己变。
 * 想像 MTR 那样连成一整片，要拿 **MTR 的刷子右键**（{@link #use}）——手动吸附，不是邻居一变就自动合并。
 * <p>
 * 六种形态由一个属性 {@link #SIDE} 选：包里模型分连体左 / 连体中 / 连体右 / 独立 / 尾端左 / 尾端右，
 * 对应 left / middle / right / single / end_left / end_right。尾端两档由 {@link #endSideFor} 按
 * 逆时针侧有没有「墙」（门或玻璃，见 {@link #isWallBlock}）自动选，柱子落在没墙的那一头。
 * 吸附之后 {@link #sideFor} 才按
 * 「两边都焊上了没有」算：
 * <ul>
 *   <li>两侧都焊上 → {@code middle}（不带立柱）</li>
 *   <li>只有 {@code +X} 侧（= 顺时针侧）焊上 → 断口在 {@code -X} 侧 → {@code left}（立柱画在 -X 端）</li>
 *   <li>只有 {@code -X} 侧（= 逆时针侧）焊上 → 断口在 {@code +X} 侧 → {@code right}</li>
 *   <li>两侧都没焊 → {@code single}</li>
 * </ul>
 * <p>
 * <b>门不算邻居</b>：玻璃贴着屏蔽门那一侧永远保留立柱（门自己有门框，缺了就是一截空档）。
 * <p>
 * 「模型局部 +X = {@code facing.getClockWise()}」这条在 {@code RenderNanchangPSDDoor} 里用门的
 * 滑动方向定死过，这里沿用同一套 blockstate 的 y 旋转（见 {@code _tools/build_assets.py} 的
 * {@code FACING_Y}），所以玻璃墙和门扇永远同一个朝向。
 * <p>
 * 玻璃是静止的，用普通方块模型画（不进方块实体），碰撞用一个 2/16 厚的薄片。
 * <p>
 * <b>MTR 4 版为什么不继承 MTR 的 {@code BlockPSDGlass}</b>：MTR 3 时代继承它，只为了命中
 * 站台方块里「{@code instanceof BlockPSDGlass} 才换屏蔽门贴图」的判断；MTR 4 的站台贴图
 * 由本模组自己的 blockstate 决定（{@code door_type} 三个变体都指向南昌模型），不再需要这层继承。
 * 保持原生方块反而更干净：状态属性（6 档 side / sign_mode / connected / half）完全由本类定义，
 * 不会和 MTR 的 {@code side} 属性冲突。
 */
public class BlockNanchangPSDGlass extends Block {

    /** 六种形态。名字直接进 blockstate（{@code side=left} 等），必须和资源文件名对上。 */
    public enum GlassSide implements StringRepresentable {
        LEFT("left"),
        MIDDLE("middle"),
        RIGHT("right"),
        SINGLE("single"),
        END_LEFT("end_left"),
        END_RIGHT("end_right");

        private final String name;

        GlassSide(String name) {
            this.name = name;
        }

        @Override
        public String getSerializedName() {
            return name;
        }
    }

    /**
     * 这块玻璃顶上吊板显示什么（用户 20261118 新增两种专用玻璃 + 20261119 无信息玻璃）：
     * <ul>
     *   <li>{@link #MIXED}：沿站台 1、2 交替显示「往XX方向」与「线路图」（原有物品，保持不变）；</li>
     *   <li>{@link #DEST}：只显示「往XX方向 / 下一站」（目的地牌）；</li>
     *   <li>{@link #ROUTE}：只显示线路图；</li>
     *   <li>{@link #NONE}：吊板上<b>什么都不画</b>（线路色带照画）。</li>
     * </ul>
     * <b>不同变体之间不焊接</b>：只有 {@code SIGN_MODE} 相同的玻璃才连成一片、才参与整排切片。
     */
    public enum SignMode implements StringRepresentable {
        MIXED("mixed"),
        DEST("dest"),
        ROUTE("route"),
        NONE("none");

        private final String name;

        SignMode(String name) {
            this.name = name;
        }

        @Override
        public String getSerializedName() {
            return name;
        }
    }

    public static final EnumProperty<GlassSide> SIDE =
            EnumProperty.create("side", GlassSide.class);

    /** 吊板显示内容的变体（见 {@link SignMode}）。旧存档 / 默认一律是混合显示。 */
    public static final EnumProperty<SignMode> SIGN_MODE =
            EnumProperty.create("sign_mode", SignMode.class);

    /** true = 已经用刷子吸附过（只会跟同样吸附过的邻居连成一片）。默认 false，谁也不连。 */
    public static final BooleanProperty CONNECTED = BooleanProperty.create("connected");

    /** 下扇 / 上扇（和原版门一样的两格高）。 */
    public static final EnumProperty<DoubleBlockHalf> HALF = BlockStateProperties.DOUBLE_BLOCK_HALF;

    /** 一次刷子最多把多长的一段同变体玻璃焊上（防意外死循环，和 {@code PsdLine} 的整线扫描上限一致）。 */
    private static final int MAX_WELD_RUN = 512;

    /** 墙体自身在模型里就是 2/16 厚的一层板，局部 z 2/16 ~ 4/16。 */
    private static final double Z_MIN = 2.0D / 16.0D;
    private static final double Z_MAX = 4.0D / 16.0D;
    /** 尾端那块收头柱：局部 z 3/16 一直退到 16/16。 */
    private static final double END_Z_MIN = 3.0D / 16.0D;

    /** [side][facing] 预先烘好，别每次渲染都算一遍。 */
    private static final VoxelShape[][] SHAPES = buildShapes();

    public BlockNanchangPSDGlass() {
        // 与 MTR 屏蔽门玻璃一致的方块属性：不可推动、硬度 3、非整格（薄板模型）；
        // 破碎/踩踏音效跟 MTR 屏蔽门一致用 stone（MTR 的 PSD 方块没有单独设 sound），不用原版玻璃音（用户 20261129）
        super(BlockBehaviour.Properties.of()
                .requiresCorrectToolForDrops()
                .strength(3.0F)
                .sound(SoundType.STONE)
                .noOcclusion());
        registerDefaultState(stateDefinition.any()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH)
                .setValue(SIDE, GlassSide.SINGLE)
                .setValue(SIGN_MODE, SignMode.MIXED)
                .setValue(CONNECTED, false)
                .setValue(HALF, DoubleBlockHalf.LOWER));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(BlockStateProperties.HORIZONTAL_FACING, SIDE, SIGN_MODE, CONNECTED, HALF);
    }

    /**
     * 中键选取（pick block）要靠这个。
     * <p>
     * 玻璃物品是自定义的 {@link Item}（不是 {@link net.minecraft.world.item.BlockItem}），
     * 不会自动登记进 {@code Item.BY_BLOCK}，所以 {@code Block} 默认的 {@code asItem()} 拿不到东西，
     * 中键点了没反应。门那边一直有这个覆写，所以门能中键选。
     */
    @Override
    public Item asItem() {
        return ModRegistry.PSD_GLASS_ITEM.get();
    }

    /** 中键选取：按显示变体给对应物品（尾端只在混合变体保留尾端物品）。 */
    @Override
    public ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state) {
        return new ItemStack(itemFor(signModeAt(state), isEnd(state.getValue(SIDE))));
    }

    /**
     * 显示变体 → 物品。四种变体各有自己的物品；尾端物品只有混合变体有，
     * 目的地 / 线路图 / 无信息玻璃按 Shift 放的尾端拆下来返回同变体的普通物品。
     */
    public static Item itemFor(SignMode mode, boolean end) {
        return switch (mode) {
            case DEST -> ModRegistry.PSD_GLASS_DEST_ITEM.get();
            case ROUTE -> ModRegistry.PSD_GLASS_ROUTE_ITEM.get();
            case NONE -> ModRegistry.PSD_GLASS_NONE_ITEM.get();
            default -> end
                    ? ModRegistry.PSD_GLASS_END_ITEM.get()
                    : ModRegistry.PSD_GLASS_ITEM.get();
        };
    }

    // ------------------------------------------------------------------ 形态

    /**
     * 按两侧「已经吸附过」的邻居算形态。**只在 connected 时才调用**——
     * 没吸附的玻璃永远是 {@code single}，放得再密也不会自己合并。
     * <p>
     * 尾端按方向判断（见 {@link #isWeldedTowards}）：只有接在它**接缝侧**的玻璃才算焊上；
     * 接在回廊侧（插进站台那条边）的玻璃不算，柱子要留着。
     */
    public static GlassSide sideFor(BlockGetter level, BlockPos pos, Direction facing) {
        SignMode mode = signModeAt(level.getBlockState(pos));
        boolean cw = isWeldedTowards(level.getBlockState(pos.relative(facing.getClockWise())),
                facing.getClockWise(), mode);
        boolean ccw = isWeldedTowards(level.getBlockState(pos.relative(facing.getCounterClockWise())),
                facing.getCounterClockWise(), mode);
        if (cw && ccw) {
            return GlassSide.MIDDLE;
        }
        if (!cw && !ccw) {
            return GlassSide.SINGLE;
        }
        if (cw) {
            // +X（顺时针）侧焊上了 → 断口在 -X 侧，立柱画在 -X 端
            return GlassSide.LEFT;
        }
        return GlassSide.RIGHT;
    }

    /**
     * 尾端收头柱：柱子放在**没有墙**的那一头。
     * <p>
     * <b>2026-11-07 修复「遇到门不镜像、始终左侧状态」</b>：原来这里只写
     * {@code instanceof BlockNanchangPSDGlass}，于是只有逆时针（局部 -X）侧是**本模组玻璃**时才
     * 镜像成 {@code end_right}；那一侧是屏蔽门（或 MTR 原版玻璃）时判断恒为 false，
     * 永远落回 {@code end_left} —— 收头柱和门叠在一起，也就是用户看到的「始终保持左侧状态」。
     * <p>
     * 现在「墙」统一用 MTR 的公共基类 {@link BlockPSDAPGBase} 判定：
     * 门的 {@code BlockPSDDoor / BlockAPGDoor}、玻璃的 {@code BlockPSDGlass / BlockAPGGlass}、
     * 尾端玻璃的 {@code BlockPSDGlassEnd / BlockAPGGlassEnd} 全部继承它（本模组两个方块也在内），
     * 而 psd_top 吊板 {@code BlockPSDTop} 不继承，不会被误算成墙。
     * <p>
     * 注意这<b>不</b>等于 {@link #sideFor} 的「门不算邻居」：那条管的是普通玻璃吸附后要不要收掉
     * 接缝侧立柱（贴门那侧必须保留门框立柱），这里管的是尾端收头柱朝哪一头，两条规则互不相干。
     */
    public static GlassSide endSideFor(BlockGetter level, BlockPos pos, Direction facing) {
        // 2026-11-12 回退：曾经加过「门侧优先」（门在哪一头就把收头柱立在哪一头），
        // 实机确认那会把整块转角镜像 —— 垂直回廊冒在墙中间、贴着门，而不是收在墙的尽头。
        // 恢复 2026-11-10（用户确认正常的版本）的规则：柱子落在「没有墙」的那一头。
        return isWallBlock(level.getBlockState(pos.relative(facing.getCounterClockWise())))
                ? GlassSide.END_RIGHT : GlassSide.END_LEFT;
    }

    /** 这一格是不是屏蔽门 / 屏蔽玻璃墙体（MTR 原版 + 本模组，不含 psd_top 吊板）。 */
    private static boolean isWallBlock(BlockState state) {
        final Block block = state.getBlock();
        return block instanceof BlockNanchangPSDGlass
                || block instanceof org.mtr.block.BlockPSDAPGBase;
    }

    /**
     * 「这一格算不算已经焊进墙里」——邻居据此决定要不要把接缝那侧的立柱收掉。
     * <p>
     * 只认 {@link #CONNECTED}，**尾端不再永远算连上**：尾端现在也有 {@code *_welded} 变体
     * （收掉接缝侧那根细柱），没吸附时它自己就带着柱子。
     * <p>
     * 原来无条件把尾端当连上，于是「转角 + 玻璃」刷分开时，邻居玻璃那侧的立柱永远收着，
     * 只有被刷的那一格长回柱子（用户 20261113 反馈）。改成按吸附状态判断后，刷一下两边一起恢复。
     * <p>
     * {@code fromMe} 是「从我这一格指向它」的方向。尾端要额外核对方向：它的 {@code CONNECTED}
     * 只代表**接缝侧**焊上了；从回廊侧（插进站台那条边）贴过来时不算焊上，否则那块玻璃朝回廊
     * 的柱子会被收掉（用户 20261113 反馈）。
     */
    private static boolean isWeldedTowards(BlockState state, Direction fromMe, SignMode ownMode) {
        if (!(state.getBlock() instanceof BlockNanchangPSDGlass) || !state.hasProperty(CONNECTED)) {
            return false;
        }
        // 不同变体（混合 / 目的地 / 线路图 / 无信息）默认不焊在一起（用户 20261118）；
        // 但转角（END_LEFT / END_RIGHT）只负责几何收头、本身不画牌子，可以和 4 种变体焊在一起（用户 20261129）
        if (signModeAt(state) != ownMode && !isEnd(state.getValue(SIDE))) {
            return false;
        }
        if (!state.getValue(CONNECTED)) {
            return false;
        }
        if (isEnd(state.getValue(SIDE))) {
            Direction own = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
            Direction seam = endSeamDirection(state.getValue(SIDE), own);
            return seam == fromMe.getOpposite();
        }
        return true;
    }

    /** 尾端（手动收头柱）不参与自动吸附。 */
    public static boolean isEnd(GlassSide side) {
        return side == GlassSide.END_LEFT || side == GlassSide.END_RIGHT;
    }

    /**
     * 尾端玻璃的「接缝侧」＝没有收头柱的那一头。
     * {@code END_LEFT} 的收头柱在局部 -X（逆时针），接缝在 +X（顺时针）；{@code END_RIGHT} 反之。
     * welded 模型收掉的正是这一侧的立柱（end_left 删 x 14.7~16，end_right 删 x 0~1.3）。
     */
    private static Direction endSeamDirection(GlassSide end, Direction facing) {
        return end == GlassSide.END_LEFT ? facing.getClockWise() : facing.getCounterClockWise();
    }

    /**
     * 尾端能不能换成 welded 模型（把接缝侧那根立柱收掉）。
     * <p>
     * <b>规则只有一条：不能和门刷在一起。</b>
     * <ul>
     *   <li>接缝侧是<b>门</b>（{@link BlockPSDAPGDoorBase}，PSD/APG 门 + 本模组门全在内）
     *       → 一律不焊。门自己有门框，收掉立柱就是一截空档（2026-11-12 用户反馈的贴图消失）；</li>
     *   <li>接缝侧是<b>任意玻璃墙</b>（{@link BlockPSDAPGGlassBase}：本模组玻璃 +
     *       MTR 的 PSD/APG 玻璃 / 尾端玻璃全在内）→ 照常焊成一片，这是正常用法；</li>
     *   <li>接缝侧什么都没有 → 没有可焊的对象，保留立柱（不把孤立转角刷成裸玻璃）。</li>
     * </ul>
     * 用户明确：「转角玻璃和玻璃可以刷在一起，只是不能和门刷一起」。
     * 又因为 {@code endSideFor} 把收头柱放在没有墙的一头，门只要挨着转角就必然在接缝侧，
     * 所以「接缝侧是门」等价于「转角挨着门」，门禁不会漏。
     * <p>
     * 上下两格都看一眼：邻居更新是逐格通知的，别在只放下半格那一瞬间把状态抖掉。
     */
    private static boolean canWeldEnd(BlockGetter level, BlockPos lowerPos,
                                      Direction facing, GlassSide end) {
        BlockState own = level.getBlockState(lowerPos);
        // 转角对显示变体不敏感：混合 / 线路图 / 目的地 / 无信息都能焊（用户 20261129）
        return hasWeldableGlass(level, lowerPos.relative(endSeamDirection(end, facing)),
                signModeAt(own), true);
    }

    /**
     * 某个位置上下两格能不能当焊接对象：有门就 false（门优先），
     * 有任意玻璃墙（本模组 / MTR PSD/APG / 尾端）就 true，什么都没有就 false。
     * <p>
     * 本模组玻璃默认还要求 <b>SIGN_MODE 相同</b>：混合 / 目的地 / 线路图 / 无信息互不焊接（用户 20261118）；
     * 但转角例外（{@code anyMode}）：转角可以和任意变体的玻璃焊在一起（用户 20261129）。
     */
    private static boolean hasWeldableGlass(BlockGetter level, BlockPos pos, SignMode ownMode,
                                            boolean anyMode) {
        boolean glass = false;
        for (int up = 0; up <= 1; up++) {
            BlockState state = level.getBlockState(pos.above(up));
            Block block = state.getBlock();
            if (block instanceof org.mtr.block.BlockPSDAPGDoorBase) {
                return false;
            }
            if (block instanceof BlockNanchangPSDGlass && !anyMode
                    && signModeAt(state) != ownMode && !isEnd(state.getValue(SIDE))) {
                continue;
            }
            if (block instanceof BlockNanchangPSDGlass
                    || block instanceof org.mtr.block.BlockPSDAPGGlassBase) {
                glass = true;
            }
        }
        return glass;
    }

    /** 读取玻璃（或玻璃吊板）的显示变体；没有该属性的方块按混合处理。 */
    public static SignMode signModeAt(BlockState state) {
        return state.hasProperty(SIGN_MODE) ? state.getValue(SIGN_MODE) : SignMode.MIXED;
    }

    /** 邻居变了：吸附过的重算形态，没吸附的永远是独立一格。 */
    @Override
    public void neighborChanged(BlockState state, Level level, BlockPos pos, Block block,
                                BlockPos fromPos, boolean isMoving) {
        super.neighborChanged(state, level, pos, block, fromPos, isMoving);
        if (level.isClientSide) {
            return;
        }
        GlassSide current = state.getValue(SIDE);
        // 尾端收头柱要落在「没有墙的那一头」：邻居（门或玻璃）后来才砌上来时也要重算。
        // 原来这里直接 return，于是「先放尾端、后摆门」永远停在放下去那一刻的朝向，
        // 和 endSideFor 只认玻璃叠加起来，就是用户看到的「遇到门不镜像、始终左侧状态」。
        if (isEnd(current)) {
            // 一切以「下扇」那格为准：放置时 ItemNanchangPSDGlass 传的也是下扇位置。
            // MTR 的 APG 门可能只有一格高，若上下两格各自按自己那一层的邻居算，
            // 就会算出「下半格 end_right、上半格 end_left」的撕裂状态。
            BlockPos lowerPos = lowerOf(pos, state);
            BlockState lowerState = level.getBlockState(lowerPos);
            Direction facing = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
            GlassSide base = lowerState.getBlock() instanceof BlockNanchangPSDGlass
                    ? lowerState.getValue(SIDE) : current;
            GlassSide updatedEnd = endSideFor(level, lowerPos, facing);
            if (updatedEnd != base) {
                // 整列同步（上下两格 + 顶上吊板），别只改触发的那一格。
                setEndSideColumn(level, lowerPos, updatedEnd);
            }
            // 接缝侧后来砌了门 / 玻璃被拆掉：把焊掉的立柱还回来（自愈），已经摆好的结构不用拆了重摆。
            if (lowerState.getBlock() instanceof BlockNanchangPSDGlass) {
                boolean connected = lowerState.getValue(CONNECTED);
                boolean keepConnected = connected
                        && canWeldEnd(level, lowerPos, facing, updatedEnd);
                if (keepConnected != connected) {
                    setColumn(level, lowerPos, keepConnected, updatedEnd);
                }
            }
            return;
        }
        GlassSide updated = state.getValue(CONNECTED)
                ? sideFor(level, pos, state.getValue(BlockStateProperties.HORIZONTAL_FACING))
                : GlassSide.SINGLE;
        if (updated != current) {
            level.setBlock(pos, state.setValue(SIDE, updated), 3);
            syncTop(level, pos, updated);
        }
    }

    /**
     * 刷子右键：**吸附 / 断开**。
     * <ul>
     *   <li>没吸附 → 这一格和紧挨着的两块玻璃一起吸附（接缝处的立柱立刻消失，连成一片）；</li>
     *   <li>已经吸附 → 只断开这一格，恢复成独立一格（两端又长出立柱）。</li>
     * </ul>
     * **整列一起改**：玻璃是上下两格（下扇 / 上扇），刷哪一格都是上下两格 + 顶上那格吊板一起同步，
     * 不然就会出现「上面吸上了、下面还分开」或者「刷了没反应」（其实动的是另一半）。
     * <p>
     * 剪刀**不归这里**——剪刀是「把顶上那格吊板从玻璃上分离」，见
     * {@link BlockNanchangPSDGlassTop#use}。玻璃墙本身不会被剪开。
     * 尾端只在 end_left / end_right 之间按邻居换朝向，不会变成 left/middle；刷它会把紧挨着的两列玻璃吸过来。
     */
    @Override
    public ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                       Player player, InteractionHand hand, BlockHitResult hit) {
        if (!isBrush(player.getItemInHand(hand))) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (level.isClientSide) {
            return ItemInteractionResult.SUCCESS;
        }
        BlockPos lowerPos = lowerOf(pos, state);
        BlockState lowerState = level.getBlockState(lowerPos);
        if (!(lowerState.getBlock() instanceof BlockNanchangPSDGlass)) {
            return ItemInteractionResult.CONSUME;
        }
        Direction facing = lowerState.getValue(BlockStateProperties.HORIZONTAL_FACING);
        if (isEnd(lowerState.getValue(SIDE))) {
            GlassSide end = lowerState.getValue(SIDE);
            // 尾端只有一条能焊的边：沿墙轴的接缝侧。
            // 插进站台的回廊侧（facing 反方向）永远保留末端封边柱，不和任何玻璃焊，
            // 从隔壁玻璃刷过来也不会动它（见 weldColumn）。
            boolean weld = !lowerState.getValue(CONNECTED)
                    && canWeldEnd(level, lowerPos, facing, end);
            if (weld) {
                // 从转角刷出去：转角不挑变体，两侧的普通玻璃（混合 / 线路图 / 目的地 / 无信息）
                // 都要一起焊上，否则只收掉转角自己的柱子（用户 20261129）
                weldColumn(level, lowerPos.relative(facing.getClockWise()),
                        facing.getCounterClockWise());
                weldColumn(level, lowerPos.relative(facing.getCounterClockWise()),
                        facing.getClockWise());
            }
            setColumn(level, lowerPos, weld, end);
            return ItemInteractionResult.CONSUME;
        }

        if (lowerState.getValue(CONNECTED)) {
            // 断开：整列变回独立，邻居保持原样（它们会各自补回朝这边的立柱）
            setColumn(level, lowerPos, false, GlassSide.SINGLE);
            // 紧挨着的转角要一起断开：尾端模型只认 CONNECTED，不跟着 side 重算，
            // 不显式清掉的话刷一次只有玻璃那格长回柱子，转角还粘着。
            unweldEndNeighbours(level, lowerPos, facing);
        } else {
            // 吸附：**整段同变体玻璃一起焊上**（用户 20261122）。
            // 旧行为只焊「点的那一列 + 紧挨着的两列」，4 格以上刷中间时最边上一列仍是
            // single、吊板不显示内容 —— 用户看到的就是「3 块以上刷一起后线路图空了一块」。
            // 现在沿墙把连续的同 SIGN_MODE 玻璃全部标成已吸附，再统一重算 side / 同步吊板。
            SignMode ownMode = signModeAt(lowerState);
            weldRun(level, lowerPos, facing, ownMode);
        }
        return ItemInteractionResult.CONSUME;
    }

    /** 从任意半格找到这一列的下扇位置。 */
    private static BlockPos lowerOf(BlockPos pos, BlockState state) {
        return state.getValue(HALF) == DoubleBlockHalf.LOWER ? pos : pos.below();
    }

    /**
     * 把这一列（下扇 + 上扇）统一设成同一组 connected / side，再同步顶上那格玻璃吊板。
     * 尾端那一列只改焊接布尔，side 保持原样——收头柱位置不能乱动。
     */
    private static void setColumn(Level level, BlockPos lowerPos, boolean connected,
                                  GlassSide side) {
        for (int up = 0; up <= 1; up++) {
            BlockPos p = lowerPos.above(up);
            BlockState s = level.getBlockState(p);
            if (s.getBlock() instanceof BlockNanchangPSDGlass) {
                GlassSide keep = isEnd(s.getValue(SIDE)) ? s.getValue(SIDE) : side;
                level.setBlock(p, s.setValue(CONNECTED, connected)
                        .setValue(SIDE, keep), 3);
            }
        }
        syncTop(level, lowerPos, side);
    }

    /**
     * 尾端换朝向时**整列**（上下两格 + 顶上吊板）一起改，{@link #CONNECTED} 保持不动
     * （刷子吸附状态不该被一次邻居变化清掉）。
     * <p>
     * 只在 side 真的不同时才 setBlock，所以重复 neighborChanged 不会连锁抖动；
     * 另一半和吊板随后收到的通知算出来的结果也相同，会直接幂等返回。
     */
    private static void setEndSideColumn(Level level, BlockPos lowerPos, GlassSide side) {
        for (int up = 0; up <= 1; up++) {
            BlockPos p = lowerPos.above(up);
            BlockState s = level.getBlockState(p);
            if (s.getBlock() instanceof BlockNanchangPSDGlass
                    && isEnd(s.getValue(SIDE)) && s.getValue(SIDE) != side) {
                level.setBlock(p, s.setValue(SIDE, side), 3);
            }
        }
        syncTop(level, lowerPos, side);
    }

    /**
     * 一次刷子把整段连续的同变体玻璃焊上（用户 20261122）。
     * <p>
     * 为什么不是只焊紧挨着的两列：玻璃吊板的整排切片按 {@code CONNECTED} 数格子，
     * 只焊两列时远端那一列仍是 {@code single}、自己不显示内容，但用户已经把它当成
     * 「连在一起」了 —— 画面上就是线路图少一块。这里沿墙走完整段：
     * <ul>
     *   <li>只走 {@link BlockNanchangPSDGlass}，遇到门 / 其他方块 / 不同 {@link SignMode} 停；</li>
     *   <li>遇到尾端（转角）只按它的接缝侧焊一次，焊上后停，不跨过转角继续走；</li>
     *   <li>先把所有列标成 {@code CONNECTED}（flag 2，不触发连锁 neighborChanged），
     *       再逐列算 {@code side} 并同步顶上吊板 —— 否则先算的列看到的邻居还没焊上。</li>
     * </ul>
     */
    private static void weldRun(Level level, BlockPos lowerPos, Direction facing, SignMode ownMode) {
        List<BlockPos> columns = new ArrayList<>();
        columns.add(lowerPos);
        for (Direction dir : new Direction[]{facing.getClockWise(), facing.getCounterClockWise()}) {
            BlockPos p = lowerPos.relative(dir);
            for (int i = 0; i < MAX_WELD_RUN; i++) {
                BlockState s = level.getBlockState(p);
                if (!(s.getBlock() instanceof BlockNanchangPSDGlass)) {
                    break;
                }
                // 普通玻璃要求同变体；转角不挑变体（用户 20261129）
                if (signModeAt(s) != ownMode && !isEnd(s.getValue(SIDE))) {
                    break;
                }
                BlockPos lower = lowerOf(p, s);
                boolean corner = isEnd(s.getValue(SIDE));
                if (corner) {
                    // 转角只认接缝侧；焊不上（贴门 / 从回廊侧过来）就到此为止。
                    Direction own = s.getValue(BlockStateProperties.HORIZONTAL_FACING);
                    if (endSeamDirection(s.getValue(SIDE), own) != dir.getOpposite()
                            || !canWeldEnd(level, lower, own, s.getValue(SIDE))) {
                        break;
                    }
                }
                columns.add(lower);
                if (corner) {
                    break;
                }
                p = p.relative(dir);
            }
        }
        // 1) 整段先标 CONNECTED（flag 2 = 只同步客户端，不触发邻居重算）。
        for (BlockPos p : columns) {
            for (int up = 0; up <= 1; up++) {
                BlockPos q = p.above(up);
                BlockState s = level.getBlockState(q);
                if (s.getBlock() instanceof BlockNanchangPSDGlass && !s.getValue(CONNECTED)) {
                    level.setBlock(q, s.setValue(CONNECTED, true), 2);
                }
            }
        }
        // 2) 所有列都焊上之后再算 side / 同步吊板，得到正确的 left / middle / right。
        for (BlockPos p : columns) {
            BlockState s = level.getBlockState(p);
            if (!(s.getBlock() instanceof BlockNanchangPSDGlass)) {
                continue;
            }
            if (isEnd(s.getValue(SIDE))) {
                // 转角 side 不变，只把 CONNECTED 同步到吊板（welded 模型 / 色带要用）。
                syncTop(level, p, s.getValue(SIDE));
            } else {
                setColumn(level, p, true,
                        sideFor(level, p, s.getValue(BlockStateProperties.HORIZONTAL_FACING)));
            }
        }
    }

    /**
     * 把邻居那一列（上下两格）也标成已吸附（它自己的 neighborChanged 会重算 side）。
     * <p>
     * 刷相邻玻璃时也会顺带焊到尾端那一列 —— 这里同样挡住「尾端贴门」的情况，
     * 否则从隔壁刷一下，门边那根立柱照样会被收掉。
     * <p>
     * {@code fromTarget} 是从被焊那一列**指回刷子所在列**的方向。转角只认接缝侧：
     * 从回廊侧（插进站台那条边）或收头柱那侧刷过来直接返回，转角一点不动。
     * <p>
     * 只会动 {@link #CONNECTED}（沿墙轴的接缝侧）；转角插进站台的回廊侧不参与任何刷子焊接。
     * <p>
     * 这里只由「刷转角」调用，所以不再按显示变体拦截：转角可以和 4 种变体的玻璃焊在一起
     * （用户 20261129）。普通玻璃之间的「不同变体不互焊」由 {@link #weldRun} 负责。
     */
    private static void weldColumn(Level level, BlockPos pos, Direction fromTarget) {
        BlockState lowerState = level.getBlockState(pos);
        if (lowerState.getBlock() instanceof BlockNanchangPSDGlass
                && isEnd(lowerState.getValue(SIDE))) {
            // 用这一列**自己**的 facing 算接缝侧，别用刷子所在列的（墙里混朝向时更稳）
            Direction own = lowerState.getValue(BlockStateProperties.HORIZONTAL_FACING);
            GlassSide side = lowerState.getValue(SIDE);
            // 只有从接缝侧刷过来才动转角；从回廊侧 / 收头柱那侧贴过来一律不焊
            if (endSeamDirection(side, own) != fromTarget) {
                return;
            }
            if (!canWeldEnd(level, lowerOf(pos, lowerState), own, side)) {
                return;
            }
        }
        for (int up = 0; up <= 1; up++) {
            BlockPos p = pos.above(up);
            BlockState s = level.getBlockState(p);
            if (s.getBlock() instanceof BlockNanchangPSDGlass && !s.getValue(CONNECTED)) {
                level.setBlock(p, s.setValue(CONNECTED, true), 3);
            }
        }
    }

    /**
     * 把紧挨着的尾端（转角）列取消吸附。
     * <p>
     * 尾端模型只看 {@link #CONNECTED}（welded 变体少一根接缝柱），不跟着 {@link #SIDE} 重算，
     * 所以断开普通玻璃时必须显式清掉它，才能做到「刷一下两边同时长回柱子」。
     * 普通玻璃邻居不用管：它们的 neighborChanged 会按 {@link #sideFor} 自己补回立柱。
     */
    private static void unweldEndNeighbours(Level level, BlockPos lowerPos, Direction facing) {
        for (Direction dir : new Direction[]{facing.getClockWise(), facing.getCounterClockWise()}) {
            BlockPos p = lowerPos.relative(dir);
            BlockState s = level.getBlockState(p);
            if (!(s.getBlock() instanceof BlockNanchangPSDGlass) || !isEnd(s.getValue(SIDE))) {
                continue;
            }
            // 只断开「我就在它接缝侧」的转角；回廊侧 / 收头柱那侧的转角不受这块玻璃影响
            Direction seam = endSeamDirection(s.getValue(SIDE),
                    s.getValue(BlockStateProperties.HORIZONTAL_FACING));
            if (seam != dir.getOpposite() || !s.getValue(CONNECTED)) {
                continue;
            }
            setColumn(level, p, false, s.getValue(SIDE));
        }
    }

    /** 玻璃墙上的形态 / 焊接状态变了，把顶上那格玻璃吊板跟着改（吊板只在 attached 时跟随）。 */
    static void syncTop(Level level, BlockPos pos, GlassSide side) {
        BlockState lowerState = level.getBlockState(pos);
        boolean isGlass = lowerState.getBlock() instanceof BlockNanchangPSDGlass;
        boolean connected = isGlass && lowerState.getValue(CONNECTED);
        SignMode mode = signModeAt(lowerState);
        // 「显示过牌子」的粘性标记（用户 20261119）：这一刻焊着、而且不是孤立一格 → 永久置 true。
        // 之后拆到只剩一块（side 变回 single）也保持 true，吊板继续显示内容（按 1 格宽压缩）；
        // 反过来，刷单块时 side 一直是 single，永远不会被置 true —— 也就是「单块刷不出来」。
        boolean signed = connected && side != GlassSide.SINGLE;
        for (int up = 1; up <= 2; up++) {
            BlockPos above = pos.above(up);
            BlockState aboveState = level.getBlockState(above);
            if (aboveState.getBlock() instanceof BlockNanchangPSDGlassTop) {
                // 已经被剪刀分离出去的吊板形态是冻结的，别再动它
                if (!aboveState.getValue(BlockNanchangPSDGlassTop.ATTACHED)) {
                    return;
                }
                boolean keepSigned = aboveState.getValue(BlockNanchangPSDGlassTop.SIGNED) || signed;
                if (aboveState.getValue(SIDE) != side
                        || aboveState.getValue(BlockNanchangPSDGlassTop.CONNECTED) != connected
                        || aboveState.getValue(BlockNanchangPSDGlassTop.SIGNED) != keepSigned
                        || aboveState.getValue(SIGN_MODE) != mode) {
                    level.setBlock(above, aboveState.setValue(SIDE, side)
                            .setValue(SIGN_MODE, mode)
                            .setValue(BlockNanchangPSDGlassTop.CONNECTED, connected)
                            .setValue(BlockNanchangPSDGlassTop.SIGNED, keepSigned), 3);
                }
                return;
            }
            if (!(aboveState.getBlock() instanceof BlockNanchangPSDGlass)) {
                return;
            }
        }
    }

    /** MTR 的刷子（`mtr:brush`）。MTR 没暴露刷子的类，只能按注册名认。 */
    static boolean isBrush(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return id != null && "mtr".equals(id.getNamespace()) && "brush".equals(id.getPath());
    }

    // ------------------------------------------------------------------ 形状

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPES[state.getValue(SIDE).ordinal()][facingIndex(state.getValue(BlockStateProperties.HORIZONTAL_FACING))];
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return getShape(state, level, pos, context);
    }

    /** 别让天空光整柱穿过去，否则整片墙永远全亮。 */
    @Override
    public boolean propagatesSkylightDown(BlockState state, BlockGetter level, BlockPos pos) {
        return false;
    }

    private static VoxelShape[][] buildShapes() {
        VoxelShape[][] out = new VoxelShape[GlassSide.values().length][4];
        for (GlassSide side : GlassSide.values()) {
            VoxelShape local = localShape(side);
            for (Direction facing : Direction.Plane.HORIZONTAL) {
                out[side.ordinal()][facingIndex(facing)] = rotate(local, facing);
            }
        }
        return out;
    }

    /** 模型原样（facing = north / y 不转）时的形状。 */
    private static VoxelShape localShape(GlassSide side) {
        return switch (side) {
            case END_LEFT -> Shapes.or(
                    Shapes.box(4.0D / 16.0D, 0.0D, Z_MIN, 1.0D, 1.0D, Z_MAX),
                    Shapes.box(2.0D / 16.0D, 0.0D, END_Z_MIN, 4.0D / 16.0D, 1.0D, 1.0D));
            case END_RIGHT -> Shapes.or(
                    Shapes.box(0.0D, 0.0D, Z_MIN, 12.0D / 16.0D, 1.0D, Z_MAX),
                    Shapes.box(12.0D / 16.0D, 0.0D, END_Z_MIN, 14.0D / 16.0D, 1.0D, 1.0D));
            default -> Shapes.box(0.0D, 0.0D, Z_MIN, 1.0D, 1.0D, Z_MAX);
        };
    }

    /**
     * 按 blockstate 的 y 旋转把局部形状转到世界坐标。四档的映射和
     * `_tools/build_assets.py` 的 {@code FACING_Y}（north=不转 / east=90 / south=180 / west=270）一致，
     * 已用吊板那套**实机验证过**的形状表反推校对过（见 README「吊板」一节）。
     */
    static VoxelShape rotate(VoxelShape shape, Direction facing) {
        if (facing == Direction.NORTH) {
            return shape;
        }
        VoxelShape out = Shapes.empty();
        for (AABB box : shape.toAabbs()) {
            AABB rotated = switch (facing) {
                case EAST -> new AABB(1.0D - box.maxZ, box.minY, box.minX,
                        1.0D - box.minZ, box.maxY, box.maxX);
                case SOUTH -> new AABB(1.0D - box.maxX, box.minY, 1.0D - box.maxZ,
                        1.0D - box.minX, box.maxY, 1.0D - box.minZ);
                case WEST -> new AABB(box.minZ, box.minY, 1.0D - box.maxX,
                        box.maxZ, box.maxY, 1.0D - box.minX);
                default -> box;
            };
            out = Shapes.or(out, Shapes.create(rotated));
        }
        return out;
    }

    static int facingIndex(Direction facing) {
        return switch (facing) {
            case EAST -> 1;
            case SOUTH -> 2;
            case WEST -> 3;
            default -> 0;
        };
    }

    // ------------------------------------------------------------------ 掉落 / 拆解

    /** 掉落全由代码给（{@link #playerWillDestroy}），这里的掉落表一律空。 */
    @Override
    public java.util.List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        return java.util.List.of();
    }

    /**
     * 拆任意半格都算拆整段：另一半 + 顶上那格玻璃吊板一起消失，生存模式回收 1 个玻璃物品。
     * （吊板是被「下面没墙了」这条连带规则带走的，见 {@link BlockNanchangPSDGlassTop#neighborChanged}。）
     */
    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide) {
            BlockPos other = state.getValue(HALF) == DoubleBlockHalf.LOWER ? pos.above() : pos.below();
            BlockState otherState = level.getBlockState(other);
            if (otherState.is(this)) {
                level.destroyBlock(other, false);
            }
            if (player == null || !player.isCreative()) {
                Block.popResource(level, pos, new ItemStack(
                        itemFor(signModeAt(state), isEnd(state.getValue(SIDE)))));
            }
        }
        return super.playerWillDestroy(level, pos, state, player);
    }
}

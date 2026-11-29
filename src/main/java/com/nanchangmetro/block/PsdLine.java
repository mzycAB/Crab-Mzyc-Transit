package com.nanchangmetro.block;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * 一整条「高屏蔽门 + 屏蔽玻璃」线上的吊板操作。
 * <p>
 * 剪刀以前只处理被点的那一块（门洞吊板还额外配对处理另一块），结果一条站台上的几十个吊板
 * 要一个个剪。这里改成**沿墙走一整条线**：从任意一块吊板出发，沿着它自己的
 * {@code facing.getClockWise()} / {@code getCounterClockWise()} 两个方向一直走到不是吊板为止，
 * 把门洞吊板和玻璃吊板都算在同一条线上（它们在墙上是紧挨着排的），然后一次性改 attached。
 * <p>
 * 线是直的（MTR 的屏蔽门本来就是沿站台一条直线），所以左右各扫一遍就够，不需要图搜索。
 */
public final class PsdLine {

    /** 一条线最多扫这么多格，防止意外情况下死循环。 */
    private static final int MAX_LENGTH = 512;

    /**
     * 整排序号 / 段序号的渲染缓存（键 = 方块位置的长编码）。
     * <p>
     * 吊板 BER 每帧、每格都会问一次「我在整排里排第几、这是第几段」，
     * 而这两个数都要沿墙扫描，整段吊板就是 O(格数²)。缓存后每帧只是查表；
     * 方块结构变化（刷子吸附 / 拆放）最多延迟 1 个客户端 tick（50ms）才反映，
     * 由 {@link #clearRenderCache()} 在每个 tick 清一次。
     * <p>
     * 用 fastutil 的<b>原始 long 键</b>表（不是 {@code Map<Long, …>}）：BER 每帧每格都要查，
     * {@code Map<Long, …>} 每次 get 都要把 long 装箱成一个 Long 对象 —— 一条站台几十块吊板
     * 就是每帧上百分配。原始键表的 get/put 都不产生垃圾。
     */
    private static final Long2ObjectOpenHashMap<int[]> RUN_CACHE = new Long2ObjectOpenHashMap<>();
    private static final Long2IntOpenHashMap SEGMENT_CACHE = new Long2IntOpenHashMap();
    private static final int CACHE_MAX = 8192;

    /** 客户端每个 tick 调一次：结构变化最迟 1 tick 后生效，避免每帧沿墙扫描。 */
    public static void clearRenderCache() {
        RUN_CACHE.clear();
        SEGMENT_CACHE.clear();
    }

    private PsdLine() {
    }

    /** 这块是不是「吊板」——门洞吊板 或 玻璃吊板。 */
    public static boolean isHeader(BlockState state) {
        return state.getBlock() instanceof BlockNanchangPSDDiaoban
                || state.getBlock() instanceof BlockNanchangPSDGlassTop;
    }

    /** 吊板当前的 attached 值。 */
    public static boolean isAttached(BlockState state) {
        if (state.getBlock() instanceof BlockNanchangPSDDiaoban) {
            return state.getValue(BlockNanchangPSDDiaoban.ATTACHED);
        }
        if (state.getBlock() instanceof BlockNanchangPSDGlassTop) {
            return state.getValue(BlockNanchangPSDGlassTop.ATTACHED);
        }
        return true;
    }

    /** 吊板下面还有没有它该跟着的东西（门洞吊板看门，玻璃吊板看玻璃墙）。 */
    public static boolean hasSupport(Level level, BlockPos pos, BlockState state) {
        if (state.getBlock() instanceof BlockNanchangPSDDiaoban) {
            return BlockNanchangPSDDiaoban.doorBelow(level, pos) != null;
        }
        return level.getBlockState(pos.below()).getBlock() instanceof BlockNanchangPSDGlass;
    }

    /** 沿墙面方向把整条线上的吊板收集起来（含起点本身）。 */
    public static List<BlockPos> line(Level level, BlockPos start, BlockState startState) {
        List<BlockPos> out = new ArrayList<>();
        out.add(start);
        if (!isHeader(startState)) {
            return out;
        }
        // 玻璃吊板的整条线只含**同一显示变体**（混合 / 目的地 / 线路图），
        // 剪子分离、刷箭头档位都不会跨到另一种玻璃上（用户 20261118）。
        BlockNanchangPSDGlass.SignMode mode =
                startState.getBlock() instanceof BlockNanchangPSDGlassTop
                        ? BlockNanchangPSDGlass.signModeAt(startState) : null;
        Direction facing = startState.getValue(BlockStateProperties.HORIZONTAL_FACING);
        Direction[] both = {facing.getClockWise(), facing.getCounterClockWise()};
        for (Direction dir : both) {
            BlockPos pos = start.relative(dir);
            while (out.size() < MAX_LENGTH) {
                BlockState state = level.getBlockState(pos);
                if (!isHeader(state)) {
                    break;
                }
                if (mode != null && state.getBlock() instanceof BlockNanchangPSDGlassTop
                        && BlockNanchangPSDGlass.signModeAt(state) != mode) {
                    break;
                }
                out.add(pos);
                pos = pos.relative(dir);
            }
        }
        return out;
    }

    /**
     * 沿墙收集整条线上的吊板，<b>不按玻璃显示变体断开</b>（用户 20261122）。
     * <p>
     * {@link #line} 会把「混合 / 目的地 / 线路图 / 无信息」四种玻璃分开成四段 —— 那是给
     * 剪子用的（分离时不能跨变体）。但**刷子刷箭头档位**不一样：一条站台上这几种玻璃
     * 常常是交替排的（线路图 / 目的地 / 线路图…），按变体断开的话刷一次只改一段，
     * 用户看到的就是「只有相同种类的才一起动」。
     * <p>
     * 这里只认「是不是吊板」：门洞吊板、各种玻璃吊板、玻璃角落吊板全部串成一条。
     * 门洞吊板没有 {@code ARROW_DIRECTION} 属性，调用方自己跳过它，但它必须能把两侧连起来。
     */
    public static List<BlockPos> lineAcrossVariants(Level level, BlockPos start, BlockState startState) {
        List<BlockPos> out = new ArrayList<>();
        out.add(start);
        if (!isHeader(startState) || !startState.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            return out;
        }
        Direction facing = startState.getValue(BlockStateProperties.HORIZONTAL_FACING);
        Direction[] both = {facing.getClockWise(), facing.getCounterClockWise()};
        for (Direction dir : both) {
            BlockPos pos = start.relative(dir);
            while (out.size() < MAX_LENGTH) {
                BlockState state = level.getBlockState(pos);
                if (!isHeader(state)) {
                    break;
                }
                out.add(pos);
                pos = pos.relative(dir);
            }
        }
        return out;
    }

    /**
     * 整条线上当前的箭头档位（取线上第一块玻璃吊板的值）。
     * <p>
     * 门洞吊板（{@link BlockNanchangPSDDiaoban}）没有 {@code ARROW_DIRECTION} 属性 ——
     * 它的牌面是「当前站」名，不画方向牌。但用户刷门洞吊板时也应该能改整条玻璃段的方向
     * （用户 20261122：「刷和屏蔽玻璃连在一起的南昌屏蔽门不能改变方向」），
     * 所以需要从相邻玻璃吊板借一个「当前值」来 +1。
     *
     * @return 0~3 的档位；线上没有任何玻璃吊板时返回 -1（此时改档位没有可见效果）
     */
    public static int currentArrowDirection(Level level, BlockPos start, BlockState startState) {
        int atStart = arrowDirectionOf(startState);
        if (atStart >= 0) {
            return atStart;
        }
        if (!isHeader(startState) || !startState.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            return -1;
        }
        // 自己沿线走、找到就返回：不建中间 List（{@link #lineAcrossVariants} 会 new 一个
        // ArrayList 并把整条线的 BlockState 全读一遍，这里再读一遍就重复了）。
        Direction facing = startState.getValue(BlockStateProperties.HORIZONTAL_FACING);
        Direction[] both = {facing.getClockWise(), facing.getCounterClockWise()};
        int scanned = 1;
        for (Direction dir : both) {
            BlockPos pos = start.relative(dir);
            while (scanned < MAX_LENGTH) {
                BlockState state = level.getBlockState(pos);
                if (!isHeader(state)) {
                    break;
                }
                int value = arrowDirectionOf(state);
                if (value >= 0) {
                    return value;
                }
                scanned++;
                pos = pos.relative(dir);
            }
        }
        return -1;
    }

    /** 这块吊板的箭头档位；不是玻璃吊板（没有该属性）时返回 -1。 */
    private static int arrowDirectionOf(BlockState state) {
        return state.getBlock() instanceof BlockNanchangPSDGlassTop
                ? state.getValue(BlockNanchangPSDGlassTop.ARROW_DIRECTION) : -1;
    }

    /**
     * 把整条线一次性设成 attached（合并）/ 分离。
     * <p>
     * 合并时，下面已经没有门 / 玻璃墙的吊板会被跳过——它们合并回去会立刻被当成悬空件删掉。
     * 两个调用方都不关心改动块数，所以不维护多余的计数器。
     */
    public static void setAttached(Level level, BlockPos start, BlockState startState, boolean attached) {
        for (BlockPos pos : line(level, start, startState)) {
            BlockState state = level.getBlockState(pos);
            if (!isHeader(state) || isAttached(state) == attached) {
                continue;
            }
            if (attached && !hasSupport(level, pos, state)) {
                continue;
            }
            level.setBlock(pos, nextState(level, pos, state, attached), 3);
        }
    }

    /**
     * 整条线上的玻璃吊板一起切换方向牌箭头档位。
     * <p>
     * 方向牌只画在焊接段最左那格（{@code side=left}），所以刷子必须**整条线**一起改 ——
     * 只改被点的那一格时，刷 middle / right 会「刷了没反应」，用户会以为刷子坏了。
     * <p>
     * 用的是 {@link #lineAcrossVariants}：一条站台上「线路图 / 目的地 / 无信息 / 混合」四种玻璃
     * 常常交替排布，按变体断开会导致「只有同种类的吊板一起变」（用户 20261122 的 bug）。
     * 门洞吊板没有这个属性，跳过；但它能把两边的玻璃吊板串起来。
     */
    public static void setArrowDirection(Level level, BlockPos start, BlockState startState, int direction) {
        for (BlockPos pos : lineAcrossVariants(level, start, startState)) {
            BlockState state = level.getBlockState(pos);
            if (state.getBlock() instanceof BlockNanchangPSDGlassTop
                    && state.getValue(BlockNanchangPSDGlassTop.ARROW_DIRECTION) != direction) {
                level.setBlock(pos,
                        state.setValue(BlockNanchangPSDGlassTop.ARROW_DIRECTION, direction), 3);
            }
        }
    }

    /**
     * 这块玻璃吊板在「整排焊接段」里的序号和总数（{@code int[]{序号, 总数}}，序号 0 起）。
     * <p>
     * 转角（`END_LEFT` / `END_RIGHT`）**不参与牌子的绘制**：它不是一段直墙上的吊板，
     * 模型上有回廊斜面、UV 也和直板不一致。把它算进整排会同时改变切片数和段序号奇偶，
     * 原本该显示线路图的段会变成方向牌（看起来像「线路图消失」）。所以这里只数直板。
     * <p>
     * 另外只数**刷过（CONNECTED）**的邻居：没刷的玻璃是独立一格、自己不显示内容，
     * 不该把邻居的整排放宽（用户 20261119：旁边摆一块没刷的玻璃，文字就被拉开、一边被裁）。
     */
    public static int[] glassTopRun(BlockGetter level, BlockPos pos, BlockState state) {
        if (!isSignGlassTop(state) || !state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            return new int[]{0, 1};
        }
        long cacheKey = pos.asLong();
        int[] cached = RUN_CACHE.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        Direction facing = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
        Direction towardSmall = facing.getClockWise();
        Direction towardLarge = facing.getCounterClockWise();
        BlockNanchangPSDGlass.SignMode mode = BlockNanchangPSDGlass.signModeAt(state);
        int back = countRun(level, pos, facing, towardSmall, mode);
        int forward = countRun(level, pos, facing, towardLarge, mode);
        int total = back + 1 + forward;
        int[] result = new int[]{back, total};
        if (RUN_CACHE.size() + total >= CACHE_MAX) {
            RUN_CACHE.clear();
        }
        // 整段一次填满：同一段里每格的「序号 / 总数」都能从这次扫描直接推出来。
        // 只缓存被问到的那一格的话，每个 tick 清缓存后每格都要各自沿墙扫一遍
        // —— 一条站台就是 O(格数²)；填满后每段每 tick 只扫一次。
        // 前提是「被问的这一格自己就显示内容」（调用点都在显示分支里）；万一以后有别的
        // 调用点问一块不显示的玻璃，整段推出来的值不成立，退回只缓存自己。
        boolean selfDisplays = state.getValue(BlockNanchangPSDGlassTop.CONNECTED)
                && (state.getValue(BlockNanchangPSDGlassTop.SIGNED)
                || state.getValue(BlockNanchangPSDGlass.SIDE)
                != BlockNanchangPSDGlass.GlassSide.SINGLE);
        if (!selfDisplays) {
            RUN_CACHE.put(cacheKey, result);
            return result;
        }
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        cursor.set(pos).move(towardSmall, back);
        for (int i = 0; i < total; i++) {
            RUN_CACHE.put(cursor.asLong(), i == back ? result : new int[]{i, total});
            cursor.move(towardLarge);
        }
        return result;
    }

    /** 是不是「参与牌子绘制」的玻璃吊板：直板才算，转角不算。 */
    public static boolean isSignGlassTop(BlockState state) {
        return isSignGlassTop(state, BlockNanchangPSDGlass.signModeAt(state));
    }

    /**
     * 同上，但要求吊板的显示变体等于 {@code mode}：
     * 混合 / 目的地 / 线路图三种玻璃的吊板互不相连，各自单独成排
     * （整排切片、段序号都不会跨变体）。
     */
    public static boolean isSignGlassTop(BlockState state, BlockNanchangPSDGlass.SignMode mode) {
        if (!(state.getBlock() instanceof BlockNanchangPSDGlassTop)
                || !state.hasProperty(BlockNanchangPSDGlass.SIDE)) {
            return false;
        }
        if (BlockNanchangPSDGlass.signModeAt(state) != mode) {
            return false;
        }
        BlockNanchangPSDGlass.GlassSide side = state.getValue(BlockNanchangPSDGlass.SIDE);
        return side != BlockNanchangPSDGlass.GlassSide.END_LEFT
                && side != BlockNanchangPSDGlass.GlassSide.END_RIGHT;
    }

    private static int countRun(BlockGetter level, BlockPos start, Direction facing, Direction dir,
                                BlockNanchangPSDGlass.SignMode mode) {
        int n = 0;
        BlockPos pos = start.relative(dir);
        while (n < MAX_LENGTH) {
            BlockState state = level.getBlockState(pos);
            // 只数**已经吸附过**的同型号邻居（用户 20261119）：
            // 原来只比 SIGN_MODE / facing，没看 CONNECTED —— 旁边摆一块**没刷**的玻璃
            // 也会被算进整排，于是刷好的那两格按 1/3 切片，文字被拉开、一边露不出来。
            // 没刷的玻璃是独立一格（自己也不显示内容），不该影响邻居的整排宽度。
            if (!isSignGlassTop(state, mode)
                    || state.getValue(BlockStateProperties.HORIZONTAL_FACING) != facing
                    || !state.getValue(BlockNanchangPSDGlassTop.CONNECTED)) {
                break;
            }
            // 只数**真的会显示内容**的格子（和 RenderNanchangPSDGlassTop#showSign 同一条件）。
            // 粘性 SIGNED 保证「拆到只剩一块」仍显示；反过来，CONNECTED=true 但 side=single
            // 且没 SIGNED 的格子自己不画，不能再把邻居的整排撑宽（否则会空出一块）。
            if (!state.getValue(BlockNanchangPSDGlassTop.SIGNED)
                    && state.getValue(BlockNanchangPSDGlass.SIDE)
                    == BlockNanchangPSDGlass.GlassSide.SINGLE) {
                break;
            }
            n++;
            pos = pos.relative(dir);
        }
        return n;
    }

    /**
     * 这块玻璃吊板所在「玻璃段」的序号（0 起）：**从当前段往前数「前面有几段玻璃」**。
     * <p>
     * 南昌地铁的排法：门吊板 = 当前站；玻璃吊板 = 前往 / 线路图，
     * 沿站台一段一段 1、2、1、2 交替。段与段之间以玻璃边缘为界。
     * <p>
     * 旧实现先沿 {@code isHeader} 走到整条线尽头再从头数，只要中间有一格不是吊板，
     * 后面的玻璃段就全被当成第 0 段 → 全画方向牌，线路图整段消失。
     * 现在直接从当前段往前扫，遇到「从非玻璃进入玻璃」就 +1；空档连续 32 格才停，
     * 不再依赖吊板链是否连续。转角（`END_LEFT/RIGHT`）不算玻璃段。
     */
    public static int glassSegmentIndex(BlockGetter level, BlockPos pos, BlockState state) {
        if (!isSignGlassTop(state) || !state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            return 0;
        }
        long cacheKey = pos.asLong();
        int cached = SEGMENT_CACHE.getOrDefault(cacheKey, -1);
        if (cached >= 0) {
            return cached;
        }
        Direction facing = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
        Direction back = facing.getCounterClockWise().getOpposite();
        BlockNanchangPSDGlass.SignMode mode = BlockNanchangPSDGlass.signModeAt(state);

        // 先回到当前这一段的起点（段 = 同变体的连续玻璃吊板）
        BlockPos start = pos;
        for (int i = 0; i < MAX_LENGTH; i++) {
            BlockPos prev = start.relative(back);
            if (!isSignGlassTop(level.getBlockState(prev), mode)) {
                break;
            }
            start = prev;
        }

        // 从起点再往前数「之前有几段玻璃」
        int index = 0;
        boolean inGlass = true;
        int empty = 0;
        BlockPos p = start.relative(back);
        for (int i = 0; i < MAX_LENGTH; i++) {
            boolean glass = isSignGlassTop(level.getBlockState(p), mode);
            if (glass) {
                if (!inGlass) {
                    index++;
                    inGlass = true;
                }
                empty = 0;
            } else {
                inGlass = false;
                if (++empty >= 32) {
                    break;
                }
            }
            p = p.relative(back);
        }
        if (SEGMENT_CACHE.size() >= CACHE_MAX) {
            SEGMENT_CACHE.clear();
        }
        SEGMENT_CACHE.put(cacheKey, index);
        // 同一段里所有格的段号都相同：从段首往后一次填满。
        // 只缓存被问到的那一格的话，每个 tick 清缓存后每格都要各自回溯到段首、再数一遍
        // 前面有几段（一条站台就是 O(格数²)）；填满后每段每 tick 只走一次。
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        cursor.set(start);
        Direction forward = back.getOpposite();
        for (int i = 0; i < MAX_LENGTH && SEGMENT_CACHE.size() < CACHE_MAX; i++) {
            SEGMENT_CACHE.put(cursor.asLong(), index);
            cursor.move(forward);
            if (!isSignGlassTop(level.getBlockState(cursor), mode)) {
                break;
            }
        }
        return index;
    }

    private static BlockState nextState(Level level, BlockPos pos, BlockState state, boolean attached) {
        if (state.getBlock() instanceof BlockNanchangPSDDiaoban) {
            return state.setValue(BlockNanchangPSDDiaoban.ATTACHED, attached);
        }
        BlockState next = state.setValue(BlockNanchangPSDGlassTop.ATTACHED, attached);
        if (attached) {
            // 玻璃吊板合并回去时，形态和显示变体重新抄下面那格墙的
            BlockState below = level.getBlockState(pos.below());
            if (below.getBlock() instanceof BlockNanchangPSDGlass) {
                next = next.setValue(BlockNanchangPSDGlass.SIDE,
                                below.getValue(BlockNanchangPSDGlass.SIDE))
                        .setValue(BlockNanchangPSDGlass.SIGN_MODE,
                                below.getValue(BlockNanchangPSDGlass.SIGN_MODE));
            }
        }
        return next;
    }
}

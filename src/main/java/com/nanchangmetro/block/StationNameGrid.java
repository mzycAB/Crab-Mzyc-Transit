package com.nanchangmetro.block;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;

/**
 * 「站名（墙上）」吸附矩形的计算 —— 渲染器和石斧 UI <b>共用同一套规则</b>。
 * <p>
 * 吸附出来的是 {@code columns × rows} 的一整块牌子：
 * <ul>
 *   <li>左右：沿朝向轴数同款方块（和 MTR 一样只比方块本身，所以白 A / 灰 A / 黑 A / 白 B… 互不相连）；</li>
 *   <li>上下：只并「和这排完全一样」的行 —— 同款、同朝向、列数相同、左右端点对齐。
 *       差一格就不并，牌子永远是整齐矩形，锯齿边不会把贴图切歪。</li>
 * </ul>
 * 整块牌子共用一份设定，所以两边都必须问同一个「锚点」：
 * {@link #anchor} = 左下角那一格，渲染器读颜色 / 缩放、石斧 UI 打开时读初值都用它。
 * （以前 UI 读的是「点中的那一格」，和渲染器读的格子不同，才会出现「同一块牌子像在分开调」。）
 */
public final class StationNameGrid {

    private StationNameGrid() {
    }

    /** 沿朝向轴数同款方块（含自己）。和 MTR 一样只比方块实例，不比朝向。 */
    public static int length(BlockGetter level, BlockPos pos, Block self, Direction facing, boolean clockwise) {
        Direction direction = clockwise ? facing.getClockWise() : facing.getCounterClockWise();
        int count = 1;
        while (true) {
            BlockState state = level.getBlockState(pos.relative(direction, count));
            if (state.getBlock() != self) {
                return count;
            }
            count++;
        }
    }

    /** 当前这一排的逆时针端点（整块牌子的左列）。 */
    public static BlockPos rowAnchor(BlockGetter level, BlockPos pos, Block self, Direction facing) {
        return pos.relative(facing.getCounterClockWise(), length(level, pos, self, facing, false) - 1);
    }

    /** 当前这一排的列数。 */
    public static int columns(BlockGetter level, BlockPos pos, Block self, Direction facing) {
        return length(level, pos, self, facing, false) + length(level, pos, self, facing, true) - 1;
    }

    /**
     * 从 {@code pos} 往 {@code step} 方向（+1 上 / -1 下）还能并进来几行。
     *
     * @param rowAnchor 当前这排的左列
     */
    public static int rows(BlockGetter level, BlockPos pos, Block self, Direction facing,
                           BlockPos rowAnchor, int columns, int step) {
        int rows = 0;
        for (int dy = step; ; dy += step) {
            BlockPos base = pos.offset(0, dy, 0);
            BlockState rowState = level.getBlockState(base);
            if (rowState.getBlock() != self) {
                break;
            }
            // 朝向必须一样：同一格上下可能贴的是反面的牌子，那种并进来切片会错面
            if (!rowState.hasProperty(HorizontalDirectionalBlock.FACING)
                    || rowState.getValue(HorizontalDirectionalBlock.FACING) != facing) {
                break;
            }
            int lengthCounterClockwise = length(level, base, self, facing, false);
            if (lengthCounterClockwise + length(level, base, self, facing, true) - 1 != columns) {
                break;
            }
            if (!base.relative(facing.getCounterClockWise(), lengthCounterClockwise - 1)
                    .equals(rowAnchor.offset(0, dy, 0))) {
                break;
            }
            rows++;
        }
        return rows;
    }

    /** 整块牌子的左下角：整块牌子共用这一格的设定。 */
    public static BlockPos anchor(BlockGetter level, BlockPos pos, Block self, Direction facing) {
        BlockPos rowAnchor = rowAnchor(level, pos, self, facing);
        int rowsBelow = rows(level, pos, self, facing, rowAnchor, columns(level, pos, self, facing), -1);
        return rowAnchor.offset(0, -rowsBelow, 0);
    }

    /** 整块牌子里的所有格子（石斧 UI 一次性写设定用）。 */
    public static List<BlockPos> cells(BlockGetter level, BlockPos pos, Block self, Direction facing) {
        BlockPos rowAnchor = rowAnchor(level, pos, self, facing);
        int columns = columns(level, pos, self, facing);
        int rowsBelow = rows(level, pos, self, facing, rowAnchor, columns, -1);
        int rowsAbove = rows(level, pos, self, facing, rowAnchor, columns, 1);
        Direction clockwise = facing.getClockWise();

        List<BlockPos> cells = new ArrayList<>();
        for (int row = -rowsBelow; row <= rowsAbove; row++) {
            BlockPos base = rowAnchor.offset(0, row, 0);
            for (int column = 0; column < columns; column++) {
                cells.add(base.relative(clockwise, column));
            }
        }
        return cells;
    }

    // ------------------------------------------------------------ 渲染热路径缓存

    /**
     * 一块牌子的矩形信息（每 tick 每个方块位置算一次，之后每帧直接读字段）。
     * <p>
     * 用对象而不是 {@code int[]}：{@code rowAnchor / gridAnchor} 也一起缓存下来 ——
     * 否则 BER 每帧每格都要 {@code pos.relative(...)} 分配两个 BlockPos。
     */
    public static final class Grid {
        /** 左边数到几格（当前格在整排里排第 {@code lengthCounterClockwise - 1} 列）。 */
        public final int lengthCounterClockwise;
        public final int columns;
        public final int rowsBelow;
        public final int rowsAbove;
        /** 这一排的左列。 */
        public final BlockPos rowAnchor;
        /** 整块牌子的左下角（整块牌子的设定都读这一格）。 */
        public final BlockPos gridAnchor;

        Grid(int lengthCounterClockwise, int columns, int rowsBelow, int rowsAbove,
             BlockPos rowAnchor, BlockPos gridAnchor) {
            this.lengthCounterClockwise = lengthCounterClockwise;
            this.columns = columns;
            this.rowsBelow = rowsBelow;
            this.rowsAbove = rowsAbove;
            this.rowAnchor = rowAnchor;
            this.gridAnchor = gridAnchor;
        }

        public int rows() {
            return rowsBelow + rowsAbove + 1;
        }

        /** 从顶上数第几行（0 起，V 方向的起点）。 */
        public int rowFromTop() {
            return rowsAbove;
        }
    }

    /**
     * 整块矩形缓存（键 = 方块位置）。
     * <p>
     * BER 每帧每格都要问一次「我在哪一列 / 哪一行 / 整块多大」，而每个答案都要沿墙扫描 ——
     * 一整条墙就是 O(格数²) 次方块查询。和 {@link PsdLine} 一样按客户端 tick 缓存：
     * 每 tick 清一次，拆放方块最迟 1 个 tick（50ms）后生效。
     * 用 fastutil 的原始 long 键表，查表不产生任何装箱对象。
     */
    private static final Long2ObjectOpenHashMap<Grid> GRIDS = new Long2ObjectOpenHashMap<>();
    private static final int GRID_CACHE_MAX = 4096;

    /** 客户端每个 tick 调一次（见 {@code PsdLineColorUpdater}）。 */
    public static void clearRenderCache() {
        GRIDS.clear();
    }

    /** 当前格的矩形信息；同一格复用同一个 {@link Grid} 对象，取用方只读。 */
    public static Grid grid(BlockGetter level, BlockPos pos, Block self, Direction facing) {
        long key = pos.asLong();
        Grid cached = GRIDS.get(key);
        if (cached != null) {
            return cached;
        }
        int lengthCounterClockwise = length(level, pos, self, facing, false);
        int lengthClockwise = length(level, pos, self, facing, true);
        int columns = lengthCounterClockwise + lengthClockwise - 1;
        BlockPos rowAnchor = pos.relative(facing.getCounterClockWise(), lengthCounterClockwise - 1);
        int rowsBelow = rows(level, pos, self, facing, rowAnchor, columns, -1);
        int rowsAbove = rows(level, pos, self, facing, rowAnchor, columns, 1);
        Grid info = new Grid(lengthCounterClockwise, columns, rowsBelow, rowsAbove,
                rowAnchor, rowAnchor.offset(0, -rowsBelow, 0));
        if (GRIDS.size() >= GRID_CACHE_MAX) {
            GRIDS.clear();
        }
        GRIDS.put(key, info);
        return info;
    }
}

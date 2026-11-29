package com.nanchangmetro.block;

import com.nanchangmetro.ModRegistry;
import mtr.block.BlockPlatform;
import mtr.block.IBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * 南昌地铁「站台方块（南昌）」：MTR 原版 {@code mtr:platform} / {@code mtr:platform_indented} 的复制品。
 * <p>
 * 直接继承 {@link BlockPlatform}，MTR 原版站台的特性都随继承保留：
 * <ul>
 *   <li><b>朝向</b>：{@code facing} 属性 + 放置时取玩家水平朝向（基类 {@code getStateForPlacement}）。</li>
 *   <li><b>门类型属性</b>：基类 {@code updateShape} 读上方方块，是 PSD 门 / 玻璃 / 尾端玻璃
 *       就把 {@code door_type} 切成 {@code psd}；是 APG 那一族就切 {@code apg}；都没有就是
 *       {@code none}。属性本身仍由基类维护（MTR 的列车判定等要用），但<b>外观不再跟着变</b>：
 *       blockstate 里 {@code door_type=none/psd/apg} 都指向南昌站台模型（用户 20261126
 *       「放下去一直都是南昌贴图」），不会再退回香港花纹。</li>
 *   <li><b>碰撞箱</b>：普通版是整格；{@code indented}（内凹）版是「13~16 的薄板 + 6~16 的实心台阶」，
 *       与模型完全对齐。</li>
 *   <li><b>列车判定</b>：MTR 的 {@code Train} / {@code RenderTrains} 用
 *       {@code instanceof BlockPlatform} 识别站台（屏蔽门禁放高亮、列车开门位置），子类同样命中。</li>
 * </ul>
 * <p>
 * <b>站台箭头与 MTR 的差别（用户 20261122）</b>：MTR 的门洞只有 1 格宽，它的箭头画在门洞
 * <b>两侧</b>的站台上（{@code side=1/4}），所以一个门洞会点亮 3 格站台；南昌屏蔽门是 <b>2 格宽</b>，
 * 箭头要画在门洞<b>正下方</b>那 2 格（{@code side=2/3}），两侧不能再有箭头。
 * 基类把这段逻辑写死在 private 的 {@code getActualState} 里、{@code EnumDoorType} 也是 private，
 * 子类没法只改一半，所以这里先让基类照原样算完，再把属于「门洞两侧」的 {@code side=1/4} 清成 0。
 * {@code side=1/4} 的定义就是「自己上方不是门、只有左/右上方是门」，清掉它不会影响
 * 「门正下方那 2 格」（那两个一定是 2/3），也不会影响 {@code door_type} 与 {@code facing}。
 * <p>
 * 方块属性照抄 MTR：{@code requiresCorrectToolForDrops().strength(2.0F)}，
 * 内凹版额外 {@code noOcclusion()}（它的模型不是整格，需要让相邻面正常渲染）。
 */
public class BlockNcmPlatform extends BlockPlatform {

    /**
     * 内凹版的 4 个朝向碰撞箱，按 {@link Direction#get2DDataValue()} 索引（SOUTH/WEST/NORTH/EAST）。
     * <p>
     * 基类 {@code getShape} 每次调用都现算 {@code Shapes.or(getVoxelShapeByDirection(...), box(...))}，
     * 而它在热路径上：射线追踪（玩家每帧多次）、实体碰撞（每实体每 tick 都经
     * {@code BlockBehaviour#getCollisionShape} → {@code BlockState#getShape} → 这里）都会来问一次。
     * 形状只跟 {@code facing} 有关、站台又常常成排铺几十格，所以一次性算好 4 个、之后直接查表。
     * 几何与基类逐项相同（内凹台阶 0~13 高、进深 6~16，加 13~16 的顶板），只是不再重复分配。
     */
    private static final VoxelShape[] INDENTED_SHAPES = new VoxelShape[4];

    static {
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            INDENTED_SHAPES[facing.get2DDataValue()] = Shapes.or(
                    IBlock.getVoxelShapeByDirection(0.0D, 0.0D, 6.0D, 16.0D, 13.0D, 16.0D, facing),
                    Shapes.box(0.0D, 13.0D / 16.0D, 0.0D, 1.0D, 1.0D, 1.0D));
        }
    }

    /** 与构造参数同一个值：基类把它存成 private，子类要判断形状得自己留一份。 */
    private final boolean indented;

    public BlockNcmPlatform(BlockBehaviour.Properties properties, boolean indented) {
        super(properties, indented);
        this.indented = indented;
    }

    /** 内凹版直接返回预计算的形状；普通版（整格）仍走基类。 */
    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (!indented) {
            return super.getShape(state, level, pos, context);
        }
        return INDENTED_SHAPES[state.getValue(FACING).get2DDataValue()];
    }

    /**
     * 清掉「门洞两侧」的箭头（{@code side=1/4}），只保留门正下方那几格的箭头（{@code side=2/3}）。
     * <p>
     * 基类的 side 语义：
     * <pre>
     *   2 = 自己上方是门 且 右上方也是门   → 2 格宽门洞的左半格
     *   3 = 自己上方是门 且 左上方也是门   → 2 格宽门洞的右半格
     *   1 = 自己上方不是门，右上方是门     → MTR 1 格宽门洞的右侧站台（南昌不要）
     *   4 = 自己上方不是门，左上方是门     → MTR 1 格宽门洞的左侧站台（南昌不要）
     * </pre>
     */
    @Override
    public BlockState updateShape(BlockState state, Direction direction, BlockState neighborState,
                                  LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        BlockState updated = super.updateShape(state, direction, neighborState, level, pos, neighborPos);
        int side = updated.getValue(SIDE);
        return side == 1 || side == 4 ? updated.setValue(SIDE, 0) : updated;
    }

    /**
     * 同 {@link BlockNcmStationNameWall}：Forge 的 {@code BlockItem} 不会自己登记
     * {@code Item.BY_BLOCK}，中键选取 / 掉落物显示都要靠 {@code Block.asItem()}，
     * 这里直接查注册时记下的那张表。
     */
    @Override
    public Item asItem() {
        return ModRegistry.platformItem(this);
    }
}

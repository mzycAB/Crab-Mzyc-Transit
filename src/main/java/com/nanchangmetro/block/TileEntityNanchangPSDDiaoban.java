package com.nanchangmetro.block;

import com.nanchangmetro.ModRegistry;
import mtr.block.IBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;

/**
 * 吊板的方块实体。吊板本体交给区块渲染器，指示灯和当前站名牌交给
 * {@code RenderNanchangPSDDiaoban} 这个 BER；这里只是 BER 的挂载点，
 * 顺带把两个「每帧都要问一次、但结果几乎不变」的查询结果缓存下来。
 */
public class TileEntityNanchangPSDDiaoban extends BlockEntity {

    /** 对侧吊板存在性的缓存有效期（ms）。BER 每帧都问一次，别让它每帧去查方块。 */
    private static final long PARTNER_CACHE_MS = 200L;
    /** 正下方门方块实体的缓存有效期（ms）。灯的 BER 每帧都要从门读开度，但门本身不会变。 */
    private static final long DOOR_CACHE_MS = 200L;

    private boolean partnerKnown;
    private long partnerTime;
    private boolean partnerValue;

    private boolean doorKnown;
    private long doorTime;
    private BlockEntity doorEntity;

    /**
     * 渲染包围盒只算一次：{@code getRenderBoundingBox()} 每帧、每块吊板都会被视锥剔除调用，
     * 原来每次 new 一个 AABB。方块实体位置不会变，构造时算好即可。
     * <p>
     * 牌子拆成左右两半、各由自己那块吊板画之后，整块 BER（灯 + 色带 + 半条牌子）都落在
     * 这一格内：配对时左半 x=0.09~1.0、右半 x=0~0.91，单块时 x=0.07~0.93，旋转 90°/180°
     * 后也不会出格。所以只留 0.1 格余量抵消浮点误差即可；原来 inflate(2,1,2) 的体积是现在的
     * 40 多倍，会让大量本已出屏的吊板通过视锥测试、白跑 BER。
     */
    private final AABB renderBox;

    public TileEntityNanchangPSDDiaoban(BlockPos pos, BlockState state) {
        super(ModRegistry.PSD_DIAOBAN_BE.get(), pos, state);
        this.renderBox = new AABB(pos).inflate(0.1D, 0.1D, 0.1D);
    }

    @Override
    public AABB getRenderBoundingBox() {
        return renderBox;
    }

    /**
     * 对侧那块吊板还在不在（站名牌要横跨两块，只有一块时得居中、缩窄）。
     * <p>
     * 结果缓存 {@value #PARTNER_CACHE_MS} ms：这个方法在渲染器里**每帧、每块吊板**都要问一次，
     * 原来每次都 {@code worldPosition.relative(...)}（新建一个 BlockPos）+ 查一次方块状态。
     */
    public boolean hasPartnerDiaoban() {
        if (level == null) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (partnerKnown && now - partnerTime < PARTNER_CACHE_MS) {
            return partnerValue;
        }
        BlockState state = getBlockState();
        BlockPos partnerPos = worldPosition.relative(IBlock.getSideDirection(state));
        partnerValue = level.getBlockState(partnerPos).is(state.getBlock());
        partnerKnown = true;
        partnerTime = now;
        return partnerValue;
    }

    /**
     * 正下方那扇门的方块实体（可能为 {@code null}）。灯的 BER 每帧都要用它取开度，
     * 原来每帧要 {@code pos.below(1..2)} 新建两个 BlockPos、查两次方块状态、
     * 再查一次方块实体。这里按 {@value #DOOR_CACHE_MS} ms 缓存引用。
     * <p>
     * 缓存的是**引用**不是开度：门扇 BER 每帧把实时开度写到
     * {@link TileEntityNanchangPSDDoor#lastRenderedOpen()}，吊板读那个值，
     * 不再重复调用会推进动画的 {@code getOpen}。
     */
    @Nullable
    public BlockEntity getDoorBlockEntity() {
        if (level == null) {
            return null;
        }
        long now = System.currentTimeMillis();
        if (doorKnown && now - doorTime < DOOR_CACHE_MS) {
            return doorEntity;
        }
        BlockEntity found = null;
        for (int down = 1; down <= 2; down++) {
            BlockPos doorPos = worldPosition.below(down);
            if (BlockNanchangPSDDiaoban.isDoor(level.getBlockState(doorPos))) {
                found = level.getBlockEntity(doorPos);
                break;
            }
        }
        doorEntity = found;
        doorKnown = true;
        doorTime = now;
        return found;
    }
}

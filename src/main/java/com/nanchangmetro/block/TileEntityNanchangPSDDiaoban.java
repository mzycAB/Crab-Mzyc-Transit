package com.nanchangmetro.block;

import com.nanchangmetro.ModRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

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
     * 渲染包围盒说明（20261129 Fabric 化）：Fabric 1.20.4 的 {@code BlockEntity} 没有
     * {@code getRenderBoundingBox()} 这个视锥剔除钩子，包围盒剔除改由 BER 的
     * {@code getViewDistance()}（RenderNanchangPSDDiaoban 里按 128 格给）负责，
     * 这里不再构造每帧要用的 AABB。原来只留 0.1 格余量的理由仍成立：
     * 牌子拆成左右两半、各由自己那块吊板画之后，整块 BER（灯 + 色带 + 半条牌子）
     * 都落在这一格内，旋转 90°/180° 后也不会出格。
     */

    public TileEntityNanchangPSDDiaoban(BlockPos pos, BlockState state) {
        super(ModRegistry.PSD_DIAOBAN_BE.get(), pos, state);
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
        BlockPos partnerPos = worldPosition.relative(com.nanchangmetro.compat.Mtr.sideDirection(state));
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

package com.nanchangmetro.block;

import com.nanchangmetro.ModRegistry;
import mtr.block.BlockPSDDoor;
import mtr.block.IBlock;
import mtr.mappings.BlockEntityMapper;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;

import javax.annotation.Nullable;

/**
 * A platform screen door leaf that reuses MTR's door block logic (shapes, placement pairing,
 * locking, scheduled ticking) but is rendered with the Nanchang Metro model.
 * <p>
 * It extends {@link BlockPSDDoor} rather than {@link mtr.block.BlockPSDAPGDoorBase} on purpose:
 * MTR's {@code BlockPlatform.getActualState()} decides whether the platform block below should
 * use the PSD texture with {@code block instanceof BlockPSDDoor}, a check against the concrete
 * class. Extending the base class alone leaves the platform on its plain {@code NONE} variant.
 * {@link BlockPSDDoor} itself extends {@code BlockPSDAPGDoorBase}, so MTR's train logic
 * ({@code TrainServer.openDoors}, also an {@code instanceof BlockPSDAPGDoorBase} test) still
 * drives the doors.
 * <p>
 * The geometry itself is not drawn by the chunk renderer ({@link RenderShape#ENTITYBLOCK_ANIMATED});
 * it is drawn by {@code RenderNanchangPSDDoor} so that the leaves can slide open.
 */
public class BlockNanchangPSDDoor extends BlockPSDDoor {

    public BlockNanchangPSDDoor() {
        // The style only selects MTR's own textures and item, both of which are overridden below.
        super(0);
    }

    @Override
    public BlockEntityMapper createBlockEntity(BlockPos pos, BlockState state) {
        return new TileEntityNanchangPSDDoor(pos, state);
    }

    /**
     * MTR ships this as a default method under its SRG name, which does not satisfy the vanilla
     * {@code EntityBlock} contract in a Mojang-mapped development workspace, so it is spelled out
     * here. It compiles down to the same method as MTR's default in production.
     */
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TileEntityNanchangPSDDoor(pos, state);
    }

    @Override
    public BlockEntityType<? extends BlockEntityMapper> getType() {
        return ModRegistry.PSD_DOOR_BE.get();
    }

    @Override
    public Item asItem() {
        return ModRegistry.PSD_DOOR_ITEM.get();
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.ENTITYBLOCK_ANIMATED;
    }

    /**
     * 创造模式不掉落 —— 拦在**掉落表**这一层。
     * <p>
     * 原版创造模式拆方块本来就不走 {@code playerDestroy}，但门的移除途径不止一条
     * （吊板连带拆除、MTR 收回、{@code dropResources} 被别处调用……），
     * 只有 {@link #getDrops} 是所有掉落表路径的唯一出口，在这里判创造模式最稳。
     */
    @Override
    public java.util.List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        if (params.getOptionalParameter(LootContextParams.THIS_ENTITY) instanceof Player player
                && player.isCreative()) {
            return java.util.List.of();
        }
        return super.getDrops(state, params);
    }

    /**
     * 掉落完全由代码控制（掉落表里已经是空池子），规则很简单：
     * <ul>
     *   <li>**创造模式一律不掉**；</li>
     *   <li>生存模式只从下半格掉 1 个门物品（整对门 + 吊板算一份）。</li>
     * </ul>
     * 之前靠掉落表 + 创造模式判断，但门的移除途径太多（吊板连带拆、MTR 收回……），
     * 只有把掉落收进这一处才不会漏。
     */
    @Override
    public void playerDestroy(Level level, Player player, BlockPos pos, BlockState state,
                              @Nullable BlockEntity blockEntity, ItemStack tool) {
        super.playerDestroy(level, player, pos, state, blockEntity, tool);
        if (player != null && !player.isCreative()
                && state.getValue(IBlock.HALF) == DoubleBlockHalf.LOWER) {
            Block.popResource(level, pos, new ItemStack(ModRegistry.PSD_DOOR_ITEM.get()));
        }
    }
}

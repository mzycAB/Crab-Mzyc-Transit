package com.nanchangmetro.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.nanchangmetro.block.TileEntityNanchangPSDDoor;
import mtr.block.IBlock;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/**
 * Draws the Nanchang Metro door leaf.
 * <p>
 * The geometry is baked by the vanilla model loader from the blockstate (one model per
 * side / half / facing combination, see {@code blockstates/ncm_psd_door.json}), which keeps
 * the Blockbench UVs, per-face rotations and element rotations exactly as authored.
 * <p>
 * 这里只做一件事：按 MTR 门方块实体的 {@code getOpen()} 平移画门叶。
 * 模型是**完整原样导入**的（门槛/台阶/斜板都跟门叶一起，18 个元素一个不动）。
 */
public class RenderNanchangPSDDoor implements BlockEntityRenderer<TileEntityNanchangPSDDoor> {

    /** How far a leaf travels, in blocks, when fully open. One block matches MTR's own doors. */
    private static final double SLIDE_DISTANCE = 1.0D;

    /** 渲染热路径上的常量：{@code Direction.values()} 每次调用都会克隆数组，随机源也不用每帧新建。 */
    private static final Direction[] DIRECTIONS = Direction.values();
    private static final RandomSource RANDOM = RandomSource.create();
    /**
     * 每个 blockstate 的烘焙四元组只取一次。
     * <p>
     * 门扇一扇 18~22 个元素，一个门洞 4 个方块实体、每帧各走一遍
     * {@code getQuads}（BakedModel 侧要做方向过滤 + 列表拼接），门一多这部分 CPU
     * 开销就很可观，滑动时表现为掉帧/顿挫。模型是烘焙好不动的，直接按状态缓存。
     */
    private static final java.util.Map<BlockState, java.util.List<BakedQuad>> QUADS = new java.util.HashMap<>();

    public RenderNanchangPSDDoor(BlockEntityRendererProvider.Context context) {
    }

    @Override
    public void render(TileEntityNanchangPSDDoor tileEntity, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        BlockState state = tileEntity.getBlockState();

        Direction facing = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
        boolean isLeft = state.getValue(IBlock.SIDE) == IBlock.EnumSide.LEFT;
        // 开度由 PsdLineColorUpdater 在每帧渲染前统一推进一次（见
        // TileEntityNanchangPSDDoor#advanceAll），这里只读缓存。
        // 绝不能在这里调 getOpen(...)：它是有副作用的状态推进方法，一旦「调不调」取决于
        // 本方块实体有没有被视锥剔除，视野内外的门、同一扇门的上下半扇速度就会分叉
        // （用户 20261115：「视野外和视野内的屏蔽门关门速度不一致」）。
        float open = tileEntity.lastRenderedOpen();

        // The model's local +X axis points along facing.getClockWise() once the blockstate
        // rotation has been baked in. The LEFT leaf sits on the counter-clockwise side of the
        // RIGHT leaf, so each leaf slides away from the opening: LEFT towards -X, RIGHT towards +X.
        Direction slide = facing.getClockWise();
        double offset = open * SLIDE_DISTANCE * (isLeft ? -1.0D : 1.0D);

        VertexConsumer consumer = bufferSource.getBuffer(RenderType.cutout());

        poseStack.pushPose();
        poseStack.translate(slide.getStepX() * offset, 0.0D, slide.getStepZ() * offset);
        draw(consumer, poseStack.last(), state, packedLight, packedOverlay, RANDOM);
        poseStack.popPose();
    }

    private static void draw(VertexConsumer consumer, PoseStack.Pose pose, BlockState state,
                             int packedLight, int packedOverlay, RandomSource random) {
        java.util.List<BakedQuad> quads = QUADS.get(state);
        if (quads == null) {
            // 只有第一次遇到这个状态才查模型并烘四元组；之后每帧直接复用，
            // 不再走 BlockRenderDispatcher.getBlockModel 的查表。
            BakedModel model = Minecraft.getInstance().getBlockRenderer().getBlockModel(state);
            if (model == null) {
                return;
            }
            random.setSeed(42L);
            quads = new java.util.ArrayList<>();
            for (Direction direction : DIRECTIONS) {
                quads.addAll(model.getQuads(state, direction, random));
            }
            quads.addAll(model.getQuads(state, null, random));
            QUADS.put(state, quads);
        }
        for (int i = 0, size = quads.size(); i < size; i++) {
            consumer.putBulkData(pose, quads.get(i), 1.0F, 1.0F, 1.0F, packedLight, packedOverlay);
        }
    }

    /**
     * 资源/模型重载后清掉四元组缓存。
     * <p>
     * 缓存里存的是**旧模型烘焙出来的 BakedQuad**，它们指向旧的贴图图集；重载后图集换了，
     * 继续用旧 quad 就会采到错位的贴图，所以必须作废重取。
     */
    public static void invalidateModels() {
        QUADS.clear();
    }

    /**
     * 128 格足够；<b>别覆写 {@code shouldRenderOffScreen()}</b>：
     * 返回 true 会把这些方块实体塞进 {@code globalBlockEntities}，绕开视锥剔除、
     * 每帧无条件渲染（原先就是这样，把 {@link TileEntityNanchangPSDDoor#getRenderBoundingBox()}
     * 收紧包围盒的优化全废掉了）。
     */
    @Override
    public int getViewDistance() {
        // 从 256 收到 128：门扇是每帧重新拼顶点的 BER，256 格意味着整站几十个门洞
        // （每个 4 个方块实体）全在渲染，滑动时最容易掉帧。128 和吊板/玻璃吊板一致，
        // 在站台上看不会有任何 popping（屏蔽门本身远看只有几像素）。
        return 128;
    }
}

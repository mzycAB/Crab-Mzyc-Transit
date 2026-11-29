package com.nanchangmetro.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.nanchangmetro.block.BlockNcmDriverDoor;
import com.nanchangmetro.block.TileEntityNcmDriverDoor;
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
 * 司机门门扇渲染器。
 * <p>
 * 门扇模型按 facing 烘焙（blockstate 里不加 y 旋转），所以这里自己做两步变换：
 * <ol>
 *   <li>绕方块中心把整扇门转到 facing 对应方向（和 {@code BlockNanchangPSDGlass#rotate}
 *       的形状映射完全同一套：北 0° / 东 -90° / 南 180° / 西 90°）；</li>
 *   <li>绕模型里的铰链竖轴（左铰 x=15.6、右铰 x=0.4，z=12.4）旋转开度角。</li>
 * </ol>
 * 角度和预烘焙的「开」模型逐点核对过：左铰 -90°、右铰 +90° 时，门扇自由端正好落在
 * {@code 司机门(*开)} 模型的坐标上。
 */
public class RenderNcmDriverDoor implements BlockEntityRenderer<TileEntityNcmDriverDoor> {

    private static final Direction[] DIRECTIONS = Direction.values();
    private static final RandomSource RANDOM = RandomSource.create();

    /** 每个 blockstate 的烘焙四元组只取一次（模型重载时整体作废）。 */
    private static final java.util.Map<BlockState, java.util.List<BakedQuad>> QUADS = new java.util.HashMap<>();

    /**
     * facing 四向的 y 旋转四元数预建好（BER 是每帧 × 每扇门的热路径，
     * {@code Axis.YP.rotationDegrees()} 每次调用都会 new 一个 Quaternionf）。
     * 数组按 {@link Direction#ordinal()} 索引，而 Direction 是 6 个值
     * （DOWN=0, UP=1, NORTH=2, SOUTH=3, WEST=4, EAST=5），所以长度必须取 6，
     * 只声明 4 会让 WEST/EAST 越界。
     */
    private static final org.joml.Quaternionf[] FACING_ROTATIONS =
            new org.joml.Quaternionf[DIRECTIONS.length];
    /** 铰链开度角是连续插值没法预建：复用同一个可变四元数，rotationY 原地设置不分配。 */
    private static final org.joml.Quaternionf HINGE_ROTATION = new org.joml.Quaternionf();

    static {
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            FACING_ROTATIONS[facing.ordinal()] =
                    Axis.YP.rotationDegrees(facingAngle(facing));
        }
    }

    /**
     * 取模型用的「未旋转变体」缓存：draw() 里要的 state 是
     * OPEN=false + ANIMATING=true（和 open/animating 无关，只由 facing/half/hinge 决定）。
     * BlockState 实例在原版按属性组合唯一（intern），identity 键安全；省掉每帧的两次
     * {@code setValue}（每次都新建一个属性映射）。
     */
    private static final java.util.Map<BlockState, BlockState> MODEL_STATES =
            new java.util.IdentityHashMap<>();

    public RenderNcmDriverDoor(BlockEntityRendererProvider.Context context) {
    }

    @Override
    public void render(TileEntityNcmDriverDoor tileEntity, float partialTick, PoseStack poseStack,
                       MultiBufferSource bufferSource, int packedLight, int packedOverlay) {
        BlockState state = tileEntity.getBlockState();
        Direction facing = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
        boolean left = state.getValue(BlockNcmDriverDoor.HINGE) == BlockNcmDriverDoor.Hinge.LEFT;
        // 两个静态状态（全关 / 全开）都由区块渲染器画烘焙模型（关模型 / 开门模型，同一套平滑光照），
        // 这里只在开关动画期间按开度逐帧旋转。
        if (!state.getValue(BlockNcmDriverDoor.ANIMATING)) {
            return;
        }
        float open = tileEntity.progress();

        VertexConsumer consumer = bufferSource.getBuffer(RenderType.cutout());

        poseStack.pushPose();
        // 1) 整扇门转到 facing：绕方块中心旋转。朝北（角度 0）时整段跳过，省 3 次矩阵运算。
        //    四元数预建（见 FACING_ROTATIONS），不每帧 new。
        if (facing != Direction.NORTH) {
            poseStack.translate(0.5D, 0.0D, 0.5D);
            poseStack.mulPose(FACING_ROTATIONS[facing.ordinal()]);
            poseStack.translate(-0.5D, 0.0D, -0.5D);
        }

        // 2) 绕铰链竖轴开门。上 / 下两半格各自以自己的方块原点为基准，但铰链 x/z 相同，
        //    旋转轴在同一条竖线上，接缝不会错开。全关（open=0）时不加任何旋转。
        if (open != 0.0F) {
            double pivotX = left ? BlockNcmDriverDoor.PIVOT_LEFT_X : BlockNcmDriverDoor.PIVOT_RIGHT_X;
            poseStack.translate(pivotX, 0.0D, BlockNcmDriverDoor.PIVOT_Z);
            HINGE_ROTATION.rotationY((float) Math.toRadians(left ? -90.0F * open : 90.0F * open));
            poseStack.mulPose(HINGE_ROTATION);
            poseStack.translate(-pivotX, 0.0D, -BlockNcmDriverDoor.PIVOT_Z);
        }

        draw(consumer, poseStack.last(), state, packedLight, packedOverlay);
        poseStack.popPose();
    }

    private static float facingAngle(Direction facing) {
        return switch (facing) {
            case EAST -> -90.0F;
            case SOUTH -> 180.0F;
            case WEST -> 90.0F;
            default -> 0.0F;
        };
    }

    private static void draw(VertexConsumer consumer, PoseStack.Pose pose, BlockState state,
                             int packedLight, int packedOverlay) {
        // ★ BER 必须用「未旋转」的门扇模型（north 姿态），自己做 facingAngle + 铰链两步变换。
        // blockstate 里只有「静态关闭」变体带 y（给区块渲染器转朝向用）；BER 走的变体不带 y。
        // 取模型时把 state 切到 ANIMATING=true 变体：一是避开带 y 的关闭变体（getBlockModel
        // 返回的是已按 y 旋转烘焙的模型，再叠加 facingAngle 就是双重旋转 —— 上一版方向错乱的根因），
        // 二是绕开 open=true 时曾指向 _open 模型的历史问题。缓存键用同一个 ANIMATING=true state。
        BlockState modelState = MODEL_STATES.get(state);
        if (modelState == null) {
            modelState = state.setValue(BlockNcmDriverDoor.OPEN, false)
                    .setValue(BlockNcmDriverDoor.ANIMATING, true);
            MODEL_STATES.put(state, modelState);
        }
        java.util.List<BakedQuad> quads = QUADS.get(modelState);
        if (quads == null) {
            BakedModel model = Minecraft.getInstance().getBlockRenderer().getBlockModel(modelState);
            if (model == null) {
                return;
            }
            RANDOM.setSeed(42L);
            quads = new java.util.ArrayList<>();
            for (Direction direction : DIRECTIONS) {
                quads.addAll(model.getQuads(modelState, direction, RANDOM));
            }
            quads.addAll(model.getQuads(modelState, null, RANDOM));
            QUADS.put(modelState, quads);
        }
        for (int i = 0, size = quads.size(); i < size; i++) {
            consumer.putBulkData(pose, quads.get(i), 1.0F, 1.0F, 1.0F, 1.0F, packedLight, packedOverlay);
        }
    }

    /** 资源 / 模型重载后清掉四元组缓存（旧 quad 指向旧图集）。 */
    public static void invalidateModels() {
        QUADS.clear();
    }

    @Override
    public int getViewDistance() {
        return 128;
    }
}

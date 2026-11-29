package com.nanchangmetro.client;

import com.nanchangmetro.ModRegistry;
import com.nanchangmetro.NanchangMetro;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * 石斧右键 NCM 屏蔽门 → 兜底打开 mzycBetterMTR 的屏蔽门提示音界面。
 *
 * <p>【20261107 改名后】本类已经<b>不是主链路</b>了：方块注册名改成
 * {@code psd_door_ncm} / {@code psd_*_ncm} 之后，mzycBetterMTR 的
 * {@code SmoothLift.isPsdDoor} / {@code PsdDoorTracker.isPsdFamily} 两个白名单都会命中，
 * 它自己的 {@code SmoothLiftClientEvents.onRightClickBlock} 会直接开界面、门开合值也会
 * 被它注入在 MTR3 {@code getOpen(F)} 上的 mixin 采集到（铃声 / 到站播报 / 进站报站全部生效）。
 *
 * <p>保留本类只作 <b>兜底</b>：Forge 的 {@code RightClickBlock} 广播可能被别的模组提前
 * cancel，或用户装的对方 jar 版本较旧、监听器行为不同 —— 这些情况下「注册名」这条主链路
 * 没坏，但界面就是不弹。本类不依赖对方的事件监听器：只要玩家主手拿石斧右键了本模组的
 * <b>门扇</b>、且此刻界面还没被打开，就用反射直接构造 {@code PsdToneSetupScreen}。
 *
 * <p>【20261107-compat2】<b>只认门扇 {@code psd_door_ncm}</b>。
 * 吊板（{@code psd_diaoban_ncm} / {@code psd_diaoban_light_ncm}）、玻璃墙
 * （{@code psd_glass_ncm}）、玻璃吊板（{@code psd_glass_top_ncm}）一律<b>不弹界面</b>：
 * <ul>
 *   <li>与 mzycBetterMTR 自己的 {@code SmoothLift.isPsdDoor} 白名单保持一致 —— 对方也
 *       刻意排除 {@code psd_glass*} / {@code psd_top}，注释里写明「宁可右键玻璃没反应，
 *       也不要看起来配上了但不生效」；</li>
 *   <li>这些方块仍是 {@code isPsdFamily} 家族成员，照常参与播报声源 / 射程与连通串，
 *       <b>不弹界面不等于失去兼容</b>；</li>
 *   <li>石斧右键吊板 / 玻璃时不再 cancel 事件，NCM 自己的剪刀 / 刷子交互照常。</li>
 * </ul>
 *
 * <p>反射是软依赖：没装 mzycBetterMTR（或它的界面类签名变了）时 {@code Class.forName}
 * 失败，静默跳过，NCM 自己的剪刀 / 刷子交互完全不受影响。
 *
 * <p>与 mzyc 侧监听器互斥：对方命中时会先打开界面并 {@code setCanceled(true)}，
 * 本类用 {@code LOWEST} 优先级最后执行（且 {@code receiveCanceled=true}），
 * 先检查当前 screen 已经是那个界面就直接返回，不会重复 setScreen。
 */
@Mod.EventBusSubscriber(modid = NanchangMetro.MOD_ID,
        bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class NcmPsdToneBridge {

    private static final String TONE_SCREEN = "smooth.lift.client.PsdToneSetupScreen";

    private NcmPsdToneBridge() {
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        Level level = event.getLevel();
        if (!level.isClientSide() || event.getHand() != InteractionHand.MAIN_HAND) {
            return;
        }
        Player player = event.getEntity();
        if (!player.getMainHandItem().is(Items.STONE_AXE)) {
            return;
        }
        BlockPos pos = event.getPos();
        if (!isOurPsdDoor(level.getBlockState(pos))) {
            return;
        }
        // 对方监听器已经命中并打开了同一个界面：不再重复 setScreen
        Screen current = Minecraft.getInstance().screen;
        if (current != null && TONE_SCREEN.equals(current.getClass().getName())) {
            return;
        }
        if (openToneScreen(pos)) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.FAIL);
        }
    }

    /**
     * 只认本模组的<b>门扇</b>方块，按注册表对象身份判（不依赖注册名字符串，
     * 以后改 ID 也不会把兜底链路弄丢；也不会误认 MTR 自己的 psd_door*）。
     *
     * <p>门扇是 2 格宽 × 2 格高共 4 个方块（lower/upper × left/right），
     * 它们都注册成同一个 Block，所以这里一次比较就全覆盖。
     * 吊板 / 玻璃 / 玻璃吊板 / 吊板指示灯全部返回 false —— 用户要求只有右键门才弹界面。
     */
    private static boolean isOurPsdDoor(BlockState state) {
        Block block = state.getBlock();
        return block == ModRegistry.PSD_DOOR.get();
    }

    /** 反射构造对方的界面；没装 / 版本不同一律静默返回 false。 */
    private static boolean openToneScreen(BlockPos pos) {
        try {
            Class<?> screenClass = Class.forName(TONE_SCREEN);
            Screen screen = (Screen) screenClass.getConstructor(BlockPos.class).newInstance(pos);
            Minecraft.getInstance().setScreen(screen);
            NanchangMetro.LOGGER.info(
                    "[NCM/Bridge] 石斧右键 @ {}: 已兜底打开 mzycBetterMTR 屏蔽门提示音界面", pos);
            return true;
        } catch (Throwable ignored) {
            // mzycBetterMTR 未安装，或其界面类签名变了：NCM 这边什么都不做
            return false;
        }
    }
}

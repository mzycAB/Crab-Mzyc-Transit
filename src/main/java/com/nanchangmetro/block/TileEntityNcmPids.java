package com.nanchangmetro.block;

import com.nanchangmetro.ModRegistry;
import com.nanchangmetro.compat.ClientData;
import com.nanchangmetro.compat.Mtr;
import com.nanchangmetro.compat.Platform;
import com.nanchangmetro.data.PidsTimeStyle;
import org.mtr.libraries.it.unimi.dsi.fastutil.longs.LongAVLTreeSet;
import org.mtr.mapping.holder.BlockPos;
import org.mtr.mapping.holder.BlockState;
import org.mtr.mapping.holder.World;
import org.mtr.mod.InitClient;
import org.mtr.mod.block.BlockPIDSBase;
import org.mtr.mod.data.ArrivalsCacheClient;
import org.mtr.core.operation.ArrivalResponse;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * PIDS 的动态内容缓存（客户端）。
 * <p>
 * 屏幕本体仍然是区块渲染器画的动画，这里只给 {@code RenderNcmPids} 提供：
 * 当前 / 下一班车的终点站和倒计时、日期时间、天气，以及底部滚动字幕。
 * MTR 数据的查询（最近站台、到站信息）限制在<b>每秒一次</b>，BER 每帧只读缓存。
 * <p>
 * MTR 4 版继承 {@link BlockPIDSBase.BlockEntityBase}：刷子右键打开的 PIDS 配置界面
 * （消息 / 隐藏班次 / 筛选站台 / 显示页）走 MTR 4 自己的 {@code PIDSConfigScreen} +
 * {@code PacketUpdatePIDSConfig}，它们全部按这个基类判类型，继承后整条链路白拿。
 * <p>
 * 本方块是「双格结构」（主格 + 伙伴格），配置只存在主格里；伙伴格渲染时转去读主格，
 * 保证两块屏幕内容永远一致。
 */
public class TileEntityNcmPids extends BlockPIDSBase.BlockEntityBase {

    private static final long UPDATE_INTERVAL_MS = 1000L;
    /** 已经到站的车次在时刻表里保留多久（毫秒），用来显示「已经到站」。 */
    private static final long ARRIVED_KEEP_MS = 60_000L;
    /** 屏幕显示 2 条班次（本次 / 下次）。 */
    private static final int MAX_ARRIVALS = 2;

    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("yyyy年MM月dd日 EEEE", Locale.CHINA);
    private static final DateTimeFormatter TIME_FORMAT =
            DateTimeFormatter.ofPattern("HH:mm:ss", Locale.CHINA);

    private static final String MARQUEE_A = "今日天气:";
    private static final String MARQUEE_B =
            "，今日地铁全线车站已消毒，养犬登记，依法免疫，遛犬牵绳，收捡犬便。"
                    + "全民消防，安全至上--安全用火用电，守牢安全发展底线 提高防灾救灾能力 防灾减灾靠大家。";

    private long lastUpdate;
    private Display display;

    /**
     * 主格方块实体缓存（20261129 性能）：BER 每帧、每面屏都要问一次 {@link #display()}，
     * 原来每帧都 {@code new World(level)} + {@code new BlockPos(...)}（MTR 包装对象）+
     * 读一次方块状态 + 查一次方块实体。方块实体的状态只有方块变更 / 主格卸载时才会变，
     * 这里按「方块状态对象身份 + 主格是否已移除」缓存，命中时一次查询都不做。
     */
    private TileEntityNcmPids cachedMaster;
    private net.minecraft.world.level.block.state.BlockState stateAtMasterResolve;

    public TileEntityNcmPids(net.minecraft.core.BlockPos pos, net.minecraft.world.level.block.state.BlockState state) {
        super(MAX_ARRIVALS,
                (world, blockPos) -> true,
                TileEntityNcmPids::masterPos,
                Mtr.blockEntityType(ModRegistry.PIDS_BE.get()),
                new BlockPos(pos), new BlockState(state));
        // 注：Fabric 1.20.4 的 BlockEntity 没有 getRenderBoundingBox() 这个视锥剔除钩子，
        // 剔除由 BER 的 getViewDistance()（RenderNcmPids 里已是 128 格）负责；
        // 原来主格按水平各外扩 1 格的 AABB 没有挂载点，20261129 起不再构造。
    }

    /** 双格结构里存数据的那一格：主格（{@code mirror=false}）。 */
    private static BlockPos masterPos(World world, BlockPos pos) {
        final net.minecraft.world.level.block.state.BlockState state = world.data.getBlockState(pos.data);
        if (state.getBlock() instanceof BlockNcmPids && state.hasProperty(BlockNcmPids.MIRROR)) {
            if (state.getValue(BlockNcmPids.MIRROR)) {
                return pos.offset(org.mtr.mapping.holder.Direction.convert(
                        state.getValue(BlockNcmPids.FACING).getOpposite()));
            }
        }
        return pos;
    }

    @Override
    public boolean showArrivalNumber() {
        return false;
    }

    @Override
    public boolean alternateLines() {
        return false;
    }

    @Override
    public int textColorArrived() {
        return 0xFFFFFF;
    }

    @Override
    public int textColor() {
        return 0xFFFFFF;
    }

    /** 渲染器每帧调用；内部按秒缓存，不在每帧做数据查询。 */
    public Display display() {
        // 伙伴格统一读主格，保证两块屏幕内容一致（主格结果走缓存，见 cachedMaster 注释）
        if (level != null && level.isClientSide) {
            final net.minecraft.world.level.block.state.BlockState state = getBlockState();
            if (cachedMaster != null
                    && (state != stateAtMasterResolve || cachedMaster.isRemoved())) {
                cachedMaster = null;
            }
            if (cachedMaster == null) {
                stateAtMasterResolve = state;
                if (state.getBlock() instanceof BlockNcmPids
                        && state.hasProperty(BlockNcmPids.MIRROR)
                        && state.getValue(BlockNcmPids.MIRROR)) {
                    // mirror=true 那格的主格在 facing 反方向（见 BlockNcmPids 的放置逻辑）
                    final net.minecraft.core.BlockPos master = worldPosition.relative(
                            state.getValue(BlockNcmPids.FACING).getOpposite());
                    if (level.getBlockEntity(master) instanceof TileEntityNcmPids masterPids
                            && !masterPids.isRemoved()) {
                        cachedMaster = masterPids;
                    }
                }
            }
            if (cachedMaster != null) {
                return cachedMaster.display();
            }
        }

        long now = System.currentTimeMillis();
        if (display == null || now - lastUpdate >= UPDATE_INTERVAL_MS) {
            lastUpdate = now;
            display = buildDisplay(now);
        }
        return display;
    }

    private Display buildDisplay(long now) {
        String date;
        String time;
        if (PidsTimeStyle.clientStyle() == PidsTimeStyle.GAME_TIME && level != null) {
            // 游戏时间：日期留空，时间仍画在原来第二行的位置（版式不动）。
            date = "";
            long dayTicks = Math.floorMod(level.getDayTime(), 24000L);
            int seconds = (int) (dayTicks * 3600L / 1000L) + 6 * 3600;
            seconds = Math.floorMod(seconds, 86400);
            time = String.format(Locale.CHINA, "%02d:%02d:%02d",
                    seconds / 3600, seconds / 60 % 60, seconds % 60);
        } else {
            LocalDateTime dateTime = LocalDateTime.now();
            date = dateTime.format(DATE_FORMAT);
            time = dateTime.format(TIME_FORMAT);
        }

        String weather = "晴";
        if (level != null) {
            if (level.isThundering()) {
                weather = "雷雨";
            } else if (level.isRaining()) {
                weather = "雨";
            }
        }
        String marquee = MARQUEE_A + weather + MARQUEE_B;

        // MTR 界面里的设置：勾了「隐藏班次」→ 整块不画；填了自定义消息 → 覆盖那块显示的站名。
        final boolean hideThis = getHideArrival(0);
        final boolean hideNext = getHideArrival(1);

        // 超出站台范围时这两块内容都显示 "--"（照 MTR：找不到范围内的站台就等于「没有数据」）。
        String thisDest = "--";
        String thisTime = "--";
        String nextDest = "--";
        String nextTime = "--";

        try {
            final List<Platform> platforms = boundPlatforms();
            if (!platforms.isEmpty()) {
                // 站台在范围内，但可能这一刻没有时刻表：这时仍显示「暂无列车」，不要变成 "--"。
                thisDest = "暂无列车";
                nextDest = "暂无列车";

                final List<ArrivalResponse> entries = new ArrayList<>();
                final long keepAfter = now - ARRIVED_KEEP_MS;
                final LongAVLTreeSet platformIds = new LongAVLTreeSet();
                for (Platform platform : platforms) {
                    platformIds.add(platform.id);
                }
                final long millisOffset = ArrivalsCacheClient.INSTANCE.getMillisOffset();
                for (ArrivalResponse response : ArrivalsCacheClient.INSTANCE.requestArrivals(platformIds)) {
                    if (response.getArrival() - millisOffset >= keepAfter) {
                        entries.add(response);
                    }
                }
                entries.sort((a, b) -> Long.compare(a.getArrival(), b.getArrival()));
                if (!entries.isEmpty()) {
                    final ArrivalResponse first = entries.get(0);
                    thisDest = destination(first);
                    thisTime = countdown(first.getArrival() - millisOffset - now, false);
                    if (entries.size() > 1) {
                        final ArrivalResponse second = entries.get(1);
                        nextDest = destination(second);
                        nextTime = countdown(second.getArrival() - millisOffset - now, true);
                    }
                }
            }
        } catch (Throwable ignored) {
            // MTR 数据还没同步完时保持占位文本，不让 BER 抛异常。
        }

        // 自定义消息只覆盖「站名」那一行，倒计时保留真实值。
        String messageThis = getMessage(0);
        String messageNext = getMessage(1);
        if (messageThis != null && !messageThis.isEmpty()) {
            thisDest = messageThis;
        }
        if (messageNext != null && !messageNext.isEmpty()) {
            nextDest = messageNext;
        }

        return new Display(thisDest, thisTime, nextDest, nextTime, date, time, marquee, hideThis, hideNext);
    }

    /**
     * 这块屏要显示的站台列表。
     * <p>
     * 刷子界面里「筛选站台」选过站台（{@link #getPlatformIds()} 非空）→ 只用选中的那些；
     * 没选 → 照 MTR 的 PIDS 自动绑定最近站台（5 格半径）。
     */
    private List<Platform> boundPlatforms() {
        final LongAVLTreeSet selected = getPlatformIds();
        if (selected == null || selected.isEmpty()) {
            final long[] platformId = {0L};
            InitClient.findClosePlatform(new BlockPos(worldPosition), 5, platform -> platformId[0] = platform.getId());
            if (platformId[0] == 0L) {
                return Collections.emptyList();
            }
            for (Platform platform : ClientData.PLATFORMS) {
                if (platform.id == platformId[0]) {
                    return Collections.singletonList(platform);
                }
            }
            return Collections.emptyList();
        }

        final Set<Long> selectedIds = new java.util.HashSet<>(selected);
        final List<Platform> result = new ArrayList<>(selectedIds.size());
        for (Platform platform : ClientData.PLATFORMS) {
            if (selectedIds.contains(platform.id)) {
                result.add(platform);
            }
        }
        return result;
    }

    /** 到站信息里已经带了格式化好的目的地（中文|English）。 */
    private static String destination(ArrivalResponse response) {
        final String formatted = response.getDestination();
        if (formatted != null && !formatted.isEmpty()) {
            final int separator = formatted.indexOf('|');
            return separator >= 0 ? formatted.substring(0, separator) : formatted;
        }
        return response.getRouteName() == null ? "" : response.getRouteName();
    }

    /**
     * 倒计时显示规则（用户 20261124 第二次修正）：
     * 剩余 ≥ 30 秒就把剩余时间<b>四舍五入</b>到分钟（最少 1 分钟）；
     * 剩余 &lt; 30 秒本次「即将进站」、下次「即将到达」；已经到站本次「已经到站」。
     */
    private static String countdown(long remainingMillis, boolean nextTrain) {
        long seconds = remainingMillis / 1000L;
        if (seconds <= 0L) {
            return nextTrain ? "即将到达" : "已经到站";
        }
        if (seconds < 30L) {
            return nextTrain ? "即将到达" : "即将进站";
        }
        return Math.max(1L, Math.round(seconds / 60.0D)) + "分钟";
    }

    /** 一秒刷新一次的屏幕内容快照。 */
    public static final class Display {
        public final String thisDestination;
        public final String thisCountdown;
        public final String nextDestination;
        public final String nextCountdown;
        public final String date;
        public final String time;
        public final String marquee;
        /** MTR 界面里「隐藏班次」勾上了：整块（标签 + 值）不画。 */
        public final boolean hideThis;
        public final boolean hideNext;

        private Display(String thisDestination, String thisCountdown,
                        String nextDestination, String nextCountdown,
                        String date, String time, String marquee,
                        boolean hideThis, boolean hideNext) {
            this.thisDestination = thisDestination;
            this.thisCountdown = thisCountdown;
            this.nextDestination = nextDestination;
            this.nextCountdown = nextCountdown;
            this.date = date;
            this.time = time;
            this.marquee = marquee;
            this.hideThis = hideThis;
            this.hideNext = hideNext;
        }
    }
}

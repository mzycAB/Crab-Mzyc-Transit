package com.nanchangmetro.block;

import com.nanchangmetro.ModRegistry;
import com.nanchangmetro.data.PidsTimeStyle;
import mtr.client.ClientData;
import mtr.data.IPIDS;
import mtr.data.Platform;
import mtr.data.RailwayData;
import mtr.data.Route;
import mtr.data.ScheduleEntry;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * PIDS 的动态内容缓存（客户端）。
 * <p>
 * 屏幕本体仍然是区块渲染器画的动画，这里只给 {@code RenderNcmPids} 提供：
 * 当前 / 下一班车的终点站和倒计时、日期时间、天气，以及底部滚动字幕。
 * 所有 MTR 数据查询（最近站台、时刻表、线路目的地）都限制在<b>每秒一次</b>，
 * BER 每帧只读缓存，不在渲染热路径里扫站台表。
 * <p>
 * ★ 继承 MTR 的 {@link IPIDS.TileEntityPIDS}（2026-11-25），目的是让刷子右键能直接打开
 * MTR 原版那个 {@code PIDSConfigScreen}：MTR 的界面/发包链路全部按
 * {@code IPIDS$TileEntityPIDS} 判类型（{@code PacketTrainDataGuiServer.openPIDSConfigScreenS2C}
 * 和 {@code receivePIDSMessageC2S} 里都是 instanceof + cast），继承后
 * 「打开界面 → 设置消息 / 隐藏班次 / 筛选站台 / 显示页 → 保存 → 同步到客户端」
 * 这一整条链路一行都不用自己写。
 * <p>
 * 代价是必须实现 {@link #getMaxArrivals()} / {@link #getLinesPerArrival()}（基类在构造时
 * 用它们初始化 messages / hideArrival 数组），并且必须覆盖 {@link #getRenderBoundingBox()}
 * —— 基类返回的是**无限大** AABB（MTR 的 PIDS 要画超出方块的字），不覆盖的话
 * 视野里所有 PIDS 每帧都会被渲染（等于去掉视锥剔除）。
 */
public class TileEntityNcmPids extends IPIDS.TileEntityPIDS {

    private static final long UPDATE_INTERVAL_MS = 1000L;
    /** 已经到站的车次在时刻表里保留多久（毫秒），用来显示「已经到站」。 */
    private static final long ARRIVED_KEEP_MS = 60_000L;

    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("yyyy年MM月dd日 EEEE", Locale.CHINA);
    private static final DateTimeFormatter TIME_FORMAT =
            DateTimeFormatter.ofPattern("HH:mm:ss", Locale.CHINA);

    private static final String MARQUEE_A = "今日天气:";
    private static final String MARQUEE_B =
            "，今日地铁全线车站已消毒，养犬登记，依法免疫，遛犬牵绳，收捡犬便。"
                    + "全民消防，安全至上--安全用火用电，守牢安全发展底线 提高防灾救灾能力 防灾减灾靠大家。";

    private final AABB renderBox;

    private long lastUpdate;
    private Display display;

    public TileEntityNcmPids(BlockPos pos, BlockState state) {
        super(ModRegistry.PIDS_BE.get(), pos, state);
        // 主格要同时画两格拼成的整块屏（另一格在 facing 方向），水平各留 1 格。
        this.renderBox = new AABB(pos).inflate(1.0D, 0.0D, 1.0D);
    }

    /**
     * 屏幕能显示几条班次：上白框「本次列车」+ 下白框「下次列车」= 2 条，每条 1 行。
     * <p>
     * ★ 必须返回**字面常量**：MTR 的 {@code TileEntityPIDS} 在 super() 构造里就调这两个方法
     * 给 {@code messages} / {@code hideArrival} 开数组，那时子类字段还没初始化，
     * 读字段只会拿到 0，数组就变成长度 0、界面里一个输入框都没有。
     */
    @Override
    public int getMaxArrivals() {
        return 2;
    }

    @Override
    public int getLinesPerArrival() {
        return 1;
    }

    @Override
    public AABB getRenderBoundingBox() {
        // 基类返回 (-∞…+∞)，必须换成自己的两格包围盒，否则所有 PIDS 都不做视锥剔除。
        return renderBox;
    }

    /** 渲染器每帧调用；内部按秒缓存，不在每帧做数据查询。 */
    public Display display() {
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
            // 原版时间 0 tick = 06:00；24000 tick 走完一天（1000 tick = 1 小时 = 3600 游戏秒）。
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
            List<Platform> platforms = boundPlatforms();
            if (!platforms.isEmpty()) {
                // 站台在范围内，但可能这一刻没有时刻表：这时仍显示「暂无列车」，不要变成 "--"。
                thisDest = "暂无列车";
                nextDest = "暂无列车";

                // 界面里「筛选站台」可以选多个站台，把它们的班次合并在一起按到站时间排序。
                List<Candidate> entries = new ArrayList<>();
                long keepAfter = now - ARRIVED_KEEP_MS;
                for (Platform platform : platforms) {
                    Set<ScheduleEntry> schedules = ClientData.SCHEDULES_FOR_PLATFORM.get(platform.id);
                    if (schedules == null) {
                        continue;
                    }
                    for (ScheduleEntry entry : schedules) {
                        if (entry.arrivalMillis >= keepAfter) {
                            entries.add(new Candidate(platform, entry));
                        }
                    }
                }
                entries.sort(Comparator.comparingLong(candidate -> candidate.entry.arrivalMillis));
                if (!entries.isEmpty()) {
                    Candidate first = entries.get(0);
                    thisDest = destination(first.platform, first.entry);
                    thisTime = countdown(first.entry.arrivalMillis - now, false);
                    if (entries.size() > 1) {
                        Candidate second = entries.get(1);
                        nextDest = destination(second.platform, second.entry);
                        nextTime = countdown(second.entry.arrivalMillis - now, true);
                    }
                }
            }
        } catch (Exception ignored) {
            // MTR 数据还没同步完时保持占位文本，不让 BER 抛异常。
        }

        // 自定义消息只覆盖「站名」那一行，倒计时保留真实值（能同时看到通知和还有多久到）。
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

    /** 一条候选班次 + 它所属的站台（合并多个筛选站台时要用站台名算目的地）。 */
    private record Candidate(Platform platform, ScheduleEntry entry) {
    }

    /**
     * 这块屏要显示的站台列表。
     * <p>
     * 刷子右键界面里「筛选站台」选过站台（{@link #getPlatformIds()} 非空）→ 只用选中的那些（可多选）；
     * 没选 → 照 MTR 的 PIDS 自动绑定最近站台：{@code RailwayData.getClosePlatformId}。
     * <p>
     * MTR 3.2.2 反汇编确认：以平台两端点组成的包围盒，**水平逐级扩 1…5 格、竖直上方扩 4 格**，
     * 取其中最近的平台；5 格内找不到就返回 0 ⇒ 没有绑定站台，屏幕内容显示 "--"。
     * 旧版「先在车站区域内找，找不到就退回全站台表取最近」等于没有范围限制，
     * 荒野里的 PIDS 会绑到几百格外的站台、显示别站的车（还可能绑到对面站台）。
     */
    private List<Platform> boundPlatforms() {
        Set<Long> selected = getPlatformIds();
        if (selected == null || selected.isEmpty()) {
            long platformId = RailwayData.getClosePlatformId(ClientData.PLATFORMS, ClientData.DATA_CACHE, worldPosition);
            if (platformId == 0L) {
                return Collections.emptyList();
            }
            for (Platform platform : ClientData.PLATFORMS) {
                if (platform.id == platformId) {
                    return Collections.singletonList(platform);
                }
            }
            return Collections.emptyList();
        }

        List<Platform> result = new ArrayList<>(selected.size());
        for (Platform platform : ClientData.PLATFORMS) {
            if (selected.contains(platform.id)) {
                result.add(platform);
            }
        }
        return result;
    }

    private static String destination(Platform platform, ScheduleEntry entry) {
        Route route = ClientData.DATA_CACHE.routeIdMap.get(entry.routeId);
        if (route == null) {
            return "未知线路";
        }
        try {
            String formatted = ClientData.DATA_CACHE.getFormattedRouteDestination(
                    route, entry.currentStationIndex, platform.name);
            if (formatted != null && !formatted.isEmpty()) {
                int separator = formatted.indexOf('|');
                return separator >= 0 ? formatted.substring(0, separator) : formatted;
            }
        } catch (Exception ignored) {
            // 数据不完整时退回线路名
        }
        return route.name == null ? "" : route.name;
    }

    /**
     * 倒计时显示规则（用户 20261124 第二次修正，按他给的例子逐条对）：
     * <pre>
     *   剩余 2分00秒 → 2分钟      剩余 1分00秒 → 1分钟
     *   剩余 2分05秒 → 2分钟      剩余 0分59秒 → 1分钟
     *   剩余 0分30秒 → 1分钟      剩余 0分29秒 → 即将到达
     * </pre>
     * 也就是：剩余 ≥ 30 秒就把剩余时间<b>四舍五入</b>到分钟（最少 1 分钟）；
     * 剩余 &lt; 30 秒本次「即将进站」、下次「即将到达」；已经到站本次「已经到站」。
     * <p>
     * ★ 不能用向上取整（{@code (秒 + 59) / 60}）：那样剩 2 分 01 秒就会跳成「3分钟」，
     * 用户说的「到站时间被推迟一分钟」指的就是它。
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

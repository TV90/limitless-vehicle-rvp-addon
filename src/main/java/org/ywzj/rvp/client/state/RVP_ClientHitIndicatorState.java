package org.ywzj.rvp.client.state;

import com.mojang.logging.LogUtils;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.ywzj.rvp.network.S2CRvpHitIndicator;
import org.ywzj.rvp.debug.RVP_DebugFlags;

import java.util.ArrayList;
import java.util.List;

/**
 * RVP 命中提示客户端状态：保存短时间内的多次载具命中事件，供右上角展板 UI 渲染。
 * <p>与本体的 events 列表语义一致：同一载具的多次命中累积展示（画多条红线，体现命中过程），
 * 换载具或超过保留时间（3 秒）后清空。</p>
 */
public final class RVP_ClientHitIndicatorState {

    /** 命中过程保留时间（毫秒），与本体 KEEP_TIME 一致 */
    private static final long KEEP_MS = 3000;
    /** 最多保留的事件数，防止内存无限增长（与本体上限一致） */
    private static final int MAX_EVENTS = 128;
    /**
     * 视角重置角度阈值（度）：与当前视角基准（第一条事件）的来袭方向夹角 ≥ 该值时重置视角基准。
     * 视角基准决定展板模型绕 Y 的观察角度 —— 用第一发命中的方向固定，防止频繁射击导致
     * 射角多次跳变；只有转攻大角度（侧击 → 正面等）时才切换视角，切换后与新基准继续对比。
     */
    private static final double VIEW_RESET_ANGLE_DEG = 75.0;
    /** 命中动画：飞行物从命中点沿来袭方向往外几米处飞来（飞来到命中约 1 秒） */
    public static final long FLY_MS = 1000;
    /** 命中动画：爆点小圆球时长 */
    public static final long BURST_MS = 800;
    /** 命中动画：爆炸破片飞溅时长（红圈结束后破片飞向车体） */
    public static final long FRAG_MS = 800;
    /** 命中动画：来袭起点距命中点的距离（米/方块） */
    public static final double START_DIST = 4.0;
    /**
     * 命中圈动画总时长（毫秒）：飞行段 + 爆点段 + 破片段。爆反被摧毁动画必须等
     * 命中圈动画播完才开始（用户在时序上的明确要求）。
     */
    public static final long HIT_ANIM_END_MS = FLY_MS + BURST_MS + FRAG_MS;
    /** 爆反被摧毁动画时长（毫秒）：红色 → 深黑红 → 透明 */
    public static final long ERA_ANIM_MS = 1500;

    /** 单次命中事件 */
    public static final class HitEvent {
        /** 服务端冻结的轨迹与命中骨骼锚点，不引用实时目标。 */
        public final org.ywzj.rvp.replay.RVP_HitReplay.Clip replay;
        public final int entityId;
        public final Vec3 hitPosition;
        public final Vec3 hitVector;
        public final float damage;
        public final String boneDisplayName;
        /** 命中骨名（可空，2026-09-28）：客户端重查 CN 别名（hitbox_display_name_CN）用 */
        public final String boneName;
        public final String ammoNameKey;
        /** 武器 id（可空）：客户端据此查询武器 display 判断“有无模型” */
        public final String weaponId;
        /** 来袭方向（世界坐标单位向量）：与弹道相反，从远处飞向命中点 */
        public final Vec3 incomingDir;
        /**
         * 命中时刻的被命中实体位置（世界坐标）：超视距实体由广播克隆体渲染（位置可能滞后），
         * 渲染前用它临时对齐模型位置，避免命中特效相对模型偏移出展示框。
         */
        public final Vec3 entityPosAtHit;
        /** 被命中载具的 displayId（可空）：超视距克隆实体 displayId 缺失时用它初始化渲染 */
        public final String vehicleDisplayId;
        /** 爆炸半径（方块）：>0 时客户端渲染"随爆炸范围扩大的扩散圈"；0 = 无爆炸信息 */
        public final float explosionRadius;
        /** 只作为燃烧展板的目标锚点，不参与投射物动画。 */
        public final boolean burning;
        /** 命中事件产生时间戳（毫秒）：驱动飞行/爆点/红线三段动画 */
        public final long hitTime;

        public HitEvent(S2CRvpHitIndicator msg) {
            this.replay = msg.replay;
            this.entityId = msg.entityId;
            this.hitPosition = msg.hitPosition;
            this.hitVector = msg.hitVector;
            this.damage = msg.damage;
            this.boneDisplayName = msg.boneDisplayName;
            this.boneName = msg.boneName == null ? "" : msg.boneName;
            this.ammoNameKey = msg.ammoNameKey;
            this.weaponId = msg.weaponId;
            Vec3 hv = msg.hitVector;
            this.incomingDir = (hv != null && hv.lengthSqr() > 1.0E-6)
                    ? hv.normalize().scale(-1) : new Vec3(0, 0, -1);
            this.entityPosAtHit = msg.entityPosAtHit != null ? msg.entityPosAtHit : msg.hitPosition;
            this.vehicleDisplayId = msg.vehicleDisplayId == null ? "" : msg.vehicleDisplayId;
            this.explosionRadius = msg.explosionRadius;
            this.burning = msg.burning;
            this.hitTime = System.currentTimeMillis();
        }
    }

    private static final List<HitEvent> events = new ArrayList<>();
    private static long lastHitTime = System.currentTimeMillis();
    /**
     * 累计命中伤害（独立于动画事件列表累加）：
     * 事件列表有 MAX_EVENTS 上限（滑动窗口丢旧事件），若伤害从事件求和，高速武器
     * （如机炮）会因事件被丢弃而卡在上限发数的总伤害（≈3 秒）上不去 —— 独立累加器
     * 只要持续命中就持续增长，停止命中超过 3 秒才清零，不间断扫射 10 秒即显示 10 秒累计。
     */
    private static float accumulatedDamage;
    /** 同一轮展示内实际结算的燃烧扣血，独立于动画事件保留量。 */
    private static float accumulatedBurnDamage;
    /** 最近一笔已入账的伤害是否为燃烧，决定这一帧的标题及主读数。 */
    private static boolean latestBurning;
    private static final Logger LOGGER = LogUtils.getLogger();

    private RVP_ClientHitIndicatorState() {}

    public static void push(S2CRvpHitIndicator msg) {
        // 命中提示入队探针（开关：/rvpdebug flags hit_ui）
        if (RVP_DebugFlags.HIT_UI.isEnabled()) {
            LOGGER.info("[RVP-HitUI] push: entityId={} bone={} dmg={} radius={}",
                    msg.entityId, msg.boneDisplayName, msg.damage, msg.explosionRadius);
        }
        // 连续燃烧可刷新本目标；后台火场的其他目标不会抢走当前展板。
        boolean active = isActive();
        if (msg.burning && active && getEntityId() != msg.entityId) return;
        boolean burnOnly = active && events.get(0).burning;
        // 换 UUID 即使复用了数字 ID 也必须重置；燃烧后同一辆车的首发可接续累计。
        if (!active || getEntityId() != msg.entityId || msg.replay != null
                && (!RVP_ClientHitReplay.matches(msg.replay) || msg.replay.reset() && !burnOnly)) {
            clear();
            burnOnly = false;
        }
        if (msg.replay != null || !msg.burning || events.isEmpty()) RVP_ClientHitReplay.accept(msg.replay);
        lastHitTime = System.currentTimeMillis();
        latestBurning = msg.burning;
        if (msg.burning) {
            accumulatedBurnDamage += msg.damage;
            // 只用一条燃烧记录提供模型锚点，给弹体动画保留全部事件空间。
            if (burnOnly) events.set(0, new HitEvent(msg));
            else if (events.isEmpty()) events.add(new HitEvent(msg));
        } else {
            if (burnOnly) events.clear();
            addProjectileHit(msg);
        }
        accumulatedDamage += msg.damage;
        // 与本体的命中提示二选一：收到 RVP 命中事件即清空本体事件源，避免两套 UI 同时显示。
        org.ywzj.vehicle.client.gui.VehicleHitIndicatorOverlay.events.clear();
    }

    private static void addProjectileHit(S2CRvpHitIndicator msg) {
        if (!events.isEmpty()) {
            // 视角稳定性：新命中与当前视角基准（第一条事件）的来袭方向夹角 ≥ 阈值时才重置视角基准。
            // 保留第一发确定的观察角度（防频繁射击导致射角多次跳变），转攻大角度时才切换视角；
            // 重置只清事件（第一条成为新基准），伤害累计 accumulatedDamage 不重置，持续累计。
            HitEvent base = events.get(0);
            Vec3 baseDir = base.hitVector;
            Vec3 newDir = msg.hitVector;
            if (baseDir != null && newDir != null
                    && baseDir.lengthSqr() > 1.0E-6 && newDir.lengthSqr() > 1.0E-6) {
                double cos = baseDir.normalize().dot(newDir.normalize());
                cos = Math.max(-1.0, Math.min(1.0, cos));
                if (Math.toDegrees(Math.acos(cos)) >= VIEW_RESET_ANGLE_DEG) {
                    events.clear();
                }
            }
        }
        events.add(new HitEvent(msg));
        if (events.size() > MAX_EVENTS) {
            events.remove(0);
        }
    }

    /** 世界切换和显示超时统一清空，避免带着旧命中跨维度。 */
    public static void clear() {
        events.clear();
        accumulatedDamage = 0;
        accumulatedBurnDamage = 0;
        latestBurning = false;
    }

    public static void clientTick() {
        // 展示期改用时间戳控制（保留 3 秒），与本体一致，无需每 tick 递减
    }

    public static boolean isActive() {
        // 3 秒静默超时：最后一次命中后 3 秒内持续展示并累计伤害；期间每来一次新命中都会
        // 刷新超时起点（push 更新 lastHitTime），因此连续射击时伤害一直累加 ——
        // 如不间断扫射 10 秒，显示的就是这 10 秒的累计伤害，而不是 3 秒滑动窗口。
        // 停止命中超过 3 秒才整体清空（与本体的 events 语义一致）。
        // 载具有被摧毁的爆反（ERA）时，展示窗口延长到"命中圈动画 + 爆反动画"（共 4.1 秒），
        // 保证爆反燃烧动画（在命中圈动画之后播放）不会因 3 秒超时被中途清空。
        long keepMs = hasPendingEraBurn() ? HIT_ANIM_END_MS + ERA_ANIM_MS : KEEP_MS;
        if (System.currentTimeMillis() - lastHitTime > keepMs) {
            clear();
        }
        return !events.isEmpty();
    }

    /** 当前展示载具是否还有"被摧毁的爆反"待播动画（爆反动画需要延长展示窗口）。 */
    private static boolean hasPendingEraBurn() {
        if (events.isEmpty()) {
            return false;
        }
        return !RVP_ClientBoneModuleState.getInactiveEraBones(events.get(0).entityId).isEmpty();
    }

    /** 全部命中事件 */
    public static List<HitEvent> getEvents() {
        return events;
    }

    // ---- 兼容 getters（基于第一条事件） ----

    public static int getEntityId() {
        return events.isEmpty() ? -1 : events.get(0).entityId;
    }

    public static Vec3 getHitPosition() {
        return events.isEmpty() ? null : events.get(0).hitPosition;
    }

    public static Vec3 getHitVector() {
        return events.isEmpty() ? null : events.get(0).hitVector;
    }

    /** 命中总伤害：独立累加器，持续命中持续累加（不受事件列表上限影响），静默 3 秒才清零 */
    public static float getDamage() {
        return accumulatedDamage;
    }

    public static float getBurnDamage() {
        return accumulatedBurnDamage;
    }

    public static boolean isLatestBurning() {
        return latestBurning;
    }

    /**
     * 最近一次命中部位（取最后一条事件）：实时反映当前命中的部位，而不是固定显示首发命中的部位
     * （第一发打炮塔后后续命中车体仍显示炮塔 —— 旧 bug）。
     */
    public static String getBoneDisplayName() {
        return events.isEmpty() ? "" : events.get(events.size() - 1).boneDisplayName;
    }

    // ---- 直击/爆炸占比仲裁（2026-09-30 用户定版）----
    // 服务端发包时序：直击包（骨骼名非空）先发，triggerExplosion 结算后的爆炸波及补发包
    // （骨骼名空串）后发（同 tick），直击车自身必然收到自己的爆炸补发包。标题若取最后一条
    // 事件会被爆炸包恒盖成"爆炸"——改为比较两类事件的伤害合计，占比大者决定标题。

    /** 最近一条直击事件（倒序第一个骨骼名非空的事件），无直击事件时返回 null。 */
    private static HitEvent latestDirectEvent() {
        for (int i = events.size() - 1; i >= 0; i--) {
            HitEvent e = events.get(i);
            if (!e.boneDisplayName.isEmpty()) {
                return e;
            }
        }
        return null;
    }

    /** 最近一条直击事件的骨骼显示别名（无直击事件时空串）：标题"命中XX"用。 */
    public static String getLatestDirectBoneDisplayName() {
        HitEvent e = latestDirectEvent();
        return e == null ? "" : e.boneDisplayName;
    }

    /** 最近一条直击事件的原始骨名（无直击事件时空串）：客户端重查 CN 别名用。 */
    public static String getLatestDirectBoneName() {
        HitEvent e = latestDirectEvent();
        return e == null ? "" : e.boneName;
    }

    /** 最近一条直击事件的被命中实体 id（无直击事件时 0）：客户端重查 CN 别名时定位载具用。 */
    public static int getLatestDirectEntityId() {
        HitEvent e = latestDirectEvent();
        return e == null ? 0 : e.entityId;
    }

    /** 列表内直击事件（骨骼名非空，含非 RVP 源补发）伤害合计：标题占比仲裁的"直击"边。 */
    public static float getDirectDamageTotal() {
        float sum = 0f;
        for (HitEvent e : events) {
            if (!e.boneDisplayName.isEmpty()) {
                sum += e.damage;
            }
        }
        return sum;
    }

    /** 列表内爆炸事件（骨骼名空：爆炸波及补发/近炸直伤）伤害合计：标题占比仲裁的"爆炸"边。 */
    public static float getExplosionDamageTotal() {
        float sum = 0f;
        for (HitEvent e : events) {
            if (!e.burning && e.boneDisplayName.isEmpty()) {
                sum += e.damage;
            }
        }
        return sum;
    }

    /** 最近一次命中的原始骨名（可空串）：客户端重查 CN 别名（hitbox_display_name_CN）用。 */
    public static String getBoneName() {
        return events.isEmpty() ? "" : events.get(events.size() - 1).boneName;
    }

    /** 最近一次命中事件的被命中实体 id（客户端重查 CN 别名时定位载具用）。 */
    public static int getLastEntityId() {
        return events.isEmpty() ? 0 : events.get(events.size() - 1).entityId;
    }

    public static String getAmmoNameKey() {
        return events.isEmpty() ? "" : events.get(0).ammoNameKey;
    }
}

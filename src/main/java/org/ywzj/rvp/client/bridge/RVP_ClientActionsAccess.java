package org.ywzj.rvp.client.bridge;

import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.fml.DistExecutor;
import net.minecraft.world.entity.Entity;
import org.ywzj.rvp.iff.api.RVP_EnumIffRelation;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

/** 双端安全的客户端动作入口；专用服务端始终使用 NOOP 实现。 */
public final class RVP_ClientActionsAccess {
    /** 供客户端展开动画确认遥控资格，专服不访问本地玩家。 */
    public static boolean operatingLauncher(int parentId) { return INSTANCE.operatingLauncher(parentId); }
    /** 分派母车武器和雷达状态，公共包不接触本地玩家。 */
    public static void remoteAirDefense(org.ywzj.rvp.network.S2CRemoteAirDefense state) {
        INSTANCE.remoteAirDefense(state);
    }
    /** 通过物理侧桥转交母车武器快照。 */
    public static void remoteArtillery(org.ywzj.rvp.network.S2CRemoteArtillery state) {
        INSTANCE.remoteArtillery(state);
    }
    /** 图鉴同步与未装订时的界面入口。 */
    public static void acceptAtv(org.ywzj.rvp.network.RVP_AtvPacket.Reply message) { INSTANCE.acceptAtv(message); }
    public static boolean readyAtv(AbstractVehicle vehicle) { return INSTANCE.readyAtv(vehicle); }


    /** 按物理端选择的动作实现，服务端对象不加载客户端粒子类。 */
    private static final RVP_IClientActions INSTANCE = DistExecutor.safeRunForDist(
            () -> RVP_ClientActions::new,
            () -> NoopClientActions::new);

    private RVP_ClientActionsAccess() {}

    /** 仅在物理客户端分派可靠悬挂更新。 */
    public static void suspension(net.minecraft.network.Connection connection, org.ywzj.rvp.network.S2CSuspensionFrame frame) {
        INSTANCE.suspension(connection, frame);
    }

    /** 分派可靠观察通知。 */
    public static void observation(net.minecraft.network.Connection connection, org.ywzj.rvp.drive.RVP_ObserverMotion.Notice notice) {
        INSTANCE.observation(connection, notice);
    }

    /** 按物理侧分派可靠运动标记。 */
    public static void motionRoute(net.minecraft.network.Connection connection, org.ywzj.rvp.drive.RVP_MotionRoute marker) {
        INSTANCE.motionRoute(connection, marker);
    }

    /** 仅由物理客户端处理登录能力协商。 */
    public static void driveWelcome(net.minecraft.network.Connection connection, org.ywzj.rvp.drive.RVP_DriveLink.Welcome offer) {
        INSTANCE.driveWelcome(connection, offer);
    }

    /** 主连接转交本次驾驶授权，客户端复核实际连接。 */
    public static void driveOffer(net.minecraft.network.Connection connection, org.ywzj.rvp.drive.RVP_DriveServer.Offer offer) {
        INSTANCE.driveOffer(connection, offer);
    }

    /** 在物理客户端校准当前驾驶会话。 */
    public static void driveSync(net.minecraft.network.Connection connection, org.ywzj.rvp.drive.RVP_DriveServer.Sync sample) {
        INSTANCE.driveSync(connection, sample);
    }

    /** 返回是否已由当前驾驶会话发出，避免同一帧走两条路径。 */
    public static boolean sendDrive(AbstractVehicle vehicle, org.ywzj.vehicle.vehicle.control.ControlUnit input) {
        return INSTANCE.sendDrive(vehicle, input);
    }

    /** 经物理侧桥读取本地观察者的服务端快照，公共代码不接触客户端世界类型。 */
    public static @org.jetbrains.annotations.Nullable RVP_EnumIffRelation managedRelation(Entity observer, Entity target) {
        // 委托当前物理端实现判断是否存在适用的对局快照。
        return INSTANCE.managedRelation(observer, target);
    }


    /** 经双端安全桥搜索红外目标，公共注入类不直接加载客户端候选表。 */
    public static net.minecraft.world.entity.Entity findInfraredTarget(
            org.ywzj.vehicle.vehicle.part.WeaponUnit station, float halfAngle) {
        // 调用物理侧搜索实现；服务端不会访问相机或客户端世界。
        return INSTANCE.findInfraredTarget(station, halfAngle);
    }

    /** 经既有 R 键注入补齐远距光电实体选择。 */
    public static boolean tryManualRemoteVehicleLock(org.ywzj.vehicle.vehicle.part.WeaponUnit station) {
        // 调用独立客户端选取逻辑，不新增本体方法注入点。
        return INSTANCE.tryManualRemoteVehicleLock(station);
    }

    /** 经既有火控 Tick 注入刷新近远表示，保留原服务端实体 ID。 */
    public static void refreshWeaponTarget(org.ywzj.vehicle.vehicle.part.WeaponUnit station) {
        // 调用物理侧锁定引用维护；服务端锁的对象始终是真实实体。
        INSTANCE.refreshWeaponTarget(station);
    }

    /** 区分具有实时几何的 RVP 显示代理与本体的简化雷达广播克隆。 */
    public static boolean isRemoteVehicleTargetProxy(net.minecraft.world.entity.Entity target) {
        // 调用物理侧代理身份检查，公共几何代码不直接引用 ClientLevel。
        return INSTANCE.isRemoteVehicleTargetProxy(target);
    }

    /** 经安全桥读取服务端快照的离地高度，防止客户端未加载地形产生错误高度。 */
    public static double remoteVehicleTargetHeight(net.minecraft.world.entity.Entity target) {
        // 调用物理侧快照查询；专用服务端的 NaN 会让调用方保留权威地形检查。
        return INSTANCE.remoteVehicleTargetHeight(target);
    }

    public static double remoteRadarHeight(net.minecraft.world.entity.Entity target) {
        return INSTANCE.remoteRadarHeight(target);
    }

    public static void acceptRadarTargetHeights(org.ywzj.rvp.network.S2CRadarTargetHeights message) {
        INSTANCE.acceptRadarTargetHeights(message);
    }

    public static void acceptRadarOcclusion(org.ywzj.rvp.network.S2CRadarOcclusion message) {
        INSTANCE.acceptRadarOcclusion(message);
    }

    public static void acceptApsHud(org.ywzj.rvp.network.S2CApsHudSync message) {
        // 按物理端分派本车 APS 快照。
        INSTANCE.acceptApsHud(message);
    }

    /** 经双端安全桥转交载具鼠标输入，Mixin 不直接加载任何纯客户端类型。 */
    public static boolean handleVehiclePlayerTurn(double yawInput, double pitchInput) {
        // 调用按物理端选择的输入实现；专用服务端不消费输入。
        return INSTANCE.handleVehiclePlayerTurn(yawInput, pitchInput);
    }

    /** 经双端安全桥转交焦点切换，既有 Mixin 不直接引用客户端选点服务。 */
    public static void onFocusLockChanged(org.ywzj.vehicle.vehicle.part.WeaponUnit station) {
        // 调用物理侧实现，专用服务端不会加载相机、射线或 DH 类型。
        INSTANCE.onFocusLockChanged(station);
    }

    /** 既有客户端视角注入仅转交基础值，不向共享桥引入客户端视角枚举或相机类型。 */
    public static void beforeVehicleViewChange(boolean toScope, boolean toOperator) {
        // 调用物理侧实现，服务端不加载玩家相机或视角复位逻辑。
        INSTANCE.beforeVehicleViewChange(toScope, toOperator);
    }

    /** 经双端安全桥接收虚拟目标，公共网络类不加载客户端状态缓存。 */
    public static void acceptVirtualMissileTargets(org.ywzj.rvp.network.S2CVirtualMissileTargets message) {
        // 调用物理侧实现；专用服务端保持空操作。
        INSTANCE.acceptVirtualMissileTargets(message);
    }

    /** 经安全桥读取客户端远程实体；服务端不会加载 LocalVehiclePlayer。 */
    @org.jetbrains.annotations.Nullable
    public static net.minecraft.world.entity.Entity resolveRemoteRadarTarget(int entityId) {
        // 调用物理侧目标解析器，专用服务端返回 null。
        return INSTANCE.resolveRemoteRadarTarget(entityId);
    }

    /** 经双端安全桥转交载具声音消息，公共网络类不直接引用客户端声音类型。 */
    public static void acceptVehicleSound(org.ywzj.rvp.network.S2CVehicleSound message) {
        // 调用按物理端选择的实现；专用服务端为空操作。
        INSTANCE.acceptVehicleSound(message);
    }

    /** 转交已确认的客户端装填完成事件，避免双端武器直接载入音频类。 */
    public static void playVehicleReloadSound(org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon<?> weapon) {
        INSTANCE.playVehicleReloadSound(weapon);
    }

    /** 经双端安全桥转交小口径弹体声音消息，不让公共网络类加载客户端声音类型。 */
    public static void acceptSmallCaliberSound(org.ywzj.rvp.network.S2CSmallCaliberSound message) {
        // 调用按物理端选择的实现；服务端为空操作。
        INSTANCE.acceptSmallCaliberSound(message);
    }

    /** 经双端安全桥消费命中火花，避免公共网络类引用客户端粒子类型。 */
    public static void acceptVehicleImpactSparks(org.ywzj.rvp.network.S2CVehicleImpactSparks message) {
        // 调用物理侧实现；客户端创建粒子，服务端为空操作。
        INSTANCE.acceptVehicleImpactSparks(message);
    }

    /** 经双端安全桥转交饰品烟花事件，公共网络类不加载客户端烟花实体。 */
    public static void acceptOrnamentFirework(org.ywzj.rvp.network.S2COrnamentFirework message) {
        // 调用物理侧实现；客户端生成烟花视觉，服务端为空操作。
        INSTANCE.acceptOrnamentFirework(message);
    }

    /** 经双端安全桥转交击毁快照，公共网络代码不引用客户端状态类。 */
    public static void acceptWreckDestructionState(org.ywzj.rvp.network.S2CWreckDestructionState message) {
        // 调用按物理端选择的实现，专用服务端保持 NOOP。
        INSTANCE.acceptWreckDestructionState(message);
    }

    /** 只向客户端转发视觉采样预算，公共实体不加载客户端类。 */
    public static int trailSamples(int source, net.minecraft.world.phys.Vec3 pos,
                             net.minecraft.core.particles.ParticleOptions type, boolean custom, int count) {
        return INSTANCE.trailSamples(source, pos, type, custom, count);
    }

    public static void tickParticleProjectile(RVP_BaseBullet projectile) {
        INSTANCE.tickParticleProjectile(projectile);
    }

    /** 经双端安全桥保留击毁载具的水面气泡，避免客户端 Mixin 直接引用本体客户端粒子类。 */
    public static void preserveDestroyedVehicleWaterBubbles(AbstractVehicle vehicle) {
        INSTANCE.preserveDestroyedVehicleWaterBubbles(vehicle);
    }

    /** 经双端安全桥查询是否替换本体地面残骸余火声；服务端实现恒为 false。 */
    public static boolean shouldSuppressDestroyedVehicleBurning(AbstractVehicle vehicle) {
        return INSTANCE.shouldSuppressDestroyedVehicleBurning(vehicle);
    }

    /** 经物理侧桥请求打开终端，公共物品类不会加载客户端 Screen。 */
    public static void openFireSupportTerminal() {
        INSTANCE.openFireSupportTerminal();
    }

    /** 经双端安全桥查询 profile 生命周期，公共物品类不直接引用客户端状态。 */
    public static boolean isFireSupportProfileAvailable(ResourceLocation profileId) {
        return INSTANCE.isFireSupportProfileAvailable(profileId);
    }

    /**
     * 经双端安全桥生成一个"可指定渲染尺寸"的粒子（尾迹用）。
     * 服务端为 NOOP——粒子是纯客户端表现，公共弹体类不引用客户端粒子类。
     */
    public static void addScaledParticle(net.minecraft.core.particles.ParticleOptions options,
                                         double x, double y, double z, float scale) {
        INSTANCE.addScaledParticle(options, x, y, z, scale);
    }

    /**
     * 经双端安全桥生成 MCHR 风格尾迹烟团（尺寸倍率可配）。
     * 服务端为 NOOP——粒子是纯客户端表现。
     */
    public static void addTrailSmokeParticle(double x, double y, double z, float sizeScale) {
        INSTANCE.addTrailSmokeParticle(x, y, z, sizeScale);
    }

    /**
     * 经双端安全桥生成 HBM 风格火箭尾焰尾迹粒子（先火后烟膨胀柱）。
     * holdTicks 为距发动机燃尽的 tick 数（凝结云保持期绑定燃烧期）。
     * 服务端为 NOOP——粒子是纯客户端表现。
     */
    public static void addRocketFlameTrailParticle(double x, double y, double z,
                                                   double mx, double my, double mz, float sizeScale,
                                                   int holdTicks, int holdMinTicks, int fadeTicks,
                                                   int fadeRandomTicks, float alphaHoldRatio) {
        INSTANCE.addRocketFlameTrailParticle(x, y, z, mx, my, mz, sizeScale, holdTicks,
                holdMinTicks, fadeTicks, fadeRandomTicks, alphaHoldRatio);
    }

    /**
     * 经双端安全桥生成 HBM 风格液氧煤油黑烟尾焰粒子（技术储备款）。
     * 服务端为 NOOP——粒子是纯客户端表现。
     */
    public static void addKeroseneBlackSmokeTrailParticle(double x, double y, double z,
                                                          double mx, double my, double mz, float sizeScale) {
        INSTANCE.addKeroseneBlackSmokeTrailParticle(x, y, z, mx, my, mz, sizeScale);
    }

    /**
     * 经双端安全桥生成 HBM 风格发射地面烟浪粒子（贴地横向冲刷灰烟）。
     * 服务端为 NOOP——粒子是纯客户端表现。
     */
    public static void addLaunchWashParticle(double x, double y, double z, float sizeScale) {
        INSTANCE.addLaunchWashParticle(x, y, z, sizeScale);
    }

    /** 经双端安全桥登记世界尾迹；服务端不引用任何屏幕渲染实现。 */
    public static void addRocketVolumeTrail(RVP_BaseBullet projectile, net.minecraft.world.phys.Vec3 position,
            net.minecraft.world.phys.Vec3 exhaust, float scale, int remainingBurnTicks) {
        // 调用按物理端选择的实现，专用服务端为空操作。
        INSTANCE.addRocketVolumeTrail(projectile, position, exhaust, scale, remainingBurnTicks);
    }

    /** 经双端安全桥登记新的体积烟浪，冷发射阶段也可复用。 */
    public static void addRocketVolumeWash(RVP_BaseBullet projectile, net.minecraft.world.phys.Vec3 position, float scale) {
        // 调用按物理端选择的实现，避免公共弹体加载纯客户端渲染类型。
        INSTANCE.addRocketVolumeWash(projectile, position, scale);
    }

    /**
     * 经双端安全桥查询 HITL 粒子屏蔽（TV 导弹视角下屏蔽导弹自身尾焰/烟浪）。
     * 服务端 NOOP 恒 false——粒子生成只发生在客户端。
     */
    public static boolean shouldSuppressTrailParticleNearHitlMissile(double x, double y, double z) {
        return INSTANCE.shouldSuppressTrailParticleNearHitlMissile(x, y, z);
    }

    /**
     * 经双端安全桥生成一枚热诱弹（flare）拖尾烟粒子。
     * 服务端为 NOOP——粒子是纯客户端表现，公共实体类不引用客户端粒子类。
     */
    public static void addFlareTrailSmokeParticle(double x, double y, double z, float sizeScale) {
        INSTANCE.addFlareTrailSmokeParticle(x, y, z, sizeScale);
    }

    /** 读取按镜头距离分档的热诱弹/箔条粒子密度。 */
    public static float countermeasureParticleDensity(double x, double y, double z) {
        return INSTANCE.countermeasureParticleDensity(x, y, z);
    }

    /**
     * 经双端安全桥查询本地操作者是否开镜（eo_ccip 锚定方向判定用）。
     * 服务端 NOOP 恒 false ⇒ 服务端行为与改动前完全一致。
     */
    public static boolean isLocalOperatorInScopeView() {
        return INSTANCE.isLocalOperatorInScopeView();
    }

    /** 调用客户端 TV 引爆显示，专服无需加载界面。 */
    public static void onHitlDetonation(int missileId) {
        INSTANCE.onHitlDetonation(missileId);
    }

    /** 专用服务端空实现。 */
    private static final class NoopClientActions implements RVP_IClientActions {
        @Override
        public void onHitlDetonation(int missileId) { }

        @Override
        public net.minecraft.world.entity.Entity findInfraredTarget(
                org.ywzj.vehicle.vehicle.part.WeaponUnit station, float halfAngle) { return null; }

        @Override
        public boolean tryManualRemoteVehicleLock(org.ywzj.vehicle.vehicle.part.WeaponUnit station) { return false; }

        @Override
        public void refreshWeaponTarget(org.ywzj.vehicle.vehicle.part.WeaponUnit station) {
            // 专用服务端不维护客户端显示对象。
        }

        @Override
        public boolean isRemoteVehicleTargetProxy(net.minecraft.world.entity.Entity target) { return false; }

        @Override
        public double remoteVehicleTargetHeight(net.minecraft.world.entity.Entity target) { return Double.NaN; }

        @Override
        public void onFocusLockChanged(org.ywzj.vehicle.vehicle.part.WeaponUnit station) {
            // 专用服务端没有本地观瞄选点。
        }

        @Override
        public void beforeVehicleViewChange(boolean toScope, boolean toOperator) {
            // 专用服务端没有本地玩家相机。
        }

        @Override
        public boolean handleVehiclePlayerTurn(double yawInput, double pitchInput) {
            // 专用服务端没有本地鼠标、焦点观瞄或电视导弹画面。
            return false;
        }

        @Override
        public void acceptVirtualMissileTargets(org.ywzj.rvp.network.S2CVirtualMissileTargets message) {
            // 专用服务端不维护客户端雷达表示。
        }

        @Override
        public net.minecraft.world.entity.Entity resolveRemoteRadarTarget(int entityId) { return null; }

        @Override
        public void acceptVehicleSound(org.ywzj.rvp.network.S2CVehicleSound message) {
            // 专用服务端不播放客户端声音。
        }

        @Override
        public void playVehicleReloadSound(org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon<?> weapon) {
            // 专用服务端只管理装填状态。
        }

        /** 专用服务端不保存客户端体积烟。 */
        @Override
        public void addRocketVolumeTrail(RVP_BaseBullet projectile, net.minecraft.world.phys.Vec3 position,
                net.minecraft.world.phys.Vec3 exhaust, float scale, int remainingBurnTicks) { }

        /** 专用服务端不生成体积贴地烟浪。 */
        @Override
        public void addRocketVolumeWash(RVP_BaseBullet projectile, net.minecraft.world.phys.Vec3 position, float scale) { }

        @Override
        public void acceptSmallCaliberSound(org.ywzj.rvp.network.S2CSmallCaliberSound message) {
            // 专用服务端不播放客户端声音。
        }

        @Override
        public void acceptVehicleImpactSparks(org.ywzj.rvp.network.S2CVehicleImpactSparks message) {
            // 专用服务端不渲染火花。
        }

        @Override
        public void acceptOrnamentFirework(org.ywzj.rvp.network.S2COrnamentFirework message) {
            // 专用服务端不生成烟花视觉。
        }
        @Override
        public void acceptWreckDestructionState(org.ywzj.rvp.network.S2CWreckDestructionState message) {
            // 专用服务端不持有客户端效果状态。
        }

        @Override
        public void tickParticleProjectile(RVP_BaseBullet projectile) {
            // 服务端不生成客户端粒子。
        }

        @Override
        public void preserveDestroyedVehicleWaterBubbles(AbstractVehicle vehicle) {
            // 服务端不执行击毁载具的客户端粒子 Tick。
        }

        @Override
        public boolean shouldSuppressDestroyedVehicleBurning(AbstractVehicle vehicle) {
            // 服务端不替换客户端余火声。
            return false;
        }

        @Override
        public void openFireSupportTerminal() {
            // 专用服务端没有界面；阶段 D 的真实客户端实现不会进入此分支。
        }

        @Override
        public boolean isFireSupportProfileAvailable(ResourceLocation profileId) {
            // 服务端不负责客户端显示；公共物品名称在服务端不应被标成失效。
            return true;
        }

        @Override
        public void addScaledParticle(net.minecraft.core.particles.ParticleOptions options,
                                      double x, double y, double z, float scale) {
            // 服务端无粒子渲染管线，粒子由各客户端自行生成（尾迹只在客户端 tick 中产生）。
        }

        @Override
        public void addTrailSmokeParticle(double x, double y, double z, float sizeScale) {
            // 同上：尾迹烟团是纯客户端表现。
        }

        @Override
        public void addRocketFlameTrailParticle(double x, double y, double z,
                                                double mx, double my, double mz, float sizeScale,
                                                int holdTicks, int holdMinTicks, int fadeTicks,
                                                int fadeRandomTicks, float alphaHoldRatio) {
            // 服务端无粒子渲染管线，火箭尾焰尾迹只在客户端实体 Tick 中产生。
        }

        @Override
        public void addKeroseneBlackSmokeTrailParticle(double x, double y, double z,
                                                       double mx, double my, double mz, float sizeScale) {
            // 同上：黑烟尾焰尾迹只在客户端实体 Tick 中产生。
        }

        @Override
        public void addLaunchWashParticle(double x, double y, double z, float sizeScale) {
            // 同上：发射地面烟浪是纯客户端表现。
        }

        @Override
        public boolean shouldSuppressTrailParticleNearHitlMissile(double x, double y, double z) {
            // 服务端不产生客户端粒子，屏蔽判定恒 false。
            return false;
        }

        @Override
        public void addFlareTrailSmokeParticle(double x, double y, double z, float sizeScale) {
            // 服务端不产生客户端粒子，热诱弹拖尾烟只在客户端实体 tick 中生成。
        }

        @Override
        public boolean isLocalOperatorInScopeView() {
            // 专用服务端没有本地玩家视角概念，恒 false ⇒ 不启用 eo_ccip 开镜锚定。
            return false;
        }
    }
}

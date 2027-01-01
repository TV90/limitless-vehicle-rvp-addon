package org.ywzj.rvp.network;

import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.simple.SimpleChannel;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.drive.RVP_DriveServer;
import org.ywzj.rvp.drive.RVP_DriveLink;
import org.ywzj.rvp.drive.RVP_DriveKeys;
import org.ywzj.rvp.drive.RVP_DriveWire;
import org.ywzj.rvp.countermeasure.network.C2SFireCountermeasure;
import org.ywzj.rvp.countermeasure.network.S2CCountermeasureHudSync;
import org.ywzj.rvp.maintenance.network.C2SSetRepairOrder;
import org.ywzj.rvp.maintenance.network.C2SUseMaintenance;
import org.ywzj.rvp.maintenance.network.S2CMaintenanceSync;
import org.ywzj.rvp.network.remotevisibility.S2CRemoteAmmoEntitySnapshot;
import org.ywzj.rvp.network.remotevisibility.S2CRemoteAmmoVisualSnapshot;
import org.ywzj.rvp.network.remotevisibility.S2CRemoteVehicleVisualSnapshot;
import org.ywzj.rvp.network.visual.S2CVisualEffectEvent;
import org.ywzj.rvp.network.firesupport.C2SRequestFireSupport;
import org.ywzj.rvp.network.firesupport.C2SRequestFireSupportCeaseFire;
import org.ywzj.rvp.network.firesupport.C2SSavePodFireSupportSelection;
import org.ywzj.rvp.network.firesupport.S2CPodFireSupportSelection;
import org.ywzj.rvp.network.firesupport.S2CFireSupportMissionUpdate;
import org.ywzj.rvp.network.firesupport.S2CFireSupportProfileSnapshot;
import org.ywzj.rvp.network.firesupport.S2CFireSupportRequestResult;
import org.ywzj.rvp.network.gunner.S2CGunnerProfileSnapshot;

public class RVP_Network {
    /** 协议 19：新增服务端 Gunner Profile ID 快照，用于数据驱动生成物品变体。 */
    
    /** 协议 20：新增 S2CBoneDamageProgress（全模块累计化配套：骨→累计伤害，面板虚拟血量）；旧客户端无法连新服。 */
    /** 协议 21：失效表新增 BARREL_DAMAGED（炮管受损档进失效表：可快修/队列/持久化）；旧客户端无法连新服。 */
    /** 协议 25：视觉碎片事件新增方向圆锥半角参数；旧客户端无法连新服。 */
    /** 协议 26：新增 C2SHeliDockToggle（直升机着舰 P 键）+ S2CHeliDockState（着舰/接管控制锁定同步）；旧客户端无法连新服。 */
    /** 协议 27：新增地面载具击毁分支及权威殉燃时间表；双端必须一同更新。 */
    /** 协议 28：新增载具表面命中火花消息；双端必须一同更新。 */
    /** 协议 29：命中火星消息增加入射方向，用于按装甲面采样飞溅；双端必须一同更新。 */
    /** 协议 30：通用视觉事件增加可选的八方向冲击波形状；双端必须一同更新。 */
    /** 协议 31：新增 S2CDamageNumber（生物头顶伤害飘字）；旧客户端无法连新服。 */
    /** 协议 32：新增小口径划空与方块命中声音消息；客户端和服务端须同时更新。 */
    /** 协议 33：新增不依赖实体追踪的导弹与殉燃声音消息；客户端和服务端须同时更新。 */
    /** 协议 34：殉燃弹药爆响改为客户端本地跟随播放（移除 AMMO_POPS 与截止时刻）；发射声改为客户端本地优先，只向未追踪载具的玩家补发；双端必须一同更新。 */
    /** 协议 35：新增母车辅助载具候选选择请求和权威状态同步。 */
    /** 协议 36：显式配置的 HITL 远程观察窗口、区块、心跳及导弹 spawn 标志。 */
    /** 协议 42：两侧分支分别新增虚拟中段雷达目标/实体交接，以及方向机两档回转限制。 */
    /** 协议 44：HITL 链路包增加权威锁点、OBB 身份及 DIRCM 禁锁剩余时间。 */
    /** 协议 45：新增每玩家客户端视距上报，导弹与载具近远交接随各自客户端设置动态变化。 */
    /** 协议 46：合并虚拟弹/动态视距消息与权威电视锁定状态，双端须一同更新。 */
    /** 协议 47：视距上报附带客户端扩展请求，载具快照下发服务端实际视距与许可。 */
    /** 协议 49：新增 S2CRotaryFlightModeSync（直升机三态同步，动作条状态图标）；双端须一同更新。 */
    /** 协议 50：新增 RVP 弹药实体克隆快照，脱离本体 ServerBroadcastEntities；双端须一同更新。 */
    /** 协议 52：合并维修顺序请求与残件挂架快照；客户端和专用服务端同时更新。 */
    /** 协议 53：追加当前 TV 操作者的高精度镜头姿态，客户端和专用服务端同时更新。 */
    /** 协议 58：同步运行期图像识别公式，保证实际锁定和 HUD 采用同一个表达式。 */
    /** 协议 59：普通远程弹体 NBT 增加显示飞行进度和一级燃尽刻，客户端与服务端须同版。 */
    /** 协议 62：移除独立观瞄站消息、追加凝固汽油弹火场快照；客户端和服务端须同时更新。 */
    /** 协议 63：命中展板区分持续燃烧伤害。 */
    /** 协议 66：有数据链限额的武器新增部件同步字段，双端必须使用相同的字段顺序。 */
    /** 协议 67 同步 APS 补给暂停原因，客户端和服务端须同版。 */
    /** 协议 68 增加同机驾驶测试授权和与 UDP 共用序号的主路输入。 */
    /** 协议 70 用零端口和正时间戳签发独立增强 TCP 驾驶授权。 */
    /** 协议 71 追加 ATV 图鉴请求和服务端装订快照。 */
    /** 协议 72 新增 APS 总开关请求与状态同步（本体雷达键联动 APS、反辐射 HUD 识别 APS 辐射源）。 */
    /** 协议 73 新增部署式车载无人机主动 ECM 干扰状态同步（客户端倒计时与雪花滤镜）。 */
    /** 协议 74 新增饰品烟花战果事件（车载击杀/撞击/拦截触发客户端原版小烟花）；双端须一同更新。 */
    /** 协议 75 增加独立玩家通路协商和自车关系确认。 */
    /** 协议 77 协商驾驶上行，并为一次性驾驶操作提供可靠补交和确认。 */
    /** 协议 78 的可靠驾驶确认增加自车运动调速信号。 */
    /** 协议 79 的正式驾驶通路在登录时交换临时公钥，允许离线服使用明文游戏连接。 */
    /** 协议 80 增加同车同刻的可靠悬挂合包。 */
    /** 协议 84：新增 S2CRadarOcclusion（本车各雷达当前被方块遮挡的目标名单）；旧客户端无法连新服。 */
    /** 协议 85 允许每名接收者最多 16 个只读观察关系，原上限为 3。 */
    /** 协议 86 增加母车炮兵地图请求与火控快照，双端同步更新。 */
    /** 协议 87 增加雷达车操作和母车防空状态，双端同步更新。 */
    /** 协议 89 在远距载具快照中同步多选槽的选中序号，客户端与服务端须一同更新。 */
    /** 协议 90 将母车解算移到客户端，双方同步升级角度指令和姿态快照。 */
    /** 协议 91 为雷达目标样本增加朝向和开舱状态，拒绝仍用默认姿态判定的旧端。 */
    private static final String PROTOCOL = "91";

    public static final SimpleChannel CHANNEL = NetworkRegistry.ChannelBuilder
            .named(ResourceLocation.fromNamespaceAndPath(RVP_MOD.MOD_ID, "main"))
            .networkProtocolVersion(() -> PROTOCOL)
            .clientAcceptedVersions(PROTOCOL::equals)
            .serverAcceptedVersions(PROTOCOL::equals)
            .simpleChannel();
    private static boolean initialized;

    public static void init() {
        if (initialized) {
            return;
        }
        initialized = true;
        // 消息编号 0、1 不再分配，其余消息沿用原编号。
        int id = 2;
        // 服务端权威的 HITL 观察会话；消息处理均在主线程并明确传输方向。
        CHANNEL.messageBuilder(org.ywzj.rvp.network.hitl.S2CHitlRemoteView.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(org.ywzj.rvp.network.hitl.S2CHitlRemoteView::encode)
                .decoder(org.ywzj.rvp.network.hitl.S2CHitlRemoteView::decode)
                .consumerMainThread(org.ywzj.rvp.network.hitl.S2CHitlRemoteView::handle).add();
        CHANNEL.messageBuilder(org.ywzj.rvp.network.hitl.S2CHitlRemoteChunk.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(org.ywzj.rvp.network.hitl.S2CHitlRemoteChunk::encode)
                .decoder(org.ywzj.rvp.network.hitl.S2CHitlRemoteChunk::decode)
                .consumerMainThread(org.ywzj.rvp.network.hitl.S2CHitlRemoteChunk::handle).add();
        CHANNEL.messageBuilder(org.ywzj.rvp.network.hitl.C2SHitlRemoteHeartbeat.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(org.ywzj.rvp.network.hitl.C2SHitlRemoteHeartbeat::encode)
                .decoder(org.ywzj.rvp.network.hitl.C2SHitlRemoteHeartbeat::decode)
                .consumerMainThread(org.ywzj.rvp.network.hitl.C2SHitlRemoteHeartbeat::handle).add();
        CHANNEL.messageBuilder(C2SSetGPSTarget.class, id++)
                .encoder(C2SSetGPSTarget::encode)
                .decoder(C2SSetGPSTarget::decode)
                .consumerMainThread(C2SSetGPSTarget::handle)
                .add();
        CHANNEL.messageBuilder(S2CGPSStateSync.class, id++)
                .encoder(S2CGPSStateSync::encode)
                .decoder(S2CGPSStateSync::decode)
                .consumerMainThread(S2CGPSStateSync::handle)
                .add();
        CHANNEL.messageBuilder(S2CEnterHitlView.class, id++)
                .encoder(S2CEnterHitlView::encode)
                .decoder(S2CEnterHitlView::decode)
                .consumerMainThread(S2CEnterHitlView::handle)
                .add();
        CHANNEL.messageBuilder(C2SHitlSteeringInput.class, id++)
                .encoder(C2SHitlSteeringInput::encode)
                .decoder(C2SHitlSteeringInput::decode)
                .consumerMainThread(C2SHitlSteeringInput::handle)
                .add();
        CHANNEL.messageBuilder(C2SHitlDesignate.class, id++)
                .encoder(C2SHitlDesignate::encode)
                .decoder(C2SHitlDesignate::decode)
                .consumerMainThread(C2SHitlDesignate::handle)
                .add();
        CHANNEL.messageBuilder(C2SExitHitlView.class, id++)
                .encoder(C2SExitHitlView::encode)
                .decoder(C2SExitHitlView::decode)
                .consumerMainThread(C2SExitHitlView::handle)
                .add();
        CHANNEL.messageBuilder(C2SHitlDetonate.class, id++)
                .encoder(C2SHitlDetonate::encode)
                .decoder(C2SHitlDetonate::decode)
                .consumerMainThread(C2SHitlDetonate::handle)
                .add();
        CHANNEL.messageBuilder(S2CHitlLinkState.class, id++)
                .encoder(S2CHitlLinkState::encode)
                .decoder(S2CHitlLinkState::decode)
                .consumerMainThread(S2CHitlLinkState::handle)
                .add();
        CHANNEL.messageBuilder(C2SSetAirburstRange.class, id++)
                .encoder(C2SSetAirburstRange::encode)
                .decoder(C2SSetAirburstRange::decode)
                .consumerMainThread(C2SSetAirburstRange::handle)
                .add();
        CHANNEL.messageBuilder(C2SSelectModdingSubWeapon.class, id++)
                .encoder(C2SSelectModdingSubWeapon::encode)
                .decoder(C2SSelectModdingSubWeapon::decode)
                .consumerMainThread(C2SSelectModdingSubWeapon::handle)
                .add();
        // 辅助载具状态请求：验证母车实体 UUID 后返回服务端选项、冷却和部署锁。
        CHANNEL.messageBuilder(C2SRequestDeployableUavState.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SRequestDeployableUavState::encode)
                .decoder(C2SRequestDeployableUavState::decode)
                .consumerMainThread(C2SRequestDeployableUavState::handle)
                .add();
        // 辅助载具候选选择：服务端校验工具、停车门、冷却、租约与候选 ID。
        CHANNEL.messageBuilder(C2SSelectDeployableUavOption.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SSelectDeployableUavOption::encode)
                .decoder(C2SSelectDeployableUavOption::decode)
                .consumerMainThread(C2SSelectDeployableUavOption::handle)
                .add();
        CHANNEL.messageBuilder(C2SDeployDeployableUav.class, id++)
                .encoder(C2SDeployDeployableUav::encode)
                .decoder(C2SDeployDeployableUav::decode)
                .consumerMainThread(C2SDeployDeployableUav::handle)
                .add();
        CHANNEL.messageBuilder(C2SSwitchDeployableUav.class, id++)
                .encoder(C2SSwitchDeployableUav::encode)
                .decoder(C2SSwitchDeployableUav::decode)
                .consumerMainThread(C2SSwitchDeployableUav::handle)
                .add();
        CHANNEL.messageBuilder(C2SRequestExternalRadarLock.class, id++)
                .encoder(C2SRequestExternalRadarLock::encode)
                .decoder(C2SRequestExternalRadarLock::decode)
                .consumerMainThread(C2SRequestExternalRadarLock::handle)
                .add();
        CHANNEL.messageBuilder(C2SIrSeekerArmed.class, id++)
                .encoder(C2SIrSeekerArmed::encode)
                .decoder(C2SIrSeekerArmed::decode)
                .consumerMainThread(C2SIrSeekerArmed::handle)
                .add();
        CHANNEL.messageBuilder(C2SClearExternalRadarLock.class, id++)
                .encoder(C2SClearExternalRadarLock::encode)
                .decoder(C2SClearExternalRadarLock::decode)
                .consumerMainThread(C2SClearExternalRadarLock::handle)
                .add();
        CHANNEL.messageBuilder(S2CBulletVehicleHitDebug.class, id++)
                .encoder(S2CBulletVehicleHitDebug::encode)
                .decoder(S2CBulletVehicleHitDebug::decode)
                .consumerMainThread(S2CBulletVehicleHitDebug::handle)
                .add();
        CHANNEL.messageBuilder(S2CBoneModuleState.class, id++)
                .encoder(S2CBoneModuleState::encode)
                .decoder(S2CBoneModuleState::decode)
                .consumerMainThread(S2CBoneModuleState::handle)
                .add();
        CHANNEL.messageBuilder(C2SUseMaintenance.class, id++)
                .encoder(C2SUseMaintenance::encode)
                .decoder(C2SUseMaintenance::decode)
                .consumerMainThread(C2SUseMaintenance::handle)
                .add();
        CHANNEL.messageBuilder(S2CMaintenanceSync.class, id++)
                .encoder(S2CMaintenanceSync::encode)
                .decoder(S2CMaintenanceSync::decode)
                .consumerMainThread(S2CMaintenanceSync::handle)
                .add();
        CHANNEL.messageBuilder(C2SSaclosDesignation.class, id++)
                .encoder(C2SSaclosDesignation::encode)
                .decoder(C2SSaclosDesignation::decode)
                .consumerMainThread(C2SSaclosDesignation::handle)
                .add();
        CHANNEL.messageBuilder(C2SSetArmPreselect.class, id++)
                .encoder(C2SSetArmPreselect::encode)
                .decoder(C2SSetArmPreselect::decode)
                .consumerMainThread(C2SSetArmPreselect::handle)
                .add();
        CHANNEL.messageBuilder(S2CApsHudSync.class, id++)
                .encoder(S2CApsHudSync::encode)
                .decoder(S2CApsHudSync::decode)
                .consumerMainThread(S2CApsHudSync::handle)
                .add();
        CHANNEL.messageBuilder(S2CApsFlameLink.class, id++)
                .encoder(S2CApsFlameLink::encode)
                .decoder(S2CApsFlameLink::decode)
                .consumerMainThread(S2CApsFlameLink::handle)
                .add();
        CHANNEL.messageBuilder(S2CDircmHudSync.class, id++)
                .encoder(S2CDircmHudSync::encode)
                .decoder(S2CDircmHudSync::decode)
                .consumerMainThread(S2CDircmHudSync::handle)
                .add();
        CHANNEL.messageBuilder(S2CEcmHudSync.class, id++)
                .encoder(S2CEcmHudSync::encode)
                .decoder(S2CEcmHudSync::decode)
                .consumerMainThread(S2CEcmHudSync::handle)
                .add();
        CHANNEL.messageBuilder(S2CRemoteAmmoSnapshot.class, id++)
                .encoder(S2CRemoteAmmoSnapshot::encode)
                .decoder(S2CRemoteAmmoSnapshot::decode)
                .consumerMainThread(S2CRemoteAmmoSnapshot::handle)
                .add();
        CHANNEL.messageBuilder(S2CHbmMissileSnapshot.class, id++)
                .encoder(S2CHbmMissileSnapshot::encode)
                .decoder(S2CHbmMissileSnapshot::decode)
                .consumerMainThread(S2CHbmMissileSnapshot::handle)
                .add();
        CHANNEL.messageBuilder(S2CExternalRadarSnapshot.class, id++)
                .encoder(S2CExternalRadarSnapshot::encode)
                .decoder(S2CExternalRadarSnapshot::decode)
                .consumerMainThread(S2CExternalRadarSnapshot::handle)
                .add();
        CHANNEL.messageBuilder(S2CTacticalRevealSnapshot.class, id++)
                .encoder(S2CTacticalRevealSnapshot::encode)
                .decoder(S2CTacticalRevealSnapshot::decode)
                .consumerMainThread(S2CTacticalRevealSnapshot::handle)
                .add();
        CHANNEL.messageBuilder(S2CRemoteAmmoVisualSnapshot.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CRemoteAmmoVisualSnapshot::encode)
                .decoder(S2CRemoteAmmoVisualSnapshot::decode)
                .consumerMainThread(S2CRemoteAmmoVisualSnapshot::handle)
                .add();
        CHANNEL.messageBuilder(S2CRemoteVehicleVisualSnapshot.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CRemoteVehicleVisualSnapshot::encode)
                .decoder(S2CRemoteVehicleVisualSnapshot::decode)
                .consumerMainThread(S2CRemoteVehicleVisualSnapshot::handle)
                .add();
        CHANNEL.messageBuilder(S2CNuclearVisualEffect.class, id++)
                .encoder(S2CNuclearVisualEffect::encode)
                .decoder(S2CNuclearVisualEffect::decode)
                .consumerMainThread(S2CNuclearVisualEffect::handle)
                .add();
        CHANNEL.messageBuilder(S2CMarkedBlockSync.class, id++)
                .encoder(S2CMarkedBlockSync::encode)
                .decoder(S2CMarkedBlockSync::decode)
                .consumerMainThread(S2CMarkedBlockSync::handle)
                .add();
        CHANNEL.messageBuilder(C2SToggleUavLoiter.class, id++)
                .encoder(C2SToggleUavLoiter::encode)
                .decoder(C2SToggleUavLoiter::decode)
                .consumerMainThread(C2SToggleUavLoiter::handle)
                .add();
        CHANNEL.messageBuilder(C2SSetLoiterCenter.class, id++)
                .encoder(C2SSetLoiterCenter::encode)
                .decoder(C2SSetLoiterCenter::decode)
                .consumerMainThread(C2SSetLoiterCenter::handle)
                .add();
        CHANNEL.messageBuilder(S2CLoiterStateSync.class, id++)
                .encoder(S2CLoiterStateSync::encode)
                .decoder(S2CLoiterStateSync::decode)
                .consumerMainThread(S2CLoiterStateSync::handle)
                .add();
        CHANNEL.messageBuilder(S2CRotaryFlightModeSync.class, id++)
                .encoder(S2CRotaryFlightModeSync::encode)
                .decoder(S2CRotaryFlightModeSync::decode)
                .consumerMainThread(S2CRotaryFlightModeSync::handle)
                .add();
        CHANNEL.messageBuilder(C2SHeliDockToggle.class, id++)
                .encoder(C2SHeliDockToggle::encode)
                .decoder(C2SHeliDockToggle::decode)
                .consumerMainThread(C2SHeliDockToggle::handle)
                .add();
        CHANNEL.messageBuilder(S2CHeliDockState.class, id++)
                .encoder(S2CHeliDockState::encode)
                .decoder(S2CHeliDockState::decode)
                .consumerMainThread(S2CHeliDockState::handle)
                .add();
        CHANNEL.messageBuilder(S2CGunnerVehicleSync.class, id++)
                .encoder(S2CGunnerVehicleSync::encode)
                .decoder(S2CGunnerVehicleSync::decode)
                .consumerMainThread(S2CGunnerVehicleSync::handle)
                .add();
        CHANNEL.messageBuilder(C2SDebugSpawnVehicle.class, id++)
                .encoder(C2SDebugSpawnVehicle::encode)
                .decoder(C2SDebugSpawnVehicle::decode)
                .consumerMainThread(C2SDebugSpawnVehicle::handle)
                .add();
        CHANNEL.messageBuilder(S2CVehicleRvpConfig.class, id++)
                .encoder(S2CVehicleRvpConfig::encode)
                .decoder(S2CVehicleRvpConfig::decode)
                .consumerMainThread(S2CVehicleRvpConfig::handle)
                .add();
        CHANNEL.messageBuilder(C2SRadarPowerToggle.class, id++)
                .encoder(C2SRadarPowerToggle::encode)
                .decoder(C2SRadarPowerToggle::decode)
                .consumerMainThread(C2SRadarPowerToggle::handle)
                .add();
        CHANNEL.messageBuilder(S2CRvpHitIndicator.class, id++)
                .encoder(S2CRvpHitIndicator::encode)
                .decoder(S2CRvpHitIndicator::decode)
                .consumerMainThread(S2CRvpHitIndicator::handle)
                .add();
        CHANNEL.messageBuilder(S2CVisualEffectEvent.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CVisualEffectEvent::encode)
                .decoder(S2CVisualEffectEvent::decode)
                .consumerMainThread(S2CVisualEffectEvent::handle)
                .add();
        CHANNEL.messageBuilder(S2CMissileAirTargetImpactFragments.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CMissileAirTargetImpactFragments::encode)
                .decoder(S2CMissileAirTargetImpactFragments::decode)
                .consumerMainThread(S2CMissileAirTargetImpactFragments::handle)
                .add();
        CHANNEL.messageBuilder(C2SFireCountermeasure.class, id++)
                .encoder(C2SFireCountermeasure::encode)
                .decoder(C2SFireCountermeasure::decode)
                .consumerMainThread(C2SFireCountermeasure::handle)
                .add();
        CHANNEL.messageBuilder(C2SFireEcm.class, id++)
                .encoder(C2SFireEcm::encode)
                .decoder(C2SFireEcm::decode)
                .consumerMainThread(C2SFireEcm::handle)
                .add();
        CHANNEL.messageBuilder(S2CEcmActiveHudSync.class, id++)
                .encoder(S2CEcmActiveHudSync::encode)
                .decoder(S2CEcmActiveHudSync::decode)
                .consumerMainThread(S2CEcmActiveHudSync::handle)
                .add();
        CHANNEL.messageBuilder(S2CEcmFakeLock.class, id++)
                .encoder(S2CEcmFakeLock::encode)
                .decoder(S2CEcmFakeLock::decode)
                .consumerMainThread(S2CEcmFakeLock::handle)
                .add();
        CHANNEL.messageBuilder(S2CCountermeasureHudSync.class, id++)
                .encoder(S2CCountermeasureHudSync::encode)
                .decoder(S2CCountermeasureHudSync::decode)
                .consumerMainThread(S2CCountermeasureHudSync::handle)
                .add();
        CHANNEL.messageBuilder(S2CMissileTrackAlert.class, id++)
                .encoder(S2CMissileTrackAlert::encode)
                .decoder(S2CMissileTrackAlert::decode)
                .consumerMainThread(S2CMissileTrackAlert::handle)
                .add();
        CHANNEL.messageBuilder(S2CRvpWarn.class, id++)
                .encoder(S2CRvpWarn::encode)
                .decoder(S2CRvpWarn::decode)
                .consumerMainThread(S2CRvpWarn::handle)
                .add();
        CHANNEL.messageBuilder(S2CEcmDebug.class, id++)
                .encoder(S2CEcmDebug::encode)
                .decoder(S2CEcmDebug::decode)
                .consumerMainThread(S2CEcmDebug::handle)
                .add();
        // [RVP] 可变后掠翼手动切换（C2S）：状态权威在服务端 RVP_WingSweepState
        CHANNEL.messageBuilder(C2SWingSweepToggle.class, id++)
                .encoder(C2SWingSweepToggle::encode)
                .decoder(C2SWingSweepToggle::decode)
                .consumerMainThread(C2SWingSweepToggle::handle)
                .add();
        CHANNEL.messageBuilder(S2CFireSupportProfileSnapshot.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CFireSupportProfileSnapshot::encode)
                .decoder(S2CFireSupportProfileSnapshot::decode)
                .consumerMainThread(S2CFireSupportProfileSnapshot::handle)
                .add();
        CHANNEL.messageBuilder(C2SRequestFireSupport.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SRequestFireSupport::encode)
                .decoder(C2SRequestFireSupport::decode)
                .consumerMainThread(C2SRequestFireSupport::handle)
                .add();
        CHANNEL.messageBuilder(S2CFireSupportRequestResult.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CFireSupportRequestResult::encode)
                .decoder(S2CFireSupportRequestResult::decode)
                .consumerMainThread(S2CFireSupportRequestResult::handle)
                .add();
        CHANNEL.messageBuilder(S2CFireSupportMissionUpdate.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CFireSupportMissionUpdate::encode)
                .decoder(S2CFireSupportMissionUpdate::decode)
                .consumerMainThread(S2CFireSupportMissionUpdate::handle)
                .add();
        CHANNEL.messageBuilder(C2SRequestFireSupportCeaseFire.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SRequestFireSupportCeaseFire::encode)
                .decoder(C2SRequestFireSupportCeaseFire::decode)
                .consumerMainThread(C2SRequestFireSupportCeaseFire::handle)
                .add();
        // [RVP] 吊舱火力支援选择保存（C2S，2026-10-13 整合批）：战术地图吊舱工具上行
        CHANNEL.messageBuilder(C2SSavePodFireSupportSelection.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SSavePodFireSupportSelection::encode)
                .decoder(C2SSavePodFireSupportSelection::decode)
                .consumerMainThread(C2SSavePodFireSupportSelection::handle)
                .add();
        // [RVP] 吊舱火力支援选择同步（S2C，2026-10-13 整合批）：保存 ACK + 登录/reload 下发
        CHANNEL.messageBuilder(S2CPodFireSupportSelection.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CPodFireSupportSelection::encode)
                .decoder(S2CPodFireSupportSelection::decode)
                .consumerMainThread(S2CPodFireSupportSelection::handle)
                .add();
        // [RVP] 激光致盲（S2C）：客户端白色闪光滤镜
        CHANNEL.messageBuilder(S2CLaserBlind.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CLaserBlind::encode)
                .decoder(S2CLaserBlind::decode)
                .consumerMainThread(S2CLaserBlind::handle)
                .add();
        // [RVP] 观瞄视角状态上行（C2S）：进入/退出观瞄 + 心跳，出弹覆盖判定依据
        CHANNEL.messageBuilder(C2SScopeViewSync.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SScopeViewSync::encode)
                .decoder(C2SScopeViewSync::decode)
                .consumerMainThread(C2SScopeViewSync::handle)
                .add();
        // [RVP] 维修顺序上行（C2S，协议 16）：辅助设备面板编辑"爆反/辅助设备维修顺序"后即时同步，
        //       服务端按载具记入 RVP_RepairOrderTable；触发维修仍走快修工具既有链路
        CHANNEL.messageBuilder(C2SSetRepairOrder.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SSetRepairOrder::encode)
                .decoder(C2SSetRepairOrder::decode)
                .consumerMainThread(C2SSetRepairOrder::handle)
                .add();
        // [RVP] 引擎部件档位同步（S2C，协议 17）：受损/瘫痪档差分推送，辅助设备面板 ENGINE 栏目消费；
        //       瘫痪档另经 S2CBoneModuleState 失效广播（面板红框 / dev 维修队列）
        CHANNEL.messageBuilder(S2CEngineDamageState.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CEngineDamageState::encode)
                .decoder(S2CEngineDamageState::decode)
                .consumerMainThread(S2CEngineDamageState::handle)
                .add();
        // [RVP] 骨骼模块累计伤害进度（S2C，协议 20，全模块累计化配套）：差分推送骨→累计伤害，
        //       辅助设备面板显示各模块"虚拟血量"（阈值 − 已累计）
        CHANNEL.messageBuilder(S2CBoneDamageProgress.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CBoneDamageProgress::encode)
                .decoder(S2CBoneDamageProgress::decode)
                .consumerMainThread(S2CBoneDamageProgress::handle)
                .add();
        // [RVP] 部件战果通知（S2C，协议 17）：摧毁部件/重创发动机推送给射手本人，
        //       命中展板下方显示 60 tick 文案（"摧毁光电干扰机"/"重创发动机"等）
        CHANNEL.messageBuilder(S2CModuleHitNotify.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CModuleHitNotify::encode)
                .decoder(S2CModuleHitNotify::decode)
                .consumerMainThread(S2CModuleHitNotify::handle)
                .add();
        // [RVP] 雷达开关状态同步（S2C，协议 17）：服务端强制关闭/快修自动开机的结果
        //       推送到客户端镜像实体（本体 RadarUnit.on 不参与同步，客户端雷达页/HMD 读本地 isOn）
        CHANNEL.messageBuilder(S2CRadarPowerSync.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CRadarPowerSync::encode)
                .decoder(S2CRadarPowerSync::decode)
                .consumerMainThread(S2CRadarPowerSync::handle)
                .add();
        CHANNEL.messageBuilder(S2CGunnerProfileSnapshot.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CGunnerProfileSnapshot::encode)
                .decoder(S2CGunnerProfileSnapshot::decode)
                .consumerMainThread(S2CGunnerProfileSnapshot::handle)
                .add();
        // 调用本项目击毁快照编码/解码及安全桥处理器，只允许服务端向客户端发送。
        CHANNEL.messageBuilder(S2CWreckDestructionState.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CWreckDestructionState::encode)
                .decoder(S2CWreckDestructionState::decode)
                .consumerMainThread(S2CWreckDestructionState::handle)
                .add();
        // 注册服务端权威命中火花消息，客户端经安全桥创建纯视觉粒子。
        CHANNEL.messageBuilder(S2CVehicleImpactSparks.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CVehicleImpactSparks::encode)
                .decoder(S2CVehicleImpactSparks::decode)
                .consumerMainThread(S2CVehicleImpactSparks::handle)
                .add();
        // 生物头顶伤害飘字：服务端结算出实际掉血后单发推送，客户端纯视觉渲染。
        CHANNEL.messageBuilder(S2CDamageNumber.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CDamageNumber::encode)
                .decoder(S2CDamageNumber::decode)
                .consumerMainThread(S2CDamageNumber::handle)
                .add();
        // 注册服务端确认的小口径弹体声音消息，客户端经安全桥播放已有音频。
        CHANNEL.messageBuilder(S2CSmallCaliberSound.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CSmallCaliberSound::encode)
                .decoder(S2CSmallCaliberSound::decode)
                .consumerMainThread(S2CSmallCaliberSound::handle)
                .add();
        // 注册饰品烟花战果事件：服务端只发载具与饰品 ID，客户端按当前骨位生成原版烟花视觉。
        CHANNEL.messageBuilder(S2COrnamentFirework.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2COrnamentFirework::encode)
                .decoder(S2COrnamentFirework::decode)
                .consumerMainThread(S2COrnamentFirework::handle)
                .add();
        // 注册远距开火通知，客户端通过安全桥按声源坐标和本地 display 配置播放。
        CHANNEL.messageBuilder(S2CVehicleSound.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CVehicleSound::encode)
                .decoder(S2CVehicleSound::decode)
                .consumerMainThread(S2CVehicleSound::handle)
                .add();
        // 辅助载具状态同步：S2C 单向推送已校验的服务端权威快照。
        CHANNEL.messageBuilder(S2CDeployableUavState.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CDeployableUavState::encode)
                .decoder(S2CDeployableUavState::decode)
                .consumerMainThread(S2CDeployableUavState::handle)
                .add();
        // 当前乘员的辅助载具 HUD 身份；追加注册，保持既有消息 ID 顺序。
        CHANNEL.messageBuilder(S2CAuxiliaryHudContext.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CAuxiliaryHudContext::encode)
                .decoder(S2CAuxiliaryHudContext::decode)
                .consumerMainThread(S2CAuxiliaryHudContext::handle)
                .add();
        // 追加虚拟雷达目标消息，保持原有消息 ID 顺序，经安全桥分端消费。
        CHANNEL.messageBuilder(S2CVirtualMissileTargets.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CVirtualMissileTargets::encode)
                .decoder(S2CVirtualMissileTargets::decode)
                .consumerMainThread(S2CVirtualMissileTargets::handle)
                .add();

        // 虚拟弹独立视觉完整集合；公共端口保证专服注册时不加载客户端类。
        CHANNEL.messageBuilder(org.ywzj.rvp.network.remotevisibility.S2CVirtualMissileVisualSnapshot.class,
                        id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(org.ywzj.rvp.network.remotevisibility.S2CVirtualMissileVisualSnapshot::encode)
                .decoder(org.ywzj.rvp.network.remotevisibility.S2CVirtualMissileVisualSnapshot::decode)
                .consumerMainThread(org.ywzj.rvp.network.remotevisibility.S2CVirtualMissileVisualSnapshot::handle)
                .add();
        // 追加客户端视距消息，不改动既有消息编号；只允许客户端向服务器上报。
        CHANNEL.messageBuilder(org.ywzj.rvp.network.remotevisibility.C2SRemoteViewDistance.class,
                        id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(org.ywzj.rvp.network.remotevisibility.C2SRemoteViewDistance::encode)
                .decoder(org.ywzj.rvp.network.remotevisibility.C2SRemoteViewDistance::decode)
                .consumerMainThread(org.ywzj.rvp.network.remotevisibility.C2SRemoteViewDistance::handle)
                .add();
        // 注册 RVP 弹药实体克隆快照，避免复用本体载具超视距广播协议。
        CHANNEL.messageBuilder(S2CRemoteAmmoEntitySnapshot.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CRemoteAmmoEntitySnapshot::encode)
                .decoder(S2CRemoteAmmoEntitySnapshot::decode)
                .consumerMainThread(S2CRemoteAmmoEntitySnapshot::handle)
                .add();
        // 同步炮塔脱落时实际选中的挂架，晚加入的乘员也能恢复外观。
        CHANNEL.messageBuilder(S2CDetachedMounts.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CDetachedMounts::encode)
                .decoder(S2CDetachedMounts::decode)
                .consumerMainThread(S2CDetachedMounts::handle)
                .add();
        // 回传乘员共享的维修优先顺序；追加编号，保留已有消息顺序。
        CHANNEL.messageBuilder(org.ywzj.rvp.maintenance.network.S2CRepairOrder.class,
                        id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(org.ywzj.rvp.maintenance.network.S2CRepairOrder::encode)
                .decoder(org.ywzj.rvp.maintenance.network.S2CRepairOrder::decode)
                .consumerMainThread(org.ywzj.rvp.maintenance.network.S2CRepairOrder::handle).add();
        // 追加 TV 镜头高精度姿态，保留全部既有消息编号。
        CHANNEL.messageBuilder(S2CHitlCameraRotation.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CHitlCameraRotation::encode)
                .decoder(S2CHitlCameraRotation::decode)
                .consumerMainThread(S2CHitlCameraRotation::handle).add();
        CHANNEL.messageBuilder(C2SOpticalRequest.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SOpticalRequest::encode).decoder(C2SOpticalRequest::decode)
                .consumerMainThread(C2SOpticalRequest::handle).add();
        CHANNEL.messageBuilder(S2COpticalFeedback.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2COpticalFeedback::encode).decoder(S2COpticalFeedback::decode)
                .consumerMainThread(S2COpticalFeedback::handle).add();
        CHANNEL.messageBuilder(S2COpticalConfidenceFormula.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2COpticalConfidenceFormula::encode).decoder(S2COpticalConfidenceFormula::decode)
                .consumerMainThread(S2COpticalConfidenceFormula::handle).add();
        CHANNEL.messageBuilder(C2SLaserRangefinder.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SLaserRangefinder::encode).decoder(C2SLaserRangefinder::decode)
                .consumerMainThread(C2SLaserRangefinder::handle).add();
        CHANNEL.messageBuilder(S2CRadarTargetHeights.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CRadarTargetHeights::encode)
                .decoder(S2CRadarTargetHeights::decode)
                .consumerMainThread(S2CRadarTargetHeights::handle).add();
        CHANNEL.messageBuilder(S2CRadarOcclusion.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CRadarOcclusion::encode)
                .decoder(S2CRadarOcclusion::decode)
                .consumerMainThread(S2CRadarOcclusion::handle).add();
        CHANNEL.messageBuilder(org.ywzj.rvp.network.visual.S2CNapalmArea.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(org.ywzj.rvp.network.visual.S2CNapalmArea::encode)
                .decoder(org.ywzj.rvp.network.visual.S2CNapalmArea::decode)
                .consumerMainThread(org.ywzj.rvp.network.visual.S2CNapalmArea::handle).add();
        // 只在原有登录连接上签发驾驶授权。TCP 和 UDP 在服务器同一刻择新处理。
        CHANNEL.messageBuilder(RVP_DriveServer.Offer.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((m,b) -> {
                    b.writeUUID(m.vehicle()); b.writeShort(m.port()); b.writeLong(m.stamp());
                    var a = m.binding();
                    b.writeBoolean(a != null);
                    if (a != null) {
                        b.writeLong(a.link()); b.writeResourceLocation(a.dimension());
                        b.writeInt(a.entity()).writeByte(a.seat()).writeLong(a.driving()).writeLong(a.tracking())
                                .writeLong(a.motion()).writeLong(a.baseline()).writeBoolean(a.uplink());
                    }
                    b.writeBytes(m.key());
                })
                .decoder(b -> {
                    var vehicle = b.readUUID(); int port = b.readUnsignedShort(); long stamp = b.readLong();
                    var binding = b.readBoolean() ? new RVP_DriveLink.Binding(b.readLong(), b.readResourceLocation(),
                            vehicle, b.readInt(), b.readUnsignedByte(), b.readLong(), b.readLong(), b.readLong(), b.readLong(),
                            b.readBoolean()) : null;
                    return new RVP_DriveServer.Offer(vehicle, port, stamp, readDriveBytes(b, 32), binding);
                })
                .consumerMainThread((m,c) -> org.ywzj.rvp.client.bridge.RVP_ClientActionsAccess.driveOffer(c.get().getNetworkManager(), m)).add();
        CHANNEL.messageBuilder(RVP_DriveServer.Tcp.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder((m,b) -> b.writeBytes(m.bytes()))
                .decoder(b -> new RVP_DriveServer.Tcp(readDriveBytes(b, RVP_DriveWire.BYTES)))
                .consumerMainThread((m,c) -> RVP_DriveServer.receive(c.get(), m)).add();
        CHANNEL.messageBuilder(RVP_DriveServer.Sync.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((m,b) -> b.writeLong(m.session()).writeLong(m.stamp()).writeLong(m.action()))
                .decoder(b -> {
                    if (b.readableBytes() != 24) throw new io.netty.handler.codec.DecoderException("Invalid drive clock");
                    return new RVP_DriveServer.Sync(b.readLong(), b.readLong(), b.readLong());
                })
                .consumerMainThread((m,c) -> org.ywzj.rvp.client.bridge.RVP_ClientActionsAccess.driveSync(c.get().getNetworkManager(), m)).add();
        CHANNEL.messageBuilder(org.ywzj.rvp.drive.RVP_DriveAction.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder((m,b) -> b.writeBytes(m.encode()))
                .decoder(b -> org.ywzj.rvp.drive.RVP_DriveAction.decode(java.nio.ByteBuffer.wrap(
                        readDriveBytes(b, org.ywzj.rvp.drive.RVP_DriveAction.BYTES))))
                .consumerMainThread((m,c) -> RVP_DriveServer.action(c.get().getSender(), null, m)).add();
        id = RVP_AtvPacket.register(id, org.ywzj.rvp.client.bridge.RVP_ClientActionsAccess::acceptAtv);
        // APS 总开关：客户端请求写入服务端整车状态，服务端向追踪玩家广播权威开关。
        CHANNEL.messageBuilder(C2SApsPowerToggle.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SApsPowerToggle::encode)
                .decoder(C2SApsPowerToggle::decode)
                .consumerMainThread(C2SApsPowerToggle::handle)
                .add();
        CHANNEL.messageBuilder(S2CApsPowerSync.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CApsPowerSync::encode)
                .decoder(S2CApsPowerSync::decode)
                .consumerMainThread(S2CApsPowerSync::handle)
                .add();
        // 部署式车载无人机主动 ECM 干扰状态（剩余 tick 由客户端本地递减）。
        CHANNEL.messageBuilder(S2CUavJamSync.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CUavJamSync::encode)
                .decoder(S2CUavJamSync::decode)
                .consumerMainThread(S2CUavJamSync::handle)
                .add();
        // 登录能力和实体就绪均须由同一条可靠连接确认。
        CHANNEL.messageBuilder(RVP_DriveLink.Welcome.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((m,b) -> {
                    b.writeLong(m.id()); b.writeUUID(m.player()); b.writeUtf(m.host(), 64);
                    b.writeShort(m.port()).writeBytes(m.publicKey());
                })
                .decoder(b -> new RVP_DriveLink.Welcome(b.readLong(), b.readUUID(), b.readUtf(64),
                        b.readUnsignedShort(), readDriveBytes(b, RVP_DriveKeys.PUBLIC_BYTES)))
                .consumerMainThread((m,c) -> org.ywzj.rvp.client.bridge.RVP_ClientActionsAccess.driveWelcome(c.get().getNetworkManager(), m)).add();
        CHANNEL.messageBuilder(RVP_DriveLink.Accept.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder((m,b) -> b.writeLong(m.link()).writeBoolean(m.udp()).writeBytes(m.publicKey()))
                .decoder(b -> new RVP_DriveLink.Accept(b.readLong(), b.readBoolean(),
                        readDriveBytes(b, RVP_DriveKeys.PUBLIC_BYTES)))
                .consumerMainThread((m,c) -> RVP_DriveLink.accept(c.get(), m)).add();
        CHANNEL.messageBuilder(RVP_DriveLink.Confirm.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder((m,b) -> b.writeLong(m.link()).writeByte(m.signal().ordinal()).writeLong(m.driving())
                        .writeLong(m.tracking()).writeLong(m.motion()))
                .decoder(b -> {
                    if (b.readableBytes() != 33) throw new io.netty.handler.codec.DecoderException("Invalid drive confirmation");
                    long link = b.readLong();
                    int signal = b.readUnsignedByte();
                    if (signal >= RVP_DriveLink.Signal.values().length) throw new io.netty.handler.codec.DecoderException("Invalid drive signal");
                    return new RVP_DriveLink.Confirm(link, RVP_DriveLink.Signal.values()[signal], b.readLong(), b.readLong(), b.readLong());
                })
                .consumerMainThread((m,c) -> RVP_DriveLink.confirm(c.get(), m)).add();
        CHANNEL.messageBuilder(org.ywzj.rvp.drive.RVP_MotionRoute.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(org.ywzj.rvp.drive.RVP_MotionRoute::encode)
                .decoder(org.ywzj.rvp.drive.RVP_MotionRoute::decode)
                .consumerMainThread((m,c) -> org.ywzj.rvp.client.bridge.RVP_ClientActionsAccess.motionRoute(c.get().getNetworkManager(), m)).add();
        CHANNEL.messageBuilder(S2CSuspensionFrame.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CSuspensionFrame::encode).decoder(S2CSuspensionFrame::decode)
                .consumerMainThread((m,c) -> org.ywzj.rvp.client.bridge.RVP_ClientActionsAccess.suspension(c.get().getNetworkManager(), m)).add();
        CHANNEL.messageBuilder(org.ywzj.rvp.drive.RVP_ObserverMotion.Notice.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(org.ywzj.rvp.drive.RVP_ObserverMotion.Notice::encode)
                .decoder(org.ywzj.rvp.drive.RVP_ObserverMotion.Notice::decode)
                .consumerMainThread((m,c) -> org.ywzj.rvp.client.bridge.RVP_ClientActionsAccess.observation(c.get().getNetworkManager(), m)).add();
        // 服务端验证遥控关系，客户端只接收自己的母车地图。
        CHANNEL.messageBuilder(C2SRemoteArtillery.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SRemoteArtillery::encode).decoder(C2SRemoteArtillery::decode)
                .consumerMainThread((m,c) -> org.ywzj.rvp.artillery.RVP_RemoteArtillery.handle(c.get().getSender(), m)).add();
        CHANNEL.messageBuilder(S2CRemoteArtillery.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CRemoteArtillery::encode).decoder(S2CRemoteArtillery::decode)
                .consumerMainThread((m,c) -> org.ywzj.rvp.client.bridge.RVP_ClientActionsAccess.remoteArtillery(m)).add();
        // 只传战斗槽和目标意图，服务端核对实际中继及发射权限。
        CHANNEL.messageBuilder(C2SRemoteAirDefense.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2SRemoteAirDefense::encode).decoder(C2SRemoteAirDefense::decode)
                .consumerMainThread((m,c) -> org.ywzj.rvp.radar.RVP_RemoteAirDefense.handle(c.get().getSender(), m)).add();
        CHANNEL.messageBuilder(S2CRemoteAirDefense.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(S2CRemoteAirDefense::encode).decoder(S2CRemoteAirDefense::decode)
                .consumerMainThread((m,c) -> org.ywzj.rvp.client.bridge.RVP_ClientActionsAccess.remoteAirDefense(m)).add();
    }

    private static byte[] readDriveBytes(net.minecraft.network.FriendlyByteBuf buffer, int length) {
        if (buffer.readableBytes() != length) throw new io.netty.handler.codec.DecoderException("Invalid drive packet");
        byte[] bytes = new byte[length];
        buffer.readBytes(bytes);
        return bytes;
    }
}

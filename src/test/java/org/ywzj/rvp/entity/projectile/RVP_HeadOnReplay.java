package org.ywzj.rvp.entity.projectile;

import com.google.common.collect.ImmutableList;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.ywzj.rvp.projectile.simulation.RVP_ProjectileSimulationScenario;
import org.ywzj.rvp.projectile.simulation.RVP_ProjectileSimulationWeapon;
import org.ywzj.rvp.weapon.data.RVP_GuidanceData;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.structure.VehicleCubeOBB;
import org.ywzj.vehicle.vehicle.structure.OBB;
import org.joml.Vector3f;
import org.joml.Quaternionf;

import java.io.PrintWriter;
import java.nio.file.*;
import java.util.*;

/** 手动数值回放。脚本控制靶机，导弹保留正式 Tick、开机、捕获、跟踪、丢锁计时、引信和寿命。 */
public final class RVP_HeadOnReplay {
    private RVP_HeadOnReplay() {}

    /** 无模型等效靶，使用固定 AABB、默认雷达特征和脚本位置。 */
    private static final class Plane extends FixedWingVehicle {
        private Plane() { super(null, null); }
        @Override public boolean isAlive() { return true; }
        @Override public float getThrottleLevel() { return 1.0F; }
        @Override public boolean hasPower() { return true; }
        @Override public boolean isDestroyed() { return false; }
        @Override public boolean isPickable() { return true; }
        @Override public LivingEntity getDriver() { return null; }
        @Override public net.minecraft.world.scores.Team getTeam() { return null; }
        @Override public ResourceLocation getVehicleId() { return ResourceLocation.tryParse("rvp:head_on_dummy"); }
        @Override public List<PartUnit<?>> getPartUnits() { return List.of(); }
        @Override public List<VehicleCubeOBB> getVehicleCubeOBBs() { return List.of(); }
        @Override public List<OBB> getOBBs() {
            return List.of(new OBB(position().toVector3f(), new Vector3f(2), new Quaternionf()));
        }
        void place(Vec3 point) {
            // 仅写入场景的外部位置，避免在无客户端模型的环境中触发载具碰撞更新。
            RVP_ProjectileSimulationBootstrap.write(Entity.class, this, "position", point);
            setBoundingBox(new AABB(point,point).inflate(2));
        }
    }

    /** 只隔离世界调度、外部照射和伤害结算；不手动注入导引头捕获。 */
    private static final class Round extends RVP_MissileEntity {
        /** 首次触发的终止原因。 */
        String end = "";
        Round(EntityType<? extends Projectile> type, Level level) { super(type, level); }
        // 只读世界没有区块票、射手和客户端，保留实际导引头逻辑及实体步进。
        @Override public void baseTick() {}
        @Override protected boolean checkShooterValid() { return true; }
        @Override protected boolean shouldKeepDynamicChunkPathLoaded() { return false; }
        @Override protected void broadcastTrailParticles() {}
        @Override protected boolean tryEnterVirtualMidcourse() { return false; }
        // 固定中继支持；是否开机、能否自主捕获和后续失锁由正式实体判断。
        @Override public boolean rvp$hasActiveSeekerSupportForDesignatedTarget() { return true; }
        @Override protected void tickHit() {
            // 平面空域没有遮挡。用正式碰撞查询识别直击，停在结算前，不向客户端广播火花。
            Vec3 start = collisionSegmentStart(), finish = collisionSegmentEnd();
            if (!isEntityCollisionSafetyActive() && !isJamVehicleCollisionImmune()) {
                var hit = findEntityOnPathForSegment(start, finish, finish.subtract(start));
                if (hit != null) {
                    end = "DIRECT";
                    setPos(hit.getLocation());
                    discard();
                    return;
                }
            }
            super.tickHit();
        }
        @Override protected void onAmmoBlockHit(net.minecraft.world.phys.BlockHitResult hit) {
            end = "GROUND";
            setPos(hit.getLocation());
            discard();
        }
        @Override protected void detonateFuseAt(Vec3 pos, FuseDetonation kind, Entity target) {
            if (end.isEmpty()) end = kind.name();
            discard();
        }
        @Override protected void explodeAndDiscard(Vec3 pos) {
            if (end.isEmpty()) end = life < 0 ? "LIFE_END" : "EXPLODE";
            discard();
        }
    }

    /** 从指定输入读取游戏武器，输出每刻的双方坐标、导引头状态和结束原因。 */
    public static void main(String[] args) throws Exception {
        Path input = Path.of(args[0]), output = Path.of(args[1]);
        Files.createDirectories(output);
        for (String line : Files.readAllLines(input.resolve("cases.csv"))) {
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] c = line.split(",");
            if (c.length != 8 || !c[0].matches("[a-z0-9_]+")) throw new IllegalArgumentException(line);
            // 从上一轮的只读武器快照构造独立场景。
            var weapon = RVP_ProjectileSimulationWeapon.read(input.resolve("weapons"), "rvp:" + c[0]);
            if (Boolean.getBoolean("replay.disableLoft")) {
                // 仅对照进程在弹体初始化前清零内存中的普通高抛高度，保留原始 JSON。
                var guidance = weapon.data().getGuidanceData();
                if (!(guidance.getLoftHeightAboveTarget() > 0)) throw new IllegalStateException(line);
                RVP_ProjectileSimulationBootstrap.write(RVP_GuidanceData.class, guidance, "loftHeightAboveTarget", 0f);
                if (guidance.getLoftHeightAboveTarget() != 0) throw new IllegalStateException(line);
            }
            var scene = new RVP_ProjectileSimulationScenario();
            scene.id = line.replace(',', '_'); scene.name = scene.id; scene.weapon = weapon.id();
            scene.groundY = 0; scene.position = new double[]{0, Double.parseDouble(c[1]), 0};
            scene.vehicleVelocity = new double[]{0,0,Double.parseDouble(c[2])};
            Vec3 origin = new Vec3(Double.parseDouble(c[3]),Double.parseDouble(c[4]),Double.parseDouble(c[5]));
            // 目标在水平面与纵向航线形成指定交叉角，纵向始终迎面运动。
            double angle = Math.toRadians(Double.parseDouble(c[7]));
            Vec3 velocity = new Vec3(Math.sin(angle),0,-Math.cos(angle)).scale(Double.parseDouble(c[6])/20);
            // 复用正式弹体初始化、初速继承与姿态收口。目标作为可被扫描的独立飞行载具注册。
            var flight = new RVP_ProjectileEntitySimulation(weapon.data(), weapon.kind(), scene, Round::new);
            Round shot = (Round)flight.entity();
            var level = (RVP_ProjectileSimulationLevel)shot.level();
            RVP_ProjectileSimulationBootstrap.write(Projectile.class,shot,"hasBeenShot",true);
            RVP_ProjectileSimulationBootstrap.write(Projectile.class,shot,"leftOwner",true);
            Plane plane = RVP_ProjectileSimulationBootstrap.environment(Plane.class);
            RVP_ProjectileSimulationBootstrap.write(Entity.class,plane,"level",level);
            RVP_ProjectileSimulationBootstrap.write(Entity.class,plane,"passengers",ImmutableList.of());
            RVP_ProjectileSimulationBootstrap.write(Entity.class,plane,"dimensions",EntityDimensions.scalable(4,4));
            plane.setUUID(new UUID(721,1)); plane.setId(900001);
            plane.place(origin); plane.setDeltaMovement(velocity);
            level.addObserver(plane);
            shot.rvp$setActiveSeekerDesignatedTarget(plane);
            shot.setTargetPos(origin);
            try (var log = new PrintWriter(Files.newBufferedWriter(output.resolve(scene.id+".csv")))) {
                // bound 表示当前绑定实体，必须与 caught 同时为真才认作自主跟踪。
                log.println("tick,x,y,z,tx,ty,tz,vx,vy,vz,online,caught,bound,life,end,lostTicks,pitch,yaw");
                for (int t=0; t<=2000; t++) {
                    if (t>0) {
                        // 只提供环境时钟与靶机运动，首次交会后不提前停表。
                        plane.place(origin.add(velocity.scale(t)));
                        shot.setOldPosAndRot(); shot.tickCount++; flight.observeEnvironment();
                        shot.tick();
                    }
                    Vec3 p=shot.position(),v=shot.getDeltaMovement(),q=plane.position();
                    if (shot.end.isEmpty() && !shot.isAlive()) shot.end="REMOVED";
                    if (shot.end.isEmpty() && p.y<=0) shot.end="GROUND";
                    log.println(t+","+p.x+","+p.y+","+p.z+","+q.x+","+q.y+","+q.z+","+v.x+","+v.y+","+v.z+","
                            +shot.isAutonomousSeekerOn()+","+shot.hasAutonomousSeekerCatch()+","+(shot.getTargetEntity()==plane)+","
                            +flight.snapshot().remainingLife()+","+shot.end+","+shot.getAutonomousSeekerLostTargetTick()+","+shot.getXRot()+","+shot.getYRot());
                    if (!shot.end.isEmpty()) break;
                }
            }
            if (shot.end.isEmpty()) throw new IllegalStateException("飞行未结束 " + scene.id);
            System.out.println(scene.id+" "+shot.tickCount+" "+shot.end);
        }
    }
}

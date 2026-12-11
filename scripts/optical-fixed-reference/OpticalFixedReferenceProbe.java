import com.sun.jdi.*;
import com.sun.jdi.event.*;
import com.sun.jdi.request.*;
import java.util.*;

/** 真实客户端的场景准备与只读采样；不加载到模组，不改字节码，不代替鼠标控制入口。 */
public class OpticalFixedReferenceProbe {
    /** 本次短连接的本机调试虚拟机。 */
    private static VirtualMachine vm;
    /** 场景命令在 Minecraft 逻辑刻线程执行，避免跨线程操作游戏对象。 */
    private static ThreadReference thread;

    private static ReferenceType type(String name) {
        var values = vm.classesByName(name);
        if (values.isEmpty()) throw new IllegalStateException("类尚未加载：" + name);
        return values.get(0);
    }
    private static ObjectReference object(Value value) { return (ObjectReference) value; }
    private static Value field(ObjectReference target, String name) {
        if (target == null) return null;
        var field = target.referenceType().fieldByName(name);
        return field == null ? null : target.getValue(field);
    }
    private static ObjectReference singleton(String name, String field) {
        var owner = type(name);
        return object(owner.getValue(owner.fieldByName(field)));
    }
    private static Value call(ObjectReference target, String name, String signature, Value... args) throws Exception {
        var method = target.referenceType().methodsByName(name, signature).get(0);
        return target.invokeMethod(thread, method, Arrays.asList(args), ObjectReference.INVOKE_SINGLE_THREADED);
    }
    private static void dump(ObjectReference target, String prefix, String... fields) {
        if (target == null) { System.out.println(prefix + "=null"); return; }
        System.out.println(prefix + ".class=" + target.referenceType().name());
        for (String name : fields) System.out.println(prefix + "." + name + "=" + field(target, name));
    }
    private static ObjectReference station(ObjectReference local) {
        return object(field(object(field(local, "seat")), "partUnit"));
    }
    private static void snapshot() {
        var mc = singleton("net.minecraft.client.Minecraft", "instance");
        dump(mc, "mc", "screen", "player", "level", "pause");
        var options = object(field(mc, "options"));
        dump(options, "options", "pauseOnLostFocus");
        var local = singleton("org.ywzj.vehicle.vehicle.LocalVehiclePlayer", "instance");
        dump(local, "local", "viewType", "seat", "cameraAimRotX", "cameraAimRotY", "cameraAimRotZ", "mouseTurnedAfterScope");
        dump(object(field(local, "viewType")), "view", "name");
        var vehicle = object(field(local, "vehicle"));
        dump(vehicle, "vehicle", "id", "vehicleId", "xRot", "yRot", "zRot", "xRotO", "yRotO", "zRotO", "position", "throttleLevel");
        dump(object(field(vehicle, "position")), "position", "x", "y", "z");
        var station = station(local);
        dump(station, "station", "id", "xRot", "yRot", "xRotO", "yRotO", "xAimRot", "yAimRot", "focusLockPos", "lockedEntity", "xRotMin", "xRotMax", "yRotMin", "yRotMax", "xSelfRot", "ySelfRot", "xBarrelSelfRot", "yBarrelSelfRot");
        dump(object(field(station, "focusLockPos")), "focus", "x", "y", "z");
        var sessions = vm.classesByName("org.ywzj.rvp.client.state.RVP_ClientOpticalPod");
        if (sessions.isEmpty()) return;
        var sessionType = sessions.get(0);
        var session = object(sessionType.getValue(sessionType.fieldByName("session")));
        dump(session, "manual", "station", "manualActive", "focusActive", "viewRequest", "viewBranch", "fixedTwist");
        dump(object(field(session, "viewRequest")), "viewRequest", "x", "y", "z");
        dump(object(field(session, "viewBranch")), "viewBranch", "x", "y");
        var displayed = object(field(session, "displayed"));
        dump(displayed, "displayed", "origin", "rotation");
        dump(object(field(displayed, "origin")), "displayedOrigin", "x", "y", "z");
        dump(object(field(displayed, "rotation")), "displayedRotation", "x", "y", "z", "w");
    }
    private static void stopAtTick(boolean server) throws Exception {
        var location = server ? type("net.minecraft.server.MinecraftServer").methodsByName("tickServer").get(0).location()
                : type("net.minecraft.client.Minecraft").methodsByName("tick", "()V").get(0).location();
        var breakpoint = vm.eventRequestManager().createBreakpointRequest(location);
        breakpoint.setSuspendPolicy(EventRequest.SUSPEND_EVENT_THREAD);
        breakpoint.addCountFilter(1);
        breakpoint.enable();
        var events = vm.eventQueue().remove(15000);
        if (events == null) throw new IllegalStateException("客户端逻辑刻断点超时");
        for (var event : events) if (event instanceof BreakpointEvent stopped) thread = stopped.thread();
        breakpoint.disable();
        if (thread == null) throw new IllegalStateException("未收到客户端逻辑刻");
    }
    public static void main(String[] args) throws Exception {
        var connector = Bootstrap.virtualMachineManager().attachingConnectors().stream()
                .filter(c -> c.name().equals("com.sun.jdi.SocketAttach")).findFirst().orElseThrow();
        var params = connector.defaultArguments();
        params.get("hostname").setValue("127.0.0.1");
        params.get("port").setValue("5008");
        vm = connector.attach(params);
        try {
            if (args[0].equals("snapshot")) { vm.suspend(); snapshot(); return; }
            if (args[0].equals("zeroGravity")) {
                vm.suspend();
                var physics = (ClassType) type("org.ywzj.vehicle.vehicle.PhysicsEngine");
                System.out.println("fixture.originalGravity=" + physics.getValue(physics.fieldByName("G")));
                physics.setValue(physics.fieldByName("G"), vm.mirrorOf(0.0F));
                System.out.println("fixture.PhysicsEngine.G=0 (runtime only)");
                return;
            }
            if (args[0].equals("autoPause")) {
                vm.suspend();
                var options = object(field(singleton("net.minecraft.client.Minecraft", "instance"), "options"));
                System.out.println("fixture.originalAutoPause=" + field(options, "pauseOnLostFocus"));
                options.setValue(options.referenceType().fieldByName("pauseOnLostFocus"), vm.mirrorOf(Boolean.parseBoolean(args[1])));
                return;
            }
            if (args[0].equals("neutralControls")) {
                vm.suspend();
                var controls = (ClassType) type("org.ywzj.vehicle.vehicle.control.InputHandler");
                controls.setValue(controls.fieldByName("controlXRotO"), vm.mirrorOf(0.0F));
                controls.setValue(controls.fieldByName("controlYRotO"), vm.mirrorOf(0.0F));
                System.out.println("fixture.cachedAircraftControls=0/0 (runtime only)");
                return;
            }
            stopAtTick(args[0].equals("levelServerFixture"));
            var mc = singleton("net.minecraft.client.Minecraft", "instance");
            if (args[0].equals("loadWorld")) {
                if (field(mc, "level") != null) throw new IllegalStateException("已有世界已加载，不替换当前世界");
                if (!args[1].equals("RVP-optical-20261211")) throw new IllegalArgumentException("只允许复用观瞄测试世界");
                var flows = object(call(mc, "createWorldOpenFlows", "()Lnet/minecraft/client/gui/screens/worldselection/WorldOpenFlows;"));
                call(flows, "loadLevel", "(Lnet/minecraft/client/gui/screens/Screen;Ljava/lang/String;)V", field(mc, "screen"), vm.mirrorOf(args[1]));
                System.out.println("fixture.loadWorld=" + args[1]);
            } else if (args[0].equals("levelFixture") || args[0].equals("levelServerFixture")) {
                // 仅恢复隔离测试机体初态；不写观瞄实际角、目标角或任何相机姿态。
                var vehicle = object(field(singleton("org.ywzj.vehicle.vehicle.LocalVehiclePlayer", "instance"), "vehicle"));
                if (vehicle == null) throw new IllegalStateException("必须先入座测试飞机");
                if (args[0].equals("levelServerFixture")) {
                    var server = object(field(mc, "singleplayerServer"));
                    var levels = type("net.minecraft.world.level.Level");
                    var level = object(call(server, "getLevel", "(Lnet/minecraft/resources/ResourceKey;)Lnet/minecraft/server/level/ServerLevel;",
                            levels.getValue(levels.fieldByName("OVERWORLD"))));
                    vehicle = object(call(level, "getEntity", "(I)Lnet/minecraft/world/entity/Entity;", field(vehicle, "id")));
                }
                for (String name : List.of("setXRot", "setYRot", "setZRot")) call(vehicle, name, "(F)V", vm.mirrorOf(0.0F));
                for (String name : List.of("xRotO", "yRotO", "zRotO", "lerpXRot", "lerpYRot", "lerpZRot")) {
                    vehicle.setValue(vehicle.referenceType().fieldByName(name), vm.mirrorOf(0.0F));
                }
                vehicle.setValue(vehicle.referenceType().fieldByName("lerpRotSteps"), vm.mirrorOf(0));
                var vec = type("net.minecraft.world.phys.Vec3");
                call(vehicle, "setDeltaMovement", "(Lnet/minecraft/world/phys/Vec3;)V", vec.getValue(vec.fieldByName("ZERO")));
                System.out.println("fixture.levelBody=0/0/0 and velocity=0 (scenario setup only)");
            } else if (args[0].equals("health")) {
                var vehicle = object(field(singleton("org.ywzj.vehicle.vehicle.LocalVehiclePlayer", "instance"), "vehicle"));
                var unit = station(singleton("org.ywzj.vehicle.vehicle.LocalVehiclePlayer", "instance"));
                for (String name : List.of("hasPower", "isDestroyed")) System.out.println("vehicle." + name + "=" + call(vehicle, name, "()Z"));
                for (String name : List.of("getPower", "getEngineSpeed")) System.out.println("vehicle." + name + "=" + call(vehicle, name, "()F"));
                System.out.println("unit.isDestroyed=" + call(unit, "isDestroyed", "()Z"));
                dump(unit, "unit", "needPower", "lockedEntity", "xRotSpeed", "yRotSpeed");
                var fcs = (ClassType) type("org.ywzj.rvp.client.state.RVP_ClientFcsState");
                System.out.println("fcs=" + fcs.invokeMethod(thread, fcs.methodsByName("isDestroyed", "(Lorg/ywzj/vehicle/vehicle/part/WeaponUnit;)Z").get(0), List.of(unit), 1));
            } else if (args[0].equals("command")) {
                var connection = object(field(object(field(mc, "player")), "connection"));
                for (int index = 1; index < args.length; index++) call(connection, "sendCommand", "(Ljava/lang/String;)V", vm.mirrorOf(args[index]));
            } else if (args[0].equals("request")) {
                var station = station(singleton("org.ywzj.vehicle.vehicle.LocalVehiclePlayer", "instance"));
                call(station, "setXAimRot", "(F)V", vm.mirrorOf(Float.parseFloat(args[1])));
                call(station, "setYAimRot", "(F)V", vm.mirrorOf(Float.parseFloat(args[2])));
                call(station, "updateWorldAimVec", "()V");
                System.out.println("fixture.request=" + args[1] + "/" + args[2] + " (scenario setup only)");
            } else throw new IllegalArgumentException(args[0]);
        } finally { vm.dispose(); }
    }
}

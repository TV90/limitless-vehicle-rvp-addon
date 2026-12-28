package org.ywzj.rvp.client.render;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.config.RVP_ClientConfig;

/** 只修改当前客户端的整车模型切换，不依赖服务器权限。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_LodCommands {
    private RVP_LodCommands() {}

    @SubscribeEvent
    public static void register(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("rvp").then(Commands.literal("lod")
                .executes(ctx -> status(ctx.getSource()))
                .then(Commands.literal("on").executes(ctx -> set(ctx.getSource(), true)))
                .then(Commands.literal("off").executes(ctx -> set(ctx.getSource(), false)))));
    }

    private static int set(CommandSourceStack source, boolean enabled) {
        // 写入客户端偏好，尚未加载配置时不报告成功。
        if (!RVP_ClientConfig.setLodModelsEnabled(enabled)) {
            source.sendFailure(Component.literal("RVP 客户端配置尚未加载。"));
            return 0;
        }
        return status(source);
    }

    private static int status(CommandSourceStack source) {
        // 同步世界实体和超视距代理的选级状态，反馈实际生效的值。
        boolean enabled = RVP_LodModelManager.isEnabled();
        source.sendSuccess(() -> Component.literal("RVP 载具 LOD 已" + (enabled ? "开启" : "关闭")), false);
        return 1;
    }
}

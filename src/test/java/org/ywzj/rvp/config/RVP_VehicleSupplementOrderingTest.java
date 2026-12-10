package org.ywzj.rvp.config;

import net.minecraftforge.event.AddReloadListenerEvent;
import net.minecraftforge.event.OnDatapackSyncEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.network.RVP_VehicleConfigSyncHandler;
import org.ywzj.vehicle.custom.CommonAssetsManager;

import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_VehicleSupplementOrderingTest {
    @Test
    void mountsBindAfterTheBaseRegistersItsTemplatePublisher() throws NoSuchMethodException {
        assertRunsAfterBase(RVP_VehicleSupplementListener.class, "onAddReloadListener",
                "onReload", AddReloadListenerEvent.class);
    }

    @Test
    void clientsReceiveMountsAfterTheBaseSendsItsTemplatePackets() throws NoSuchMethodException {
        assertRunsAfterBase(RVP_VehicleConfigSyncHandler.class, "onDatapackSync",
                "onDatapackSync", OnDatapackSyncEvent.class);
    }

    private static void assertRunsAfterBase(Class<?> handler, String method,
                                            String baseMethod, Class<?> event) throws NoSuchMethodException {
        EventPriority base = CommonAssetsManager.class.getMethod(baseMethod, event)
                .getAnnotation(SubscribeEvent.class).priority();
        EventPriority extension = handler.getMethod(method, event).getAnnotation(SubscribeEvent.class).priority();
        assertTrue(base.compareTo(extension) < 0, "Forge dispatches higher event priorities first");
    }
}

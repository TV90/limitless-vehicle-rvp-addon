package org.ywzj.rvp.vehicle;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class RVP_BoneCumulativeDamageTableTest {
    @Test void leaveDropsOnlyThisVehiclesTickHistory() {
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        try {
            for (var id : new UUID[]{a, b}) {
                assertEquals(3f, RVP_BoneCumulativeDamageTable.accumulate(id, "engine", 3f, 12));
                assertEquals(3f, RVP_BoneCumulativeDamageTable.accumulate(id, "engine", 5f, 12));
            }
            RVP_BoneCumulativeDamageTable.onVehicleLeave(a);
            assertEquals(5f, RVP_BoneCumulativeDamageTable.accumulate(a, "engine", 5f, 12));
            assertEquals(3f, RVP_BoneCumulativeDamageTable.accumulate(b, "engine", 5f, 12));
            assertEquals(8f, RVP_BoneCumulativeDamageTable.accumulate(b, "engine", 5f, 13));
        } finally {
            RVP_BoneCumulativeDamageTable.onVehicleLeave(a);
            RVP_BoneCumulativeDamageTable.onVehicleLeave(b);
        }
    }
}

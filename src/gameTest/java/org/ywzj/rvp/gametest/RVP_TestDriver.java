package org.ywzj.rvp.gametest;

import org.ywzj.vehicle.custom.part.data.PartUnitData;
import org.ywzj.vehicle.custom.part.data.PartUnitPojo;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.PartUnit;

/** 新版本本体从一号位读取驾驶员和输入。仅为没有载具包的测试靶车补一个最小驾驶位。 */
final class RVP_TestDriver {
    private RVP_TestDriver() {}

    static PartUnit<?> seat(AbstractVehicle vehicle) {
        if (vehicle.seats.isEmpty()) {
            var data = new PartUnitPojo();
            data.id = "test_driver";
            data.isSeat = true;
            var part = new PartUnit<>(0, vehicle, new PartUnitData(data));
            vehicle.seats.add(new AbstractVehicle.Seat(0, part));
        }
        return vehicle.seats.get(0).partUnit;
    }
}

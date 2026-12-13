package org.ywzj.rvp.guidance;

import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.guidance.RVP_AtvBindings.Key;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class RVP_AtvBindingsTest {
    @Test void capacity() {
        assertEquals(3, RVP_AtvBindings.parseLimit(null));
        for (var invalid : List.of("0", "-2", "1.7", "null", "false", "[]"))
            assertEquals(3, limit(invalid));
        assertEquals(1, limit("1"));
        assertEquals(5, limit("5"));
        assertEquals(32, limit("1000"));
    }

    private static int limit(String n) {
        return RVP_AtvBindings.parseLimit(JsonParser.parseString("{\"rvp_atv_binding_limit\":" + n + "}"));
    }

    @Test void distinctRegistriesAndOldestFirst() {
        var a = new Key(true, ResourceLocation.tryParse("rvp:a"));
        var b = new Key(false, a.id());
        var c = new Key(true, ResourceLocation.tryParse("rvp:c"));
        var d = new Key(true, ResourceLocation.tryParse("rvp:d"));
        assertEquals(List.of(a,b,c), RVP_AtvBindings.normalize(List.of(a,b,c,a),3));
        var updated = RVP_AtvBindings.normalize(List.of(a,b,c,a,d),3);
        assertEquals(List.of(b,c,d), updated);
        assertEquals(updated, RVP_AtvBindings.decode(RVP_AtvBindings.encode(updated)));
        assertEquals(List.of(d), RVP_AtvBindings.normalize(updated,1));
    }
}

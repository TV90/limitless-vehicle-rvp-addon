package org.ywzj.rvp.client;

import com.google.gson.JsonParser;
import net.minecraft.client.KeyMapping;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

class RVP_KeysTest {
    @Test
    void tacticalQuickFireDefaultsToSpaceInGui() {
        // 地图快捷发射与驾驶、跳跃的游戏内按键分开注册。
        var fire = RVP_Keys.MAP_QUICK_FIRE;
        assertEquals("key.keyboard.space", fire.getDefaultKey().getName());
        assertSame(net.minecraftforge.client.settings.KeyConflictContext.GUI, fire.getKeyConflictContext());
    }

    @Test
    void eachBindingIsRegisteredOnceAndHasBothLabels() throws Exception {
        // 分组同时用于注册和展示，遗漏字段会导致原有操作失效。
        var groups = RVP_Keys.Group.values();
        var keys = Arrays.stream(groups).flatMap(group -> group.keys.stream()).toList();
        var declared = new HashSet<KeyMapping>();
        for (var field : RVP_Keys.class.getFields()) {
            if (field.getType() == KeyMapping.class) declared.add((KeyMapping) field.get(null));
        }
        assertEquals(declared, new HashSet<>(keys));
        assertEquals(keys.size(), keys.stream().map(KeyMapping::getName).distinct().count());
        for (String locale : List.of("zh_cn", "en_us")) {
            var file = Path.of("src/main/resources/assets/ywzj_rvp/lang", locale + ".json");
            var labels = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            // 修饰键提示要保留具体左右键名和独立动作，反向提示要保留组合键。
            String warning = labels.get("gui.ywzj_rvp.keys.modifier").getAsString().formatted("Left Alt", "ECM");
            assertTrue(warning.contains("Left Alt") && warning.contains("ECM"));
            assertTrue(labels.get("gui.ywzj_rvp.keys.combos").getAsString().formatted("Alt+H").contains("Alt+H"));
            for (var key : keys) assertTrue(labels.has(key.getName()), key.getName());
            for (var group : groups) {
                String id = "gui.ywzj_rvp.keys." + group.name().toLowerCase(Locale.ROOT);
                assertTrue(labels.has(id), id);
            }
        }
    }
}

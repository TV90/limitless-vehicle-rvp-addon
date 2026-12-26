package org.ywzj.rvp.weapon.data;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonSerializationContext;
import com.google.gson.JsonSerializer;
import org.ywzj.rvp.guidance.RVP_EnumGuidanceType;

import java.lang.reflect.Type;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/** Field adapter for the new single-main/single-terminal guidance schema. */
public final class RVP_GuidanceDataAdapter
        implements JsonDeserializer<RVP_GuidanceData>, JsonSerializer<RVP_GuidanceData> {

    private static final Set<String> GPS_FIELDS = Set.of(
            "gps_spread_radius",
            "gps_modes",
            "multi_max_points",
            "radar_update_interval_second"
    );
    private static final Set<String> ARM_FIELDS = Set.of(
            "arc_loft",
            "radiation_pulse_memory_tick",
            "arm_memory_tick",
            "arm_locked_emitter_bonus"
    );
    private static final Set<String> HITL_FIELDS = Set.of(
            "hitl_max_turn_deg_per_tick",
            "signal_source",
            "hitl_handheld",
            "hitl_max_control_dist",
            "hitl_max_control_tick",
            "hitl_max_look_offset",
            "hitl_video_modes",
            "hitl_remote_view"
    );
    private static final Set<String> SACLOS_FIELDS = Set.of(
            "semi_correction_enabled",
            "semi_correction_stiffness",
            "semi_correction_damping",
            "semi_correction_wobble"
    );
    /** 发射前红外驻留和方向配置，仅主制导为 IR 时可用。 */
    private static final Set<String> IR_FIELDS = Set.of(
            "seeker_lock_dwell_tick",
            "seeker_dwell_grace_tick",
            "seeker_lock_hold_grace_tick",
            "launch_seeker_direction_part"
    );
    private static final EnumSet<RVP_EnumGuidanceType> HITL_TYPES = EnumSet.of(
            RVP_EnumGuidanceType.HITL_TV,
            RVP_EnumGuidanceType.HITL_CLOS_TV
    );
    private static final EnumSet<RVP_EnumGuidanceType> TERMINAL_TYPES = EnumSet.of(
            RVP_EnumGuidanceType.NONE,
            RVP_EnumGuidanceType.ATV,
            RVP_EnumGuidanceType.AIR,
            RVP_EnumGuidanceType.ARH,
            RVP_EnumGuidanceType.ARM,
            RVP_EnumGuidanceType.IR
    );

    @Override
    public RVP_GuidanceData deserialize(
            JsonElement json,
            Type typeOfT,
            JsonDeserializationContext context
    ) throws JsonParseException {
        if (json == null || json.isJsonNull()) {
            return new RVP_GuidanceData();
        }
        if (!json.isJsonObject()) {
            throw new JsonParseException("guidance_data must be a JSON object");
        }

        JsonObject object = json.getAsJsonObject().deepCopy();
        // 不支持的包装字段必须显式报错，避免 Gson 忽略整段配置后按 NONE 运行。
        for (String field : Set.of("stages", "phases", "stage_policy", "phase_resolve_policy",
                "steering_data", "seeker_data", "human_in_the_loop")) {
            if (object.has(field)) {
                throw new JsonParseException("Unsupported guidance_data field: " + field
                        + "; configure guidance_type and optional terminal_guidance directly");
            }
        }
        if (!object.has("guidance_type")) {
            rejectSubtypeFieldsWithoutType(object);
            return context.deserialize(object, RVP_GuidanceData.class);
        }

        RVP_EnumGuidanceType type = parseGuidanceType(object.get("guidance_type"), "guidance_type");
        if (type == RVP_EnumGuidanceType.IOG) {
            throw new JsonParseException("IOG is not a public guidance_type in the new schema");
        }
        boolean hasHitlFields = containsAny(object, HITL_FIELDS);
        object.addProperty("guidance_type", type.name());
        normalizeTerminalType(object);
        boolean hasArmFields = containsAny(object, ARM_FIELDS);
        validateSubtypeFields(object, type);

        boolean hasSaclosFields = containsAny(object, SACLOS_FIELDS);
        Class<? extends RVP_GuidanceData> targetClass = targetClass(type, hasHitlFields, hasArmFields, hasSaclosFields);
        RVP_GuidanceData data = context.deserialize(object, targetClass);
        // 两种路线都控制瞄点高度，装载时排除重复启用。
        if (data instanceof RVP_GuidanceDataARM arm && arm.getArcLoft() != null && arm.getLoftHeightAboveTarget() > 0) {
            throw new JsonParseException("arc_loft conflicts with loft_height_above_target");
        }
        return data;
    }

    @Override
    public JsonElement serialize(
            RVP_GuidanceData source,
            Type typeOfSrc,
            JsonSerializationContext context
    ) {
        if (source == null) {
            return null;
        }
        RVP_EnumGuidanceType type = source.getGuidanceType();
        boolean hitlSubtype = source instanceof RVP_GuidanceDataHITL;
        boolean armSubtype = source instanceof RVP_GuidanceDataARM;
        boolean saclosSubtype = source instanceof RVP_GuidanceDataSACLOS;
        boolean irSubtype = source instanceof RVP_GuidanceDataIR;
        Class<? extends RVP_GuidanceData> expected = targetClass(type, hitlSubtype, armSubtype, saclosSubtype);
        if (expected != RVP_GuidanceData.class && !expected.isInstance(source)) {
            throw new JsonParseException(type + " guidance requires " + expected.getSimpleName());
        }
        if (expected == RVP_GuidanceData.class
                && (source instanceof RVP_GuidanceDataGPS
                || source instanceof RVP_GuidanceDataHITL
                || source instanceof RVP_GuidanceDataARM
                || source instanceof RVP_GuidanceDataSACLOS
                || irSubtype)) {
            throw new JsonParseException(source.getClass().getSimpleName() + " does not match " + type);
        }
        return context.serialize(source, source.getClass());
    }

    private static void rejectSubtypeFieldsWithoutType(JsonObject object) {
        if (containsAny(object, GPS_FIELDS) || containsAny(object, HITL_FIELDS)
                || containsAny(object, ARM_FIELDS) || containsAny(object, SACLOS_FIELDS)
                || containsAny(object, IR_FIELDS)) {
            throw new JsonParseException("Guidance subtype fields require guidance_type");
        }
    }

    private static void validateSubtypeFields(
            JsonObject object,
            RVP_EnumGuidanceType type
    ) {
        if (type != RVP_EnumGuidanceType.GPS && containsAny(object, GPS_FIELDS)) {
            throw new JsonParseException("gps_spread_radius requires guidance_type GPS");
        }
        if (type != RVP_EnumGuidanceType.ARM && containsAny(object, ARM_FIELDS)) {
            throw new JsonParseException("ARM subtype fields require guidance_type ARM");
        }
        if (object.has("hitl_remote_view") && type != RVP_EnumGuidanceType.HITL_TV
                && type != RVP_EnumGuidanceType.HITL_CLOS_TV) {
            throw new JsonParseException("hitl_remote_view requires HITL_TV or HITL_CLOS_TV");
        }
        if (!HITL_TYPES.contains(type) && containsAny(object, HITL_FIELDS)) {
            throw new JsonParseException("HITL subtype fields require a HITL guidance_type");
        }
        if (type != RVP_EnumGuidanceType.SACLOS && containsAny(object, SACLOS_FIELDS)) {
            throw new JsonParseException("SACLOS subtype fields require guidance_type SACLOS");
        }
        if (type != RVP_EnumGuidanceType.IR && containsAny(object, IR_FIELDS)) {
            throw new JsonParseException("IR seeker fields require guidance_type IR");
        }
    }

    private static boolean containsAny(JsonObject object, Set<String> fields) {
        for (String field : fields) {
            if (object.has(field)) {
                return true;
            }
        }
        return false;
    }

    private static Class<? extends RVP_GuidanceData> targetClass(
            RVP_EnumGuidanceType type,
            boolean hasHitlFields,
            boolean hasArmFields,
            boolean hasSaclosFields
    ) {
        if (type == RVP_EnumGuidanceType.GPS) {
            return RVP_GuidanceDataGPS.class;
        }
        if (type == RVP_EnumGuidanceType.IR) {
            return RVP_GuidanceDataIR.class;
        }
        if (type == RVP_EnumGuidanceType.ARM || hasArmFields) {
            return RVP_GuidanceDataARM.class;
        }
        if (hasHitlFields || HITL_TYPES.contains(type)) {
            return RVP_GuidanceDataHITL.class;
        }
        if (type == RVP_EnumGuidanceType.SACLOS || hasSaclosFields) {
            return RVP_GuidanceDataSACLOS.class;
        }
        return RVP_GuidanceData.class;
    }

    private static void normalizeTerminalType(JsonObject object) {
        if (!object.has("terminal_guidance") || !object.get("terminal_guidance").isJsonObject()) {
            return;
        }
        JsonObject terminal = object.getAsJsonObject("terminal_guidance");
        if (!terminal.has("guidance_type")) {
            return;
        }
        RVP_EnumGuidanceType terminalType = parseGuidanceType(
                terminal.get("guidance_type"),
                "terminal_guidance.guidance_type"
        );
        if (!TERMINAL_TYPES.contains(terminalType)) {
            throw new JsonParseException("Unsupported terminal guidance_type: " + terminalType);
        }
        terminal.addProperty("guidance_type", terminalType.name());
    }

    private static RVP_EnumGuidanceType parseGuidanceType(JsonElement element, String field) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw new JsonParseException(field + " must be a string");
        }
        String raw = element.getAsString().trim();
        try {
            return RVP_EnumGuidanceType.valueOf(raw.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new JsonParseException("Unknown " + field + ": " + raw, exception);
        }
    }
}

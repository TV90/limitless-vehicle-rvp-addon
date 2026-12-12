package org.ywzj.rvp.iff.api;

/** 相对观察者的关系。未知不授予友军权限，也不满足要求明确敌方的条件。 */
public enum RVP_EnumIffRelation {
    /** 本人、本车或归属已确认的本人对象。 */
    OWN,
    /** 同一对局的友方。 */
    FRIENDLY,
    /** 已确认敌对。 */
    HOSTILE,
    /** 缺少身份或归属失效。 */
    UNKNOWN;

    public boolean friendly() {
        return this == OWN || this == FRIENDLY;
    }
}

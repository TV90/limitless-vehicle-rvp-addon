package org.ywzj.rvp.client.state.remotevisibility;

import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.ywzj.rvp.client.state.remotevisibility.RVP_ClientRemoteAmmoVisualState.*;

/** 通过生产收包和查询入口核对授权历史，不启动客户端或另写清理算法。 */
class RVP_ClientRemoteAmmoVisualStateTest {
    /** 当前测试世界。 */
    private static final ResourceLocation DIMENSION = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");
    /** 换维度测试世界。 */
    private static final ResourceLocation OTHER_DIMENSION = ResourceLocation.fromNamespaceAndPath("minecraft", "the_nether");
    /** 仅反射观察实体历史，不为测试扩展生产 API。 */
    private static final String ENTITY_HISTORY = "lastSeenEntityGameTimeById";
    /** 仅反射观察燃烧历史，不为测试扩展生产 API。 */
    private static final String MOTOR_HISTORY = "lastSeenMotorBurnGameTimeById";

    @BeforeEach
    @AfterEach
    void resetState() {
        // 调用正式退出清理入口，隔离静态状态。
        clear();
    }

    @Test
    void bothHistoriesKeepTickTenAndReclaimTickEleven() throws ReflectiveOperationException {
        // 调用实际完整快照入口，宽限从最后一次出现计时，空快照不能续期。
        replace(DIMENSION, Set.of(7), Map.of(7, 100), 100);
        replace(DIMENSION, Set.of(), Map.of(), 110);
        assertHistory(Map.of(7, 100L), Map.of(7, 100L));
        assertTrue(containsForTrail(DIMENSION, 7, 110));
        assertTrue(isMotorBurningForTrail(DIMENSION, 7, 110));
        assertFalse(contains(DIMENSION, 7));
        assertFalse(isMotorBurning(DIMENSION, 7));

        replace(DIMENSION, Set.of(), Map.of(), 111);
        assertHistory(Map.of(), Map.of());
        assertFalse(containsForTrail(DIMENSION, 7, 111));
        assertFalse(isMotorBurningForTrail(DIMENSION, 7, 111));
    }

    @Test
    void reappearingCurrentFactsRefreshBothHistoriesAfterOldWindow() throws ReflectiveOperationException {
        // 调用生产替换入口，让同一 ID 在旧记录应回收的一刻重新出现。
        replace(DIMENSION, Set.of(7), Map.of(7, 100), 100);
        replace(DIMENSION, Set.of(7), Map.of(7, 20), 111);
        assertHistory(Map.of(7, 111L), Map.of(7, 111L));
        assertTrue(contains(DIMENSION, 7));
        assertTrue(isMotorBurningFresh(DIMENSION, 7, 111));
        assertEquals(20, getMotorBurnRemainingTicks(DIMENSION, 7));

        replace(DIMENSION, Set.of(), Map.of(), 121);
        assertHistory(Map.of(7, 111L), Map.of(7, 111L));
        assertTrue(containsForTrail(DIMENSION, 7, 121));
        assertTrue(isMotorBurningForTrail(DIMENSION, 7, 121));
        replace(DIMENSION, Set.of(), Map.of(), 122);
        assertHistory(Map.of(), Map.of());
    }

    @Test
    void duplicateEmptySnapshotsDoNotRefreshHistory() throws ReflectiveOperationException {
        // 同刻重复收包仍只保留原出现时间。
        replace(DIMENSION, Set.of(7), Map.of(7, 100), 100);
        replace(DIMENSION, Set.of(), Map.of(), 105);
        replace(DIMENSION, Set.of(), Map.of(), 105);
        assertHistory(Map.of(7, 100L), Map.of(7, 100L));
        replace(DIMENSION, Set.of(), Map.of(), 111);
        assertHistory(Map.of(), Map.of());
    }

    @Test
    void sameTickBatchesAreNotTruncatedByFixedCapacity() throws ReflectiveOperationException {
        // 同刻的不同合法 ID 都处于窗口内，不能用固定条数代替时间回收。
        for (int id = 0; id < 64; id++) {
            replace(DIMENSION, Set.of(id), Map.of(id, 100), 100);
        }
        assertHistorySizes(64, 64);
        replace(DIMENSION, Set.of(), Map.of(), 110);
        assertHistorySizes(64, 64);
        replace(DIMENSION, Set.of(), Map.of(), 111);
        assertHistorySizes(0, 0);
    }

    @Test
    void longRunningDistinctBatchesStayWithinTheTimeWindow() throws ReflectiveOperationException {
        // 实际输入 2000 批共 6000 个不同 ID，分别断言两张生产表的有效窗口规模。
        for (int tick = 0; tick < 2000; tick++) {
            int id = tick * 3;
            replace(DIMENSION, Set.of(id, id + 1, id + 2), Map.of(id, 100, id + 1, 100), tick);
            int batchesInWindow = Math.min(tick + 1, 11);
            assertHistorySizes(batchesInWindow * 3, batchesInWindow * 2);
        }
        replace(DIMENSION, Set.of(), Map.of(), 2009);
        assertHistorySizes(3, 2);
        replace(DIMENSION, Set.of(), Map.of(), 2010);
        assertHistorySizes(0, 0);
    }

    @Test
    void currentFactsKeepTheirExistingSemanticsWithoutSnapshotTTL() {
        // 当前集合仍是权威事实；只有严格新鲜出口递减、超时，不能把它们合并。
        replace(DIMENSION, Set.of(7), Map.of(7, 20), 100);
        assertTrue(contains(DIMENSION, 7));
        assertTrue(containsForTrail(DIMENSION, 7, 1000));
        assertTrue(isMotorBurning(DIMENSION, 7));
        assertTrue(isMotorBurningForTrail(DIMENSION, 7, 1000));
        assertFalse(isMotorBurningFresh(DIMENSION, 7, 1000));
        assertEquals(20, getMotorBurnRemainingTicks(DIMENSION, 7));
        assertEquals(0, getMotorBurnRemainingTicks(DIMENSION, 7, 1000));
    }

    @Test
    void temporaryGapKeepsSmokeGraceButNotStrictLightOrRawBurnFacts() {
        // 正式查询应区分缺包宽限、当前燃烧映射、严格灯光与原始剩余值。
        replace(DIMENSION, Set.of(7), Map.of(7, 6), 100);
        replace(DIMENSION, Set.of(), Map.of(), 101);
        assertTrue(containsForTrail(DIMENSION, 7, 110));
        assertTrue(isMotorBurningForTrail(DIMENSION, 7, 110));
        assertFalse(isMotorBurningFresh(DIMENSION, 7, 101));
        assertEquals(0, getMotorBurnRemainingTicks(DIMENSION, 7));
        assertEquals(0, getMotorBurnRemainingTicks(DIMENSION, 7, 101));
        assertFalse(containsForTrail(DIMENSION, 7, 111));
        assertFalse(isMotorBurningForTrail(DIMENSION, 7, 111));
    }

    @Test
    void explicitBurnoutRemovesOnlyMotorHistory() throws ReflectiveOperationException {
        // 当前仍有实体而燃烧键缺失表示明确燃尽，不能留下供后续空包使用的旧燃烧记录。
        replace(DIMENSION, Set.of(7), Map.of(7, 100), 100);
        replace(DIMENSION, Set.of(7), Map.of(), 101);
        assertHistory(Map.of(7, 101L), Map.of());
        assertTrue(containsForTrail(DIMENSION, 7, 101));
        assertFalse(isMotorBurningForTrail(DIMENSION, 7, 101));
    }

    @Test
    void zeroRemainingTicksStillRepresentTheExistingBoundaryBurnFact() {
        // 协议允许燃烧键的值为零，明确燃尽由键缺失表达，不能在回收中改写。
        replace(DIMENSION, Set.of(7), Map.of(7, 0), 100);
        assertTrue(isMotorBurning(DIMENSION, 7));
        assertTrue(isMotorBurningForTrail(DIMENSION, 7, 100));
        assertFalse(isMotorBurningFresh(DIMENSION, 7, 100));
        assertEquals(0, getMotorBurnRemainingTicks(DIMENSION, 7, 100));
        replace(DIMENSION, Set.of(), Map.of(), 101);
        assertTrue(isMotorBurningForTrail(DIMENSION, 7, 101));
    }

    @Test
    void rollbackBehindLatestReceiptDiscardsEvenOlderStillRecentHistory() throws ReflectiveOperationException {
        // 回退到 105 时，100 虽仍在十刻内，但已属于 109 收包之前的旧时间线。
        replace(DIMENSION, Set.of(7), Map.of(7, 100), 100);
        replace(DIMENSION, Set.of(), Map.of(), 109);
        replace(DIMENSION, Set.of(), Map.of(), 105);
        assertHistory(Map.of(), Map.of());
        assertFalse(containsForTrail(DIMENSION, 7, 105));
        assertFalse(isMotorBurningForTrail(DIMENSION, 7, 105));
        replace(DIMENSION, Set.of(8), Map.of(8, 20), 106);
        assertHistory(Map.of(8, 106L), Map.of(8, 106L));
        assertTrue(isMotorBurningFresh(DIMENSION, 8, 106));
    }

    @Test
    void rollbackAcceptsNewCurrentFactsWithoutKeepingOldTimeline() throws ReflectiveOperationException {
        // 回退收包仍可重新授权和点火，只丢弃旧时间线的历史。
        replace(DIMENSION, Set.of(7), Map.of(7, 100), 100);
        replace(DIMENSION, Set.of(8), Map.of(8, 100), 109);
        replace(DIMENSION, Set.of(7), Map.of(7, 6), 105);
        assertHistory(Map.of(7, 105L), Map.of(7, 105L));
        assertTrue(contains(DIMENSION, 7));
        assertTrue(isMotorBurningFresh(DIMENSION, 7, 105));
        assertEquals(5, getMotorBurnRemainingTicks(DIMENSION, 7, 106));
        assertFalse(containsForTrail(DIMENSION, 8, 109));
    }

    @Test
    void queryBeforeLatestReceiptRejectsGraceWithoutChangingHistory() throws ReflectiveOperationException {
        // 查询早于最近收包不能借旧记录取得宽限，查询本身也不能回收或改写表。
        replace(DIMENSION, Set.of(7), Map.of(7, 100), 100);
        replace(DIMENSION, Set.of(), Map.of(), 109);
        assertFalse(containsForTrail(DIMENSION, 7, 105));
        assertFalse(isMotorBurningForTrail(DIMENSION, 7, 105));
        assertTrue(containsForTrail(DIMENSION, 7, 109));
        assertTrue(isMotorBurningForTrail(DIMENSION, 7, 109));
        assertHistory(Map.of(7, 100L), Map.of(7, 100L));
    }

    @Test
    void futureReceiptDoesNotGrantGraceOrFreshBurnBeforeItsTime() throws ReflectiveOperationException {
        // 时间戳晚于查询时刻时拒绝计时出口；后续回退空包也必须清走未来历史。
        replace(DIMENSION, Set.of(7), Map.of(7, 100), 100);
        assertFalse(isMotorBurningFresh(DIMENSION, 7, 99));
        assertEquals(0, getMotorBurnRemainingTicks(DIMENSION, 7, 99));
        replace(DIMENSION, Set.of(), Map.of(), 99);
        assertHistory(Map.of(), Map.of());
        assertFalse(containsForTrail(DIMENSION, 7, 100));
        assertFalse(isMotorBurningForTrail(DIMENSION, 7, 100));
    }

    @Test
    void invalidReceiptClearsHistoryAndCannotSeedLaterGrace() throws ReflectiveOperationException {
        // 消费端无世界时传 MIN_VALUE：保留当前快照事实，但不把哨兵值当历史时间。
        replace(DIMENSION, Set.of(7), Map.of(7, 100), 100);
        replace(DIMENSION, Set.of(8), Map.of(8, 20), Long.MIN_VALUE);
        assertHistory(Map.of(), Map.of());
        assertTrue(contains(DIMENSION, 8));
        assertTrue(isMotorBurning(DIMENSION, 8));
        assertEquals(20, getMotorBurnRemainingTicks(DIMENSION, 8));
        assertFalse(isMotorBurningFresh(DIMENSION, 8, Long.MIN_VALUE));
        assertFalse(isMotorBurningFresh(DIMENSION, 8, Long.MIN_VALUE + 1));
        assertFalse(isMotorBurningFresh(DIMENSION, 8, 0));
        replace(DIMENSION, Set.of(), Map.of(), 0);
        assertHistory(Map.of(), Map.of());
        assertFalse(containsForTrail(DIMENSION, 7, 0));
        assertFalse(containsForTrail(DIMENSION, 8, 0));
        assertFalse(isMotorBurningForTrail(DIMENSION, 8, 0));
    }

    @Test
    void invalidQueryRejectsGraceAndLeavesValidHistoryAlone() throws ReflectiveOperationException {
        // 无效查询不消耗有效历史；同刻和后续正常查询仍按收包事实工作。
        replace(DIMENSION, Set.of(7), Map.of(7, 100), 100);
        assertFalse(isMotorBurningFresh(DIMENSION, 7, Long.MIN_VALUE));
        replace(DIMENSION, Set.of(), Map.of(), 101);
        assertFalse(containsForTrail(DIMENSION, 7, Long.MIN_VALUE));
        assertFalse(isMotorBurningForTrail(DIMENSION, 7, Long.MIN_VALUE));
        assertTrue(containsForTrail(DIMENSION, 7, 106));
        assertHistory(Map.of(7, 100L), Map.of(7, 100L));
    }

    @Test
    void validTimesNextToMinValueKeepTheExactBoundary() throws ReflectiveOperationException {
        // 除哨兵 MIN_VALUE 外的 long 时间沿用既有时间域，不用 now-10 引入下溢。
        long received = Long.MIN_VALUE + 1;
        replace(DIMENSION, Set.of(7), Map.of(7, 100), received);
        assertTrue(isMotorBurningFresh(DIMENSION, 7, received + 10));
        replace(DIMENSION, Set.of(), Map.of(), received + 10);
        assertHistory(Map.of(7, received), Map.of(7, received));
        replace(DIMENSION, Set.of(), Map.of(), received + 11);
        assertHistory(Map.of(), Map.of());
    }

    @Test
    void overflowSizedAgeCannotReviveGraceOrFreshBurn() throws ReflectiveOperationException {
        // 两个有效时刻之差可超过 long 正数上限，溢出的负年龄不能被当作新鲜。
        long received = Long.MIN_VALUE + 1;
        replace(DIMENSION, Set.of(7), Map.of(7, 100), received);
        assertFalse(isMotorBurningFresh(DIMENSION, 7, Long.MAX_VALUE));
        assertEquals(0, getMotorBurnRemainingTicks(DIMENSION, 7, Long.MAX_VALUE));
        replace(DIMENSION, Set.of(), Map.of(), received + 1);
        assertFalse(containsForTrail(DIMENSION, 7, Long.MAX_VALUE));
        assertFalse(isMotorBurningForTrail(DIMENSION, 7, Long.MAX_VALUE));
        replace(DIMENSION, Set.of(), Map.of(), Long.MAX_VALUE);
        assertHistory(Map.of(), Map.of());
    }

    @Test
    void timesNextToMaxValueKeepTenButRemoveEleven() throws ReflectiveOperationException {
        // 上界附近不通过 lastSeen+10 比较，以免阈值相加溢出。
        long received = Long.MAX_VALUE - 11;
        replace(DIMENSION, Set.of(7), Map.of(7, 100), received);
        assertTrue(isMotorBurningFresh(DIMENSION, 7, Long.MAX_VALUE - 1));
        replace(DIMENSION, Set.of(), Map.of(), Long.MAX_VALUE - 1);
        assertHistory(Map.of(7, received), Map.of(7, received));
        assertTrue(containsForTrail(DIMENSION, 7, Long.MAX_VALUE - 1));
        replace(DIMENSION, Set.of(), Map.of(), Long.MAX_VALUE);
        assertHistory(Map.of(), Map.of());
    }

    @Test
    void dimensionChangesDoNotInheritHistoryOrClock() throws ReflectiveOperationException {
        // 新维度可以使用更小的本地时间，不继承原维度授权或燃烧宽限。
        replace(DIMENSION, Set.of(7), Map.of(7, 100), 100);
        replace(OTHER_DIMENSION, Set.of(8), Map.of(8, 20), 5);
        assertHistory(Map.of(8, 5L), Map.of(8, 5L));
        assertFalse(containsForTrail(DIMENSION, 7, 105));
        assertFalse(isMotorBurningForTrail(OTHER_DIMENSION, 7, 5));
        assertEquals(0, getMotorBurnRemainingTicks(DIMENSION, 8));
        assertTrue(isMotorBurningFresh(OTHER_DIMENSION, 8, 5));
        replace(DIMENSION, Set.of(), Map.of(), 6);
        assertHistory(Map.of(), Map.of());
    }

    @Test
    void clearAndNewSameDimensionConnectionStartWithoutOldHistory() throws ReflectiveOperationException {
        // 调用生产清理入口后，低时间的新连接仍可重新建立当前事实。
        replace(DIMENSION, Set.of(7), Map.of(7, 100), 100);
        clear();
        assertHistory(Map.of(), Map.of());
        assertFalse(contains(DIMENSION, 7));
        assertFalse(isMotorBurning(DIMENSION, 7));
        assertFalse(isMotorBurningFresh(DIMENSION, 7, 100));
        assertEquals(0, getMotorBurnRemainingTicks(DIMENSION, 7));
        replace(DIMENSION, Set.of(), Map.of(), 5);
        assertFalse(containsForTrail(DIMENSION, 7, 5));
        replace(DIMENSION, Set.of(8), Map.of(8, 20), 6);
        assertHistory(Map.of(8, 6L), Map.of(8, 6L));
        assertTrue(isMotorBurningFresh(DIMENSION, 8, 6));
    }

    @Test
    void inputsRemainDefensivelyCopiedAndNullCollectionsRemainEmpty() throws ReflectiveOperationException {
        // 修改传入集合不能修改生产快照，null 集合沿用空完整集合及短缺包语义。
        Set<Integer> ids = new HashSet<>(Set.of(7, 8));
        Map<Integer, Integer> burning = new HashMap<>(Map.of(7, 20));
        replace(DIMENSION, ids, burning, 100);
        ids.clear();
        burning.put(7, 1);
        burning.put(8, 100);
        assertTrue(contains(DIMENSION, 7));
        assertTrue(contains(DIMENSION, 8));
        assertEquals(20, getMotorBurnRemainingTicks(DIMENSION, 7));
        assertFalse(isMotorBurning(DIMENSION, 8));
        assertThrows(UnsupportedOperationException.class, () -> history(ENTITY_HISTORY).clear());
        assertThrows(UnsupportedOperationException.class, () -> history(MOTOR_HISTORY).clear());
        replace(DIMENSION, null, null, 105);
        assertFalse(contains(DIMENSION, 7));
        assertTrue(containsForTrail(DIMENSION, 7, 105));
        assertTrue(isMotorBurningForTrail(DIMENSION, 7, 105));
        assertFalse(contains(null, 7));
        assertFalse(containsForTrail(null, 7, 105));
        assertFalse(isMotorBurningFresh(null, 7, 105));
        assertEquals(0, getMotorBurnRemainingTicks(null, 7));
        replace(null, null, null, 106);
        assertHistory(Map.of(), Map.of());
    }

    @Test
    void repeatedQueriesAreReadOnlyEvenWhenTheHistoryIsExpired() throws ReflectiveOperationException {
        // 查询只判断资格，表回收由下一次 replace 执行，不引入按帧修改。
        replace(DIMENSION, Set.of(7), Map.of(7, 20), 100);
        assertEquals(17, getMotorBurnRemainingTicks(DIMENSION, 7, 103));
        assertEquals(17, getMotorBurnRemainingTicks(DIMENSION, 7, 103));
        assertEquals(20, getMotorBurnRemainingTicks(DIMENSION, 7));
        replace(DIMENSION, Set.of(), Map.of(), 101);
        Map<?, ?> entities = history(ENTITY_HISTORY);
        Map<?, ?> motors = history(MOTOR_HISTORY);
        for (int repeat = 0; repeat < 3; repeat++) {
            assertTrue(containsForTrail(DIMENSION, 7, 110));
            assertTrue(isMotorBurningForTrail(DIMENSION, 7, 110));
        }
        for (int repeat = 0; repeat < 3; repeat++) {
            assertFalse(containsForTrail(DIMENSION, 7, 111));
            assertFalse(isMotorBurningForTrail(DIMENSION, 7, 111));
            assertFalse(isMotorBurningFresh(DIMENSION, 7, 111));
        }
        assertSame(entities, history(ENTITY_HISTORY));
        assertSame(motors, history(MOTOR_HISTORY));
        assertHistory(Map.of(7, 100L), Map.of(7, 100L));
        replace(DIMENSION, Set.of(), Map.of(), 111);
        assertHistory(Map.of(), Map.of());
    }

    /** 同时核对两张实际历史表的条目，让其中一张失败也不会遮掉另一张的结果。 */
    private static void assertHistory(Map<Integer, Long> entities, Map<Integer, Long> motors) {
        assertAll(
                () -> assertEquals(entities, history(ENTITY_HISTORY), "实体授权历史"),
                () -> assertEquals(motors, history(MOTOR_HISTORY), "燃烧历史"));
    }

    /** 长时间输入直接检查表规模，不使用运行耗时阈值。 */
    private static void assertHistorySizes(int entities, int motors) {
        assertAll(
                () -> assertEquals(entities, history(ENTITY_HISTORY).size(), "实体授权历史规模"),
                () -> assertEquals(motors, history(MOTOR_HISTORY).size(), "燃烧历史规模"));
    }

    /** 仅观察私有表，不回写状态，也不复制生产回收算法。 */
    private static Map<?, ?> history(String name) throws ReflectiveOperationException {
        Field field = RVP_ClientRemoteAmmoVisualState.class.getDeclaredField(name);
        field.setAccessible(true);
        return (Map<?, ?>) field.get(null);
    }
}

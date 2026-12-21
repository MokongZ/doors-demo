package com.eda.agent;

import com.eda.agent.AgentChannel.PendingTask;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 单槽位通道的语义回归。
 *
 * <p>重点是两条曾经踩过的坑：
 * <ol>
 *   <li>硬覆盖会<b>静默销毁</b>尚未被取走的任务（只能 CAS 拒绝，<b>不能</b>覆盖）；</li>
 *   <li>跳过时不带现场，导致"通道卡了 16 小时"在留痕里看起来跟"刚撞上"一模一样。</li>
 * </ol>
 */
class AgentChannelTest {

    @Test
    @DisplayName("publishIfIdle：通道空闲则入队，第二次必须被拒绝且原任务不被覆盖")
    void testPublishIfIdle_Busy_DoesNotOverwrite() {
        AgentChannel channel = new AgentChannel();

        assertTrue(channel.publishIfIdle("first", "SCHEDULED"), "空闲时应入队");
        assertFalse(channel.publishIfIdle("second", "MANUAL"), "忙时必须拒绝");

        assertEquals("first", channel.take(), "被拒绝的那次绝不能顶掉已在通道里的任务");
        assertEquals("NONE", channel.take(), "取走后槽位清空");
    }

    @Test
    @DisplayName("publish：强制覆盖会丢弃未取走任务，并如实返回『丢弃了什么』")
    void testPublish_Overwrite_ReportsDiscarded() {
        AgentChannel channel = new AgentChannel();

        assertFalse(channel.publish("first", "SCHEDULED"), "空槽位覆盖没什么可丢的");
        assertTrue(channel.publish("second", "MANUAL"), "槽位非空时覆盖=丢弃了一条");

        assertEquals("second", channel.take());
        assertEquals("NONE", channel.take());
    }

    @Test
    @DisplayName("待执行任务自带来源与搁置时长（卡死可见性的核心）")
    void testPending_CarriesOriginAndAge() {
        AgentChannel channel = new AgentChannel();
        channel.publishIfIdle("echo hi", "DROP");

        PendingTask pending = channel.pending().orElseThrow();
        assertEquals("DROP", pending.origin());
        assertEquals("echo hi", pending.command());
        assertNotNull(pending.publishedAt());
        assertTrue(pending.ageSeconds() >= 0);

        Map<String, Object> described = pending.describe();
        assertEquals("DROP", described.get("origin"));
        assertEquals("echo hi", described.get("commandPreview"));
        assertEquals(7, described.get("commandLength"));
        assertFalse((Boolean) described.get("stuck"), "刚投递不应算卡住");
        assertTrue(channel.describePending().contains("origin=DROP"), channel.describePending());
    }

    @Test
    @DisplayName("describePending：无任务时不抛异常（ping 与跳过原因都会走它）")
    void testDescribePending_EmptySlot() {
        AgentChannel channel = new AgentChannel();
        assertFalse(channel.hasPendingTask());
        assertTrue(channel.pending().isEmpty());
        assertEquals("(无)", channel.describePending());
    }

    @Test
    @DisplayName("搁置超阈值判定为卡住；短时搁置不算")
    void testIsStuck_Threshold() {
        assertFalse(new PendingTask("x", Instant.now(), "SCHEDULED").isStuck(), "刚投递不该算卡住");
        assertFalse(new PendingTask("x", Instant.now().minusSeconds(60), "SCHEDULED").isStuck(), "1 分钟不算");
        assertTrue(
                new PendingTask("x", Instant.now().minus(AgentChannel.STUCK_THRESHOLD).minusSeconds(5), "SCHEDULED")
                        .isStuck(),
                "超过阈值即算卡住");
    }

    @Test
    @DisplayName("ageText：人类可读，且不会因时钟回拨出现负数")
    void testAgeText_FormatsAndClamps() {
        assertEquals("0s", new PendingTask("x", Instant.now(), "M").ageText());
        assertEquals("3m12s", new PendingTask("x", Instant.now().minusSeconds(192), "M").ageText());
        assertEquals("16h35m", new PendingTask("x", Instant.now().minusSeconds(16 * 3600 + 35 * 60 + 7), "M").ageText());
        assertEquals("0s", new PendingTask("x", Instant.now().plusSeconds(600), "M").ageText(), "时钟回拨不应为负");
    }

    @Test
    @DisplayName("命令换行/中文原样保留（Windows 侧要按 GBK 落文件执行）")
    void testTake_PreservesCommandVerbatim() {
        AgentChannel channel = new AgentChannel();
        String command = "echo 你好\r\ndir & copy a b\r\n";
        channel.publishIfIdle(command, "MANUAL");

        assertEquals(command, channel.take());
    }
}

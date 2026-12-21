package com.eda.web;

import com.eda.config.DebugEndpointsProperties;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 调试期端点开关的验证（{@code eda.debug-endpoints.enabled}）。
 *
 * <p>标了 {@code @DebugOnly} 的端点里有 {@code /api/agent/**} —— 它允许在 DOORS 机器上
 * 执行任意命令。这类敞口必须"一个开关就能关掉"，而不是"记得去删代码"。
 * 这里同时验证两件事，缺一不可：
 * <ul>
 *   <li>关了之后这些路径确实不存在（404），且相关 Bean 根本没被创建；</li>
 *   <li>关掉它们<b>不影响</b>正式端点（否则就成了"关调试端点把系统关坏"）。</li>
 * </ul>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestPropertySource(
        properties = {
            "spring.datasource.url=${EDA_TEST_DB_URL:jdbc:h2:mem:eda_dbg;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}",
            "eda.snapshot.storeDir=target/test-work/dbg/store",
            "eda.snapshot.dropDir=target/test-work/dbg/drop",
            "eda.drop.auto-extract=false",
            "eda.debug-endpoints.enabled=false"
        })
class DebugEndpointsTest {

    @Autowired TestRestTemplate rest;
    @Autowired ApplicationContext context;
    @Autowired DebugEndpointsProperties props;

    @Test
    @DisplayName("开关关闭：调试期端点 404，且相关 Bean 根本不创建")
    void testDebugEndpoints_DisabledAreGone() {
        assertFalse(Boolean.TRUE.equals(props.enabled()));

        assertEquals(HttpStatus.NOT_FOUND, status("/api/agent/ping"), "agent 通道（可远程执行命令）必须关闭");
        assertEquals(HttpStatus.NOT_FOUND, status("/api/doors/oslc/probe"));
        assertEquals(HttpStatus.NOT_FOUND, status("/dxl/sync_scripts.ps1"));
        assertEquals(HttpStatus.NOT_FOUND, status("/api/snapshots/whatever"), "快照运维工具也属于调试期");

        assertFalse(context.containsBean("agentController"), "关闭时不应创建 AgentController Bean");
        assertFalse(context.containsBean("dxlDownloadController"));
        assertFalse(context.containsBean("oslcProbeController"));
        assertFalse(context.containsBean("snapshotAdminController"));
    }

    @Test
    @DisplayName("开关关闭：正式端点与链路不受影响")
    void testOfficialEndpoints_Unaffected() {
        assertEquals(HttpStatus.OK, status("/api/acquisitions"), "手动触发口子必须保留");
        assertEquals(HttpStatus.OK, status("/api/doors/snapshots"));
        assertEquals(HttpStatus.OK, status("/api/extractions"));
        assertTrue(context.containsBean("acquisitionController"));
        assertTrue(context.containsBean("extractionController"));
        assertTrue(context.containsBean("doorsDataController"));
        assertTrue(context.containsBean("snapshotDropController"), "投递入口是正式链路，不属于调试端点");
    }

    private HttpStatusCode status(String path) {
        return rest.getForEntity(path, String.class).getStatusCode();
    }
}

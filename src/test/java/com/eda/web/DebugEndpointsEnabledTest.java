package com.eda.web;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 开关<b>默认开</b>时调试端点确实可用。
 *
 * <p>它的作用不是"再测一遍 agent 通道"，而是给 {@link DebugEndpointsTest} 的 404 提供对照：
 * 没有这个对照，那边的 404 也可能是因为路径写错、或 Controller 压根没被扫描到 ——
 * 那样测试会"因为错误的原因通过"。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestPropertySource(
        properties = {
            "spring.datasource.url=${EDA_TEST_DB_URL:jdbc:h2:mem:eda_dbg_on;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}",
            "eda.snapshot.storeDir=target/test-work/dbg-on/store",
            "eda.snapshot.dropDir=target/test-work/dbg-on/drop",
            "eda.drop.auto-extract=false"
        })
class DebugEndpointsEnabledTest {

    @Autowired TestRestTemplate rest;

    @Test
    @DisplayName("默认（未显式关闭）时调试端点可用 —— 作为「关闭后 404」的对照")
    void testDebugEndpoints_EnabledByDefault() {
        assertEquals(
                HttpStatus.OK,
                rest.getForEntity("/api/agent/ping", String.class).getStatusCode());
        assertEquals(
                HttpStatus.OK,
                rest.getForEntity("/dxl/sync_scripts.ps1", String.class).getStatusCode());
    }
}

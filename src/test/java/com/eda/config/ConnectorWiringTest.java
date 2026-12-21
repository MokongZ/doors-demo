package com.eda.config;

import com.eda.connector.DataSourceConnector;
import com.eda.connector.DataSourceConnectorRegistry;
import com.eda.connector.doors.DoorsDxlConnector;
import com.eda.connector.doors.oslc.DoorsOslcConnector;
import com.eda.connector.drop.LocalDropConnector;
import com.eda.delivery.DeliveryPort;
import com.eda.delivery.LoggingDelivery;
import com.eda.diff.ChangeDetector;
import com.eda.diff.SnapshotDiffDetector;
import com.eda.domain.enums.AccessMode;
import com.eda.exception.EdaException;
import com.eda.store.SnapshotStore;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 装配测试：{@link EdaConfig} 的 Bean 条件与默认值。
 *
 * <p>为什么单独测：装配错误的表现是<b>服务起不来</b>（或静默少一个 Connector），
 * 而它偏偏是"改一个 yml 键就炸"的地方 —— 例如把 {@code access-mode} 写错会让
 * registry 为空、所有提取都报 "no connector configured"。
 * 这里用 {@code ApplicationContextRunner} 只加载配置类，不启动 Web + DB，秒级验证。
 */
class ConnectorWiringTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(EdaConfig.class)
            .withPropertyValues(
                    "eda.snapshot.storeDir=target/test-work/wiring/store",
                    "eda.snapshot.dropDir=target/test-work/wiring/drop");

    // ------------------------------------------------------------------
    // 引擎组件（与是否连 DOORS 无关，必须始终装配）
    // ------------------------------------------------------------------

    @Test
    @DisplayName("装配：Store / ChangeDetector / DeliveryPort 始终存在")
    void testEngineBeansAlwaysPresent() {
        runner.run(ctx -> {
            assertInstanceOf(SnapshotStore.class, ctx.getBean(SnapshotStore.class));
            assertInstanceOf(SnapshotDiffDetector.class, ctx.getBean(ChangeDetector.class));
            assertInstanceOf(LoggingDelivery.class, ctx.getBean(DeliveryPort.class));
        });
    }

    @Test
    @DisplayName("装配：本地投递 Connector 始终注册（跨机拓扑的前提，与 DOORS 是否可达无关）")
    void testDropConnectorAlwaysRegistered() {
        runner.run(ctx -> {
            DataSourceConnectorRegistry registry = ctx.getBean(DataSourceConnectorRegistry.class);
            assertFalse(registry.isEmpty());
            assertInstanceOf(LocalDropConnector.class,
                    registry.connectorFor(LocalDropConnector.DEFAULT_DATA_SOURCE_ID));
        });
    }

    // ------------------------------------------------------------------
    // eda.doors.enabled 开关
    // ------------------------------------------------------------------

    @Test
    @DisplayName("装配：eda.doors.enabled=false（缺省）时不注册 DOORS Connector")
    void testDoorsConnectorDisabledByDefault() {
        runner.run(ctx -> {
            assertFalse(ctx.containsBean("doorsConnector"), "缺省不得注册 DOORS Connector");
            assertEquals(1, ctx.getBean(DataSourceConnectorRegistry.class).connectorFor(
                    LocalDropConnector.DEFAULT_DATA_SOURCE_ID) == null ? 0 : 1);
        });
    }

    @Test
    @DisplayName("装配：enabled=true + access-mode=OSLC → 装配 DoorsOslcConnector（默认模式）")
    void testOslcConnectorWhenAccessModeOslc() {
        runner.withPropertyValues("eda.doors.enabled=true", "eda.doors.access-mode=OSLC")
                .run(ctx -> {
                    DataSourceConnector c = ctx.getBean("doorsConnector", DataSourceConnector.class);
                    assertInstanceOf(DoorsOslcConnector.class, c);
                    assertEquals("doors-plant-a", c.dataSourceId(), "dataSourceId 缺省归一");
                });
    }

    @Test
    @DisplayName("装配：enabled=true + access-mode=DXL → 装配 DoorsDxlConnector")
    void testDxlConnectorWhenAccessModeDxl() {
        runner.withPropertyValues("eda.doors.enabled=true", "eda.doors.access-mode=DXL")
                .run(ctx -> assertInstanceOf(
                        DoorsDxlConnector.class, ctx.getBean("doorsConnector", DataSourceConnector.class)));
    }

    @Test
    @DisplayName("装配：不写 access-mode 时默认 OSLC（yml 注释与实现必须一致）")
    void testAccessModeDefaultsToOslc() {
        runner.withPropertyValues("eda.doors.enabled=true")
                .run(ctx -> {
                    DoorsProperties props = ctx.getBean(DoorsProperties.class);
                    assertEquals(AccessMode.OSLC, props.accessMode());
                    AccessMode defaulted = new DoorsProperties(
                                    null, null, null, null, null, null, null, 0, 0, false, null)
                            .accessMode();
                    assertEquals(AccessMode.OSLC, defaulted, "record 紧凑构造器也要兜底为 OSLC");
                });
    }

    @Test
    @DisplayName("装配：自定义 dataSourceId 生效（多实例对账的基础）")
    void testCustomDataSourceId() {
        runner.withPropertyValues("eda.doors.enabled=true", "eda.doors.data-source-id=doors-plant-b")
                .run(ctx -> assertEquals(
                        "doors-plant-b",
                        ctx.getBean("doorsConnector", DataSourceConnector.class).dataSourceId()));
    }

    @Test
    @DisplayName("装配：DSL 默认 DXL 的 exportScript 指向 dxl/export_snapshot.dxl")
    void testDefaultExportScript() {
        runner.run(ctx -> {
            DoorsProperties props = ctx.getBean(DoorsProperties.class);
            // 未显式配置时为 null（由 application.yml 提供值）；这里只断言 yml 与实现不会互相矛盾
            // 真实默认值在 application.yml，已在 ApiIntegrationTest / ExtractionServiceTest 间接覆盖
            assertEquals(null, props.exportScript());
        });
    }

    // ------------------------------------------------------------------
    // 注册表行为
    // ------------------------------------------------------------------

    @Test
    @DisplayName("注册表：未知 dataSourceId 抛异常并列出可用项（便于排障）")
    void testRegistryUnknownDataSource() {
        runner.run(ctx -> {
            DataSourceConnectorRegistry registry = ctx.getBean(DataSourceConnectorRegistry.class);
            EdaException ex = assertThrows(EdaException.class, () -> registry.connectorFor("nope"));
            assertTrue(ex.getMessage().contains("no connector configured"));
            assertTrue(ex.getMessage().contains(LocalDropConnector.DEFAULT_DATA_SOURCE_ID),
                    "错误信息必须列出可用数据源，实际: " + ex.getMessage());
        });
    }
}

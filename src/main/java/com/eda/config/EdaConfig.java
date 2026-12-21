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
import com.eda.store.LocalSnapshotStore;
import com.eda.store.SnapshotStore;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Path;
import java.util.List;

/** 装配：引擎组件（Connector 按 eda.doors.enabled 注册；本机无 DOORS 时 registry 为空） */
@Configuration
@EnableConfigurationProperties({
    DoorsProperties.class,
    DxlProperties.class,
    SnapshotProperties.class,
    DropProperties.class,
    ScheduleProperties.class,
    DebugEndpointsProperties.class
})
public class EdaConfig {

    @Bean
    public SnapshotStore snapshotStore(SnapshotProperties props) {
        return new LocalSnapshotStore(Path.of(props.storeDir()));
    }

    @Bean
    public ChangeDetector changeDetector() {
        return new SnapshotDiffDetector();
    }

    @Bean
    public DeliveryPort deliveryPort() {
        return new LoggingDelivery();
    }

    /**
     * 按 eda.doors.access-mode 装配 Connector（默认 OSLC）。
     *
     * <p>两种模式产出同一份快照契约，所以下游（ingest / diff / 落库 / 页面）无需感知差异；
     * 同一 DOORS 库可用另一个 dataSourceId 配 DXL 实例做对账（checkpoint 按 accessMode 隔离）。
     */
    @Bean
    @ConditionalOnProperty(name = "eda.doors.enabled", havingValue = "true")
    public DataSourceConnector doorsConnector(DoorsProperties props) {
        return switch (props.accessMode()) {
            case OSLC -> new DoorsOslcConnector(props);
            case DXL -> new DoorsDxlConnector(props);
        };
    }

    /**
     * 本地投递 Connector（总是注册）：把跨机导出的快照目录直接当数据源摄入。
     *
     * <p>触发方式：{@code POST /api/extractions} body 用 {@code dataSourceId=doors-dxl-drop}；
     * 快照先经 {@code POST /api/drop} 上传到投递目录。
     */
    @Bean
    public DataSourceConnector localDropConnector(SnapshotProperties props) {
        return new LocalDropConnector(
                LocalDropConnector.DEFAULT_DATA_SOURCE_ID, Path.of(props.dropDir()).toAbsolutePath());
    }

    @Bean
    public DataSourceConnectorRegistry connectorRegistry(List<DataSourceConnector> connectors) {
        return new DataSourceConnectorRegistry(connectors);
    }
}

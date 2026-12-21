package com.eda.connector;

import com.eda.exception.EdaException;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 连接器注册表：按 dataSourceId 取 Connector（单机 MVP；未来多数据源扩展） */
public class DataSourceConnectorRegistry {

    private final Map<String, DataSourceConnector> byId;

    public DataSourceConnectorRegistry(List<DataSourceConnector> connectors) {
        this.byId =
                connectors.stream()
                        .collect(
                                Collectors.toMap(
                                        DataSourceConnector::dataSourceId, Function.identity()));
    }

    public DataSourceConnector connectorFor(String dataSourceId) {
        DataSourceConnector c = byId.get(dataSourceId);
        if (c == null) {
            throw new EdaException(
                    "no connector configured for dataSourceId="
                            + dataSourceId
                            + " (available: "
                            + byId.keySet()
                            + ")");
        }
        return c;
    }

    public boolean isEmpty() {
        return byId.isEmpty();
    }
}

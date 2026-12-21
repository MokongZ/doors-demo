package com.eda.connector.drop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.eda.domain.enums.ExtractionTaskStatus;
import com.eda.domain.model.ExtractionRequest;
import com.eda.domain.model.ExtractionScope;
import com.eda.domain.model.ExtractionTask;
import com.eda.exception.EdaException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

/** 本地投递 Connector：快照选取（最新/按模块匹配/忽略半成品）与就绪语义。 */
class LocalDropConnectorTest {

    @TempDir Path dropDir;

    private static final String MODULE_A = "/Demo/需求模块";
    private static final String MODULE_B = "/Demo/设计模块";

    private void writeSnapshot(String name, String module) throws IOException {
        Path dir = dropDir.resolve(name);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("part_0.json"), "[]");
        Files.writeString(
                dir.resolve("metadata.json"),
                "{\"batchId\":\""
                        + name
                        + "\",\"module\":\""
                        + module
                        + "\",\"recordCount\":0,\"partCount\":0}");
    }

    private static ExtractionRequest request(String module) {
        return new ExtractionRequest(
                "doors-dxl-drop", new ExtractionScope(module, false), null, null);
    }

    private static void touch(Path dir, long millis) throws IOException {
        Files.setLastModifiedTime(dir, FileTime.fromMillis(millis));
    }

    @Test
    @DisplayName("投递目录有快照时直接给出 SNAPSHOT_READY，并指向该目录")
    void testStartExtraction_ReturnsSnapshotReady() throws Exception {
        writeSnapshot("snapshot_a", MODULE_A);
        LocalDropConnector connector = new LocalDropConnector("doors-dxl-drop", dropDir);

        ExtractionTask task = connector.startExtraction(request(MODULE_A), 7L);

        assertThat(task.status()).isEqualTo(ExtractionTaskStatus.SNAPSHOT_READY);
        assertThat(task.runId()).isEqualTo(7L);
        assertThat(connector.retrieve(task)).isEqualTo(dropDir.resolve("snapshot_a"));
    }

    @Test
    @DisplayName("多个快照时取最近修改的一个")
    void testStartExtraction_PicksLatest() throws Exception {
        writeSnapshot("snapshot_old", MODULE_A);
        writeSnapshot("snapshot_new", MODULE_A);
        touch(dropDir.resolve("snapshot_old"), 1_000_000L);
        touch(dropDir.resolve("snapshot_new"), 2_000_000L);
        LocalDropConnector connector = new LocalDropConnector("doors-dxl-drop", dropDir);

        ExtractionTask task = connector.startExtraction(request(MODULE_A), 1L);

        assertThat(connector.retrieve(task)).isEqualTo(dropDir.resolve("snapshot_new"));
    }

    @Test
    @DisplayName("按 modulePath 匹配对应快照，不会把别的模块导进来")
    void testStartExtraction_MatchesModule() throws Exception {
        writeSnapshot("snapshot_b", MODULE_B);
        writeSnapshot("snapshot_a", MODULE_A);
        touch(dropDir.resolve("snapshot_b"), 2_000_000L); // b 更新，但模块不匹配
        touch(dropDir.resolve("snapshot_a"), 1_000_000L);
        LocalDropConnector connector = new LocalDropConnector("doors-dxl-drop", dropDir);

        ExtractionTask task = connector.startExtraction(request(MODULE_A), 1L);

        assertThat(connector.retrieve(task)).isEqualTo(dropDir.resolve("snapshot_a"));
    }

    @Test
    @DisplayName("没有投递快照时给出明确错误（提示用 POST /api/drop 上传）")
    void testStartExtraction_NoDrop_Throws() {
        LocalDropConnector connector = new LocalDropConnector("doors-dxl-drop", dropDir);

        assertThatThrownBy(() -> connector.startExtraction(request(MODULE_A), 1L))
                .isInstanceOf(EdaException.class)
                .hasMessageContaining("no dropped snapshot");
    }

    @Test
    @DisplayName("缺少 metadata.json 的半成品目录被忽略")
    void testStartExtraction_IgnoresIncompleteSnapshot() throws Exception {
        Files.createDirectories(dropDir.resolve("snapshot_broken"));
        writeSnapshot("snapshot_ok", MODULE_A);
        LocalDropConnector connector = new LocalDropConnector("doors-dxl-drop", dropDir);

        ExtractionTask task = connector.startExtraction(request(MODULE_A), 1L);

        assertThat(connector.retrieve(task)).isEqualTo(dropDir.resolve("snapshot_ok"));
    }

    @Test
    @DisplayName("metadata 用 modulePath 键（Java 侧产物）也能匹配模块")
    void testStartExtraction_AcceptsModulePathKey() throws Exception {
        Path dir = dropDir.resolve("snapshot_oslc");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("part_0.json"), "[]");
        Files.writeString(
                dir.resolve("metadata.json"),
                "{\"batchId\":\"snapshot_oslc\",\"modulePath\":\""
                        + MODULE_A
                        + "\",\"recordCount\":0,\"partCount\":0}");
        LocalDropConnector connector = new LocalDropConnector("doors-dxl-drop", dropDir);

        ExtractionTask task = connector.startExtraction(request(MODULE_A), 1L);

        assertThat(connector.retrieve(task)).isEqualTo(dir);
    }

    /** 写一个 metadata 里完全没有模块信息的快照（旧/异构产物） */
    private void writeSnapshotWithoutModule(String name) throws IOException {
        Path dir = dropDir.resolve(name);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("part_0.json"), "[]");
        Files.writeString(
                dir.resolve("metadata.json"),
                "{\"batchId\":\"" + name + "\",\"recordCount\":0,\"partCount\":0}");
    }

    @Test
    @DisplayName("快照未声明模块时拒绝摄入（无法证明同范围，宁可失败也不静默导错）")
    void testStartExtraction_RejectsSnapshotWithoutModule() throws Exception {
        writeSnapshotWithoutModule("snapshot_nomodule");
        LocalDropConnector connector = new LocalDropConnector("doors-dxl-drop", dropDir);

        assertThatThrownBy(() -> connector.startExtraction(request(MODULE_A), 1L))
                .isInstanceOf(EdaException.class)
                .hasMessageContaining("no dropped snapshot matching scope");
    }

    @Test
    @DisplayName("整库 scope 只接受 module=DATABASE 的产物：单模块快照被拒绝（防单模块被当整库）")
    void testStartExtraction_DatabaseScope_RejectsSingleModuleSnapshot() throws Exception {
        writeSnapshot("snapshot_single", MODULE_A);
        LocalDropConnector connector = new LocalDropConnector("doors-dxl-drop", dropDir);

        // 若放行，其余 20 个模块会被全部判为 DELETE（静默数据丢失）
        assertThatThrownBy(() -> connector.startExtraction(request("DATABASE"), 1L))
                .isInstanceOf(EdaException.class)
                .hasMessageContaining("no dropped snapshot matching scope");
    }

    @Test
    @DisplayName("整库 scope 接受 module=DATABASE 的产物")
    void testStartExtraction_DatabaseScope_AcceptsDatabaseSnapshot() throws Exception {
        writeSnapshot("snapshot_db", "DATABASE");
        LocalDropConnector connector = new LocalDropConnector("doors-dxl-drop", dropDir);

        ExtractionTask task = connector.startExtraction(request("DATABASE"), 1L);

        assertThat(connector.retrieve(task)).isEqualTo(dropDir.resolve("snapshot_db"));
    }

    @Test
    @DisplayName("不匹配时错误信息列出待导入清单，便于现场定位")
    void testStartExtraction_MismatchError_ListsPending() throws Exception {
        writeSnapshot("snapshot_b", MODULE_B);
        LocalDropConnector connector = new LocalDropConnector("doors-dxl-drop", dropDir);

        assertThatThrownBy(() -> connector.startExtraction(request(MODULE_A), 1L))
                .isInstanceOf(EdaException.class)
                .hasMessageContaining("pending:")
                .hasMessageContaining("snapshot_b");
    }

    @Test
    @DisplayName("listPending 列出待导入快照及模块")
    void testListPending() throws Exception {
        writeSnapshot("snapshot_x", MODULE_A);
        LocalDropConnector connector = new LocalDropConnector("doors-dxl-drop", dropDir);

        assertThat(connector.listPending()).hasSize(1);
        assertThat(connector.listPending().get(0)).contains("snapshot_x").contains(MODULE_A);
    }
}

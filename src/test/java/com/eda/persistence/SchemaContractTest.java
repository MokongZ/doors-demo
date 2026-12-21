package com.eda.persistence;

import com.eda.persistence.entity.AcquisitionEntity;
import com.eda.persistence.entity.ChangeEntity;
import com.eda.persistence.entity.CheckpointEntity;
import com.eda.persistence.entity.ExternalBaselineEntity;
import com.eda.persistence.entity.ExternalLinkEntity;
import com.eda.persistence.entity.ExternalObjectEntity;
import com.eda.persistence.entity.ExternalViewEntity;
import com.eda.persistence.entity.RunEntity;

import com.baomidou.mybatisplus.annotation.TableName;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.sql.Connection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code db/schema.sql} 契约测试。
 *
 * <p>覆盖三件以前完全没有保护、但出错必炸的事：
 * <ol>
 *   <li>9 张表是否都存在；</li>
 *   <li><b>实体字段与表列的对应关系</b> —— 给实体加了字段却忘了改 DDL，是最典型也最难查的疏漏
 *       （运行时只在执行到该字段的 SQL 时才报"列不存在"）；</li>
 *   <li>脚本幂等（可重复执行）与关键约束（checkpoint 唯一键）。</li>
 * </ol>
 *
 * <p>数据库为 H2 的 PostgreSQL 兼容模式，执行的仍是生产同一份脚本；
 * 由于类型刻意使用标准 SQL 拼写，同一份文件也可被真实 PostgreSQL 接受（发布前置条件之一）。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("test")
@TestPropertySource(
        properties = {
            "spring.datasource.url=${EDA_TEST_DB_URL:jdbc:h2:mem:eda_schema;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}",
            "eda.snapshot.storeDir=target/test-work/schema/store",
            "eda.snapshot.dropDir=target/test-work/schema/drop"
        })
class SchemaContractTest {

    /** 执行编排层 4 表 + DOORS 数据层 4 表（对象/链接/基线/视图）+ 采集留痕 1 表 */
    private static final Set<String> EXPECTED_TABLES = Set.of(
            "acquisition_request",
            "extraction_run",
            "snapshot",
            "extraction_checkpoint",
            "external_change",
            "external_object",
            "external_link",
            "external_baseline",
            "external_view");

    /** 所有 @TableName 实体：其字段必须都能在表里找到对应列 */
    private static final List<Class<?>> ENTITIES = List.of(
            RunEntity.class,
            CheckpointEntity.class,
            ChangeEntity.class,
            ExternalObjectEntity.class,
            ExternalLinkEntity.class,
            ExternalBaselineEntity.class,
            ExternalViewEntity.class,
            AcquisitionEntity.class);

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    @DisplayName("schema：9 张表全部建出")
    void testSchema_AllTablesExist() {
        Set<String> actual = tables();
        for (String t : EXPECTED_TABLES) {
            assertTrue(actual.contains(t), "缺少表 " + t + "，实际有: " + actual);
        }
    }

    @Test
    @DisplayName("schema：每个实体字段都有对应列（防「加字段忘改 DDL」）")
    void testSchema_EntityFieldsHaveColumns() {
        Set<String> problems = new LinkedHashSet<>();
        for (Class<?> entity : ENTITIES) {
            TableName tableName = entity.getAnnotation(TableName.class);
            assertTrue(tableName != null, entity.getSimpleName() + " 缺少 @TableName");
            String table = tableName.value();
            Set<String> columns = columnsOf(table);

            for (Field f : entity.getDeclaredFields()) {
                if (f.isSynthetic() || Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                String column = toSnakeCase(f.getName());
                if (!columns.contains(column)) {
                    problems.add(table + "." + column + "（实体字段 " + f.getName() + "）");
                }
            }
        }
        assertTrue(problems.isEmpty(), "实体字段在表里找不到对应列: " + problems);
    }

    @Test
    @DisplayName("schema：同一份脚本可重复执行（幂等）")
    void testSchema_ScriptIsIdempotent() throws Exception {
        // 应用上下文启动时已执行过一次；这里再跑两次，验证 CREATE ... IF NOT EXISTS 真的幂等
        for (int i = 0; i < 2; i++) {
            try (Connection conn = jdbc.getDataSource().getConnection()) {
                ScriptUtils.executeSqlScript(conn, new ClassPathResource("db/schema.sql"));
            }
        }
        assertTrue(tables().containsAll(EXPECTED_TABLES));
    }

    @Test
    @DisplayName("schema：checkpoint 唯一键存在（并发锁正确性的前提）")
    void testSchema_CheckpointUniqueConstraint() {
        List<String> indexes = jdbc.queryForList(
                "select constraint_name from information_schema.table_constraints"
                        + " where table_name = 'extraction_checkpoint' and constraint_type = 'UNIQUE'",
                String.class);
        assertTrue(indexes.stream().anyMatch(s -> s.toLowerCase().contains("uk_checkpoint")),
                "extraction_checkpoint 必须有 uk_checkpoint (data_source_id, scope_key, access_mode)，实际: " + indexes);
    }

    @Test
    @DisplayName("schema：外键删除级联（external_change 随 run 一起删）")
    void testSchema_ExternalChangeCascadesWithRun() {
        // 插入 run + change，删 run 后 change 应随之消失
        jdbc.update("insert into extraction_run (data_source_id, scope_key, extraction_type, trigger_type, status)"
                + " values ('ds-fk', '/fk', 'FULL', 'MANUAL', 'REQUESTED')");
        Long runId = jdbc.queryForObject(
                "select max(id) from extraction_run where data_source_id = 'ds-fk'", Long.class);
        jdbc.update("insert into external_change (run_id, subject_type, change_type, source_system, source_instance_id)"
                + " values (?, 'RESOURCE', 'CREATE', 'DOORS', 'ds-fk')", runId);
        assertEquals(1, countChanges(runId));

        jdbc.update("delete from extraction_run where id = ?", runId);
        assertEquals(0, countChanges(runId), "run 删除后 external_change 应被级联删除");
    }

    private int countChanges(Long runId) {
        Integer n = jdbc.queryForObject(
                "select count(*) from external_change where run_id = ?", Integer.class, runId);
        return n == null ? 0 : n;
    }

    // ------------------------------------------------------------------

    private Set<String> tables() {
        return new HashSet<>(jdbc.queryForList(
                "select table_name from information_schema.tables where table_schema = 'public'", String.class));
    }

    private Set<String> columnsOf(String table) {
        return new HashSet<>(jdbc.queryForList(
                "select column_name from information_schema.columns where table_name = ?", String.class, table));
    }

    /** MyBatis-Plus 默认的驼峰 → 下划线映射 */
    private static String toSnakeCase(String camel) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < camel.length(); i++) {
            char c = camel.charAt(i);
            if (Character.isUpperCase(c)) {
                if (i > 0) {
                    sb.append('_');
                }
                sb.append(Character.toLowerCase(c));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}

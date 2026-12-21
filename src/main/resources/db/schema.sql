-- ============================================================================
-- eda 表结构（幂等：CREATE ... IF NOT EXISTS，可重复执行）
--   - 生产库：PostgreSQL 15（库 doors_demo）
--   - 测试库：H2 2.x 的 PostgreSQL 兼容模式（见 src/test/resources/application-test.yml）
-- 为同时兼容两者，类型一律用【标准 SQL 拼写】：
--   BIGSERIAL / TIMESTAMP WITH TIME ZONE / TEXT / CHAR(n) / BOOLEAN 均可被两者接受。
--   注意：不要写 TIMESTAMPTZ（H2 不识别）。
--
-- 分两组：
--   ① 执行编排层（4 表）：extraction_run / snapshot / extraction_checkpoint / external_change
--   ② DOORS 数据层（3 表）：external_object / external_link / external_baseline
-- ============================================================================


-- ============================================================================
-- ① 执行编排层
-- ============================================================================

-- extraction_run：一次提取执行
CREATE TABLE IF NOT EXISTS extraction_run
(
    id                   BIGSERIAL PRIMARY KEY,
    data_source_id       VARCHAR(128) NOT NULL,
    scope_key            VARCHAR(256) NOT NULL,
    extraction_type      VARCHAR(16)  NOT NULL, -- FULL / INCREMENTAL
    trigger_type         VARCHAR(16)  NOT NULL, -- SCHEDULED / MANUAL / RETRY
    snapshot_id          VARCHAR(128),
    previous_snapshot_id VARCHAR(128),
    started_at           TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    finished_at          TIMESTAMP WITH TIME ZONE,
    status               VARCHAR(16)  NOT NULL, -- REQUESTED..SUCCEEDED/FAILED/CANCELLED
    records_created      BIGINT       NOT NULL DEFAULT 0,
    records_updated      BIGINT       NOT NULL DEFAULT 0,
    records_deleted      BIGINT       NOT NULL DEFAULT 0,
    error_message        TEXT
);
CREATE INDEX IF NOT EXISTS idx_extraction_run_ds
    ON extraction_run (data_source_id, scope_key, started_at DESC);

-- snapshot：一次提取的不可变快照（数据本体在 Snapshot Store 文件目录）
CREATE TABLE IF NOT EXISTS snapshot
(
    snapshot_id      VARCHAR(128) PRIMARY KEY,
    run_id           BIGINT       NOT NULL REFERENCES extraction_run (id),
    data_source_id   VARCHAR(128) NOT NULL,
    scope_key        VARCHAR(256) NOT NULL,
    status           VARCHAR(16)  NOT NULL, -- CREATING / READY / RETENTION / DELETED
    storage_location TEXT         NOT NULL,
    checksum         CHAR(64),
    resource_count   BIGINT       NOT NULL DEFAULT 0,
    relation_count   BIGINT       NOT NULL DEFAULT 0,
    source_version   VARCHAR(128),
    created_at       TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    completed_at     TIMESTAMP WITH TIME ZONE
);
CREATE INDEX IF NOT EXISTS idx_snapshot_ds
    ON snapshot (data_source_id, scope_key, created_at DESC);

-- extraction_checkpoint：推进基线（乐观锁 status 防并发）
CREATE TABLE IF NOT EXISTS extraction_checkpoint
(
    id                        BIGSERIAL PRIMARY KEY,
    data_source_id            VARCHAR(128) NOT NULL,
    scope_key                 VARCHAR(256) NOT NULL,
    access_mode               VARCHAR(16)  NOT NULL,
    checkpoint_type           VARCHAR(16)  NOT NULL, -- SNAPSHOT / CURSOR / TIMESTAMP / NONE
    position                  TEXT,
    last_success_snapshot_id  VARCHAR(128),
    last_attempted_snapshot_id VARCHAR(128),
    last_run_id               BIGINT,
    status                    VARCHAR(16)  NOT NULL, -- IDLE / RUNNING
    error_message             TEXT,
    updated_at                TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    CONSTRAINT uk_checkpoint UNIQUE (data_source_id, scope_key, access_mode)
);

-- external_change：变更追踪（资源 + 关系双 subject，subject 定位列平铺）
-- 定位口径：source_instance_id + module_path + external_id + change_type。
--   module_path 是必需的：绝对号只在模块内唯一，整库/项目范围下不带模块会造成
--   "同一 external_id 属于哪个模块" 歧义（实测 21 模块里绝对号 1..N 大量重复）。
CREATE TABLE IF NOT EXISTS external_change
(
    id                   BIGSERIAL PRIMARY KEY,
    run_id               BIGINT      NOT NULL REFERENCES extraction_run (id) ON DELETE CASCADE,
    subject_type         VARCHAR(16) NOT NULL, -- RESOURCE / RELATION
    change_type          VARCHAR(8)  NOT NULL, -- CREATE / UPDATE / DELETE
    source_system        VARCHAR(64) NOT NULL,
    source_instance_id   VARCHAR(128) NOT NULL,
    resource_type        VARCHAR(64),
    module_path          VARCHAR(512),
    external_id          VARCHAR(255),
    target_resource_type VARCHAR(64),
    target_external_id   VARCHAR(255),
    relation_type        VARCHAR(128),
    before_hash          CHAR(64),
    after_hash           CHAR(64),
    payload_ref          VARCHAR(255)
);
CREATE INDEX IF NOT EXISTS idx_external_change_run
    ON external_change (run_id);
-- 既有库补列：CREATE TABLE IF NOT EXISTS 不会给已存在的表补列，必须单独 ALTER（PG 9.6+/H2 2.x 均支持）
ALTER TABLE external_change ADD COLUMN IF NOT EXISTS module_path VARCHAR(512);
DROP INDEX IF EXISTS idx_external_change_audit;
CREATE INDEX IF NOT EXISTS idx_external_change_audit
    ON external_change (source_instance_id, module_path, external_id, change_type, run_id);


-- ============================================================================
-- ② DOORS 数据层（查看页面/后续交付的查询底座）
-- ============================================================================

-- external_object：快照对象事实（snapshot_id 隔离，支持多快照对比）
CREATE TABLE IF NOT EXISTS external_object
(
    id                 BIGSERIAL PRIMARY KEY,
    snapshot_id        VARCHAR(128) NOT NULL,
    run_id             BIGINT       NOT NULL,
    data_source_id     VARCHAR(128) NOT NULL,
    scope_key          VARCHAR(256) NOT NULL,
    module_path        VARCHAR(512) NOT NULL,
    view_name          VARCHAR(256),
    external_id        VARCHAR(255) NOT NULL,
    absolute_number    BIGINT       NOT NULL,
    heading            TEXT,
    object_text        TEXT,
    object_level       INT,
    parent_external_id VARCHAR(255),
    parent_in_scope    BOOLEAN      NOT NULL DEFAULT true,
    deleted            BOOLEAN      NOT NULL DEFAULT false,
    modified           BOOLEAN      NOT NULL DEFAULT false,
    created_on         BIGINT,
    last_modified_on   BIGINT,
    attributes_json    TEXT,
    content_hash       CHAR(64),
    created_at         TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_external_object_snapshot
    ON external_object (snapshot_id, absolute_number);
CREATE INDEX IF NOT EXISTS idx_external_object_extid
    ON external_object (snapshot_id, external_id);
CREATE INDEX IF NOT EXISTS idx_external_object_flags
    ON external_object (snapshot_id, deleted, modified);

-- external_link：链接事实（owner = 当前对象，direction OUT/IN 区分方向）
CREATE TABLE IF NOT EXISTS external_link
(
    id                BIGSERIAL PRIMARY KEY,
    snapshot_id       VARCHAR(128) NOT NULL,
    run_id            BIGINT       NOT NULL,
    owner_external_id VARCHAR(255) NOT NULL,
    owner_abs_no      BIGINT       NOT NULL,
    direction         VARCHAR(3)   NOT NULL, -- OUT=本对象为源；IN=本对象为目标
    link_module       VARCHAR(512),          -- OUT：链接所在模块（linkset）；IN 无（DXL 限制）
    other_module      VARCHAR(512),          -- OUT=目标模块；IN=源模块
    other_abs_no      BIGINT,
    other_version     VARCHAR(64),           -- OUT 到基线的版本化目标
    relation_type     VARCHAR(128),
    created_at        TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_external_link_owner
    ON external_link (snapshot_id, owner_external_id);
CREATE INDEX IF NOT EXISTS idx_external_link_other
    ON external_link (snapshot_id, other_module, other_abs_no);

-- external_view：模块视图清单
-- 只同步【视图名】：DXL 侧列定义接口不可用（探针 p93~p96 穷举确认），无法复现列。
-- 视图是模块级元数据（一个模块 N 个视图），整库范围下按 part 归属模块写入。
CREATE TABLE IF NOT EXISTS external_view
(
    id          BIGSERIAL PRIMARY KEY,
    snapshot_id VARCHAR(128) NOT NULL,
    run_id      BIGINT       NOT NULL,
    module_path VARCHAR(512) NOT NULL,
    view_name   VARCHAR(256) NOT NULL,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_external_view_snapshot
    ON external_view (snapshot_id, module_path);

-- external_baseline：模块基线清单（模块级元数据，随快照归档）
-- DOORS 基线身份 = major.minor.suffix；annotation/created_by/baseline_date 为附加信息
-- DXL 侧只能通过函数取值：major(b)/minor(b)/suffix(b)/annotation(b)/user(b)/dateOf(b)
CREATE TABLE IF NOT EXISTS external_baseline
(
    id            BIGSERIAL PRIMARY KEY,
    snapshot_id   VARCHAR(128) NOT NULL,
    run_id        BIGINT       NOT NULL,
    module_path   VARCHAR(512) NOT NULL,
    major         VARCHAR(32),
    minor         VARCHAR(32),
    suffix        VARCHAR(32),
    label         VARCHAR(160),
    annotation    TEXT,
    created_by    VARCHAR(255),
    baseline_date VARCHAR(64),
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_external_baseline_snapshot
    ON external_baseline (snapshot_id);

-- acquisition_request：采集触发留痕（谁在什么时候触发了采集、成没成）
-- 单独一张表的原因：跨机形态下「让 DOORS 产生新快照」是一次独立事件（推任务给 agent），
-- 它不产生 extraction_run；若只写日志，无人值守时就只能靠人翻日志文件才能发现调度没在跑。
CREATE TABLE IF NOT EXISTS acquisition_request
(
    id             BIGSERIAL PRIMARY KEY,
    data_source_id VARCHAR(128) NOT NULL,
    scope_key      VARCHAR(512) NOT NULL,
    trigger_type   VARCHAR(32)  NOT NULL,
    mode           VARCHAR(32)  NOT NULL,
    outcome        VARCHAR(32)  NOT NULL,
    run_id         BIGINT,
    message        VARCHAR(1024),
    requested_at   TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_acquisition_request_recent
    ON acquisition_request (id DESC);
CREATE INDEX IF NOT EXISTS idx_acquisition_request_scope
    ON acquisition_request (data_source_id, scope_key, id DESC);

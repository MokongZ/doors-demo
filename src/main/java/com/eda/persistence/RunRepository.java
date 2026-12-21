package com.eda.persistence;

import com.eda.domain.model.ExtractionRun;

import java.util.List;
import java.util.Optional;

/** ExtractionRun 仓储（引擎唯一持久化入口；运行时默认 MyBatis-Plus 实现，测试可用内存实现） */
public interface RunRepository {

    /** 落库新 run（回填自增 id），初始状态 REQUESTED */
    ExtractionRun insert(ExtractionRun run);

    /** 状态机每步推进后的整行更新 */
    ExtractionRun update(ExtractionRun run);

    /** 按 id 查（replay 恢复用） */
    Optional<ExtractionRun> findById(long id);

    /** 最近 N 次执行（按 id 倒序） */
    List<ExtractionRun> recent(int limit);
}

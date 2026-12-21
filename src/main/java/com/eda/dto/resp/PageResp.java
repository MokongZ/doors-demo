package com.eda.dto.resp;

import java.util.List;

/** 分页结果 */
public record PageResp<T>(long total, int offset, int limit, List<T> items) {}

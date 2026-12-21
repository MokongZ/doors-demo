package com.eda.dto.resp;

import com.eda.persistence.entity.ExternalViewEntity;

/**
 * 模块视图（页面/交付用）。
 *
 * @param modulePath 视图所属模块绝对路径
 * @param viewName   视图名
 */
public record ViewResp(String modulePath, String viewName) {

    public static ViewResp from(ExternalViewEntity e) {
        return new ViewResp(e.getModulePath(), e.getViewName());
    }
}

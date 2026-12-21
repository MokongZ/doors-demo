package com.eda.web;

import com.eda.exception.ConcurrentExtractionException;
import com.eda.exception.EdaException;
import com.eda.store.SnapshotInvalidException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * REST 统一异常映射：把「客户端错误」从 500 里摘出来。
 *
 * <p>修复前的问题：{@code POST /api/extractions} 缺 {@code modulePath} 抛 IllegalArgumentException、未知 run/对象 id
 * 抛 EdaException，二者都会被兜底成 <b>500</b>，调用方无法区分「你参数错了」与「服务炸了」。
 *
 * <p>映射口径：
 *
 * <ul>
 *   <li>400 —— 参数缺失/非法、请求体不可解析、状态前置条件不满足（EdaException）
 *   <li>404 —— 目标不存在（ResponseStatusException 原样透传、静态资源缺失）
 *   <li>409 —— 同 scope 并发提取（ConcurrentExtractionException）
 *   <li>422 —— 快照产物结构与门禁校验失败（SnapshotInvalidException）
 *   <li>500 —— 其余未预期异常（对外只给通用文案，细节只进日志）
 * </ul>
 *
 * <p>响应体统一为 {@code {"status":…,"error":…,"message":…,"path":…}}，与 {@code ResponseStatusException} 的
 * ProblemDetail 形态解耦，避免页面端要兼容两种结构。
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    /** 并发提取冲突 */
    @ExceptionHandler(ConcurrentExtractionException.class)
    public ResponseEntity<Map<String, Object>> handleConflict(
            ConcurrentExtractionException e, jakarta.servlet.http.HttpServletRequest req) {
        return build(HttpStatus.CONFLICT, e.getMessage(), req);
    }

    /** 快照产物非法（结构/门禁/校验和不符） */
    @ExceptionHandler(SnapshotInvalidException.class)
    public ResponseEntity<Map<String, Object>> handleSnapshotInvalid(
            SnapshotInvalidException e, jakarta.servlet.http.HttpServletRequest req) {
        log.warn("snapshot invalid: {}", e.getMessage());
        return build(HttpStatus.UNPROCESSABLE_ENTITY, e.getMessage(), req);
    }

    /**
     * 业务前置条件不满足（如投递目录里没有可用快照、replay 的 run 状态不对）。
     *
     * <p>属于「调用方需要改输入」而非服务故障，故 400；若消息表达的是「找不到」由调用方显式抛
     * ResponseStatusException(NOT_FOUND)。
     */
    @ExceptionHandler(EdaException.class)
    public ResponseEntity<Map<String, Object>> handleEda(
            EdaException e, jakarta.servlet.http.HttpServletRequest req) {
        log.warn("business precondition failed: {}", e.getMessage());
        return build(HttpStatus.BAD_REQUEST, e.getMessage(), req);
    }

    /** 参数非法（缺 modulePath、数值越界等） */
    @ExceptionHandler({
        IllegalArgumentException.class,
        MethodArgumentTypeMismatchException.class,
        MissingServletRequestParameterException.class,
        HttpMessageNotReadableException.class
    })
    public ResponseEntity<Map<String, Object>> handleBadRequest(
            Exception e, jakarta.servlet.http.HttpServletRequest req) {
        log.warn("bad request {}: {}", req.getRequestURI(), e.getMessage());
        return build(HttpStatus.BAD_REQUEST, e.getMessage(), req);
    }

    /** 静态资源 / 未知路径 → 保持 404 语义 */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<Map<String, Object>> handleNoResource(
            NoResourceFoundException e, jakarta.servlet.http.HttpServletRequest req) {
        return build(HttpStatus.NOT_FOUND, "no such resource: " + e.getResourcePath(), req);
    }

    /**
     * 代码里显式抛出的 ResponseStatusException（当前用于 404）原样透传状态码。
     *
     * <p>必须显式声明：{@code @ExceptionHandler(Exception.class)} 的兜底会先于 Spring 内置的
     * ResponseStatusExceptionResolver 生效，不声明会把 404 变成 500。
     */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> handleStatus(
            ResponseStatusException e, jakarta.servlet.http.HttpServletRequest req) {
        return build(
                HttpStatus.valueOf(e.getStatusCode().value()),
                e.getReason() == null ? e.getMessage() : e.getReason(),
                req);
    }

    /** 兜底：未预期异常一律 500，细节只进日志（不把栈/内部信息暴露给调用方） */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleUnexpected(
            Exception e, jakarta.servlet.http.HttpServletRequest req) {
        log.error("unhandled exception on {}", req.getRequestURI(), e);
        return build(HttpStatus.INTERNAL_SERVER_ERROR, "internal error", req);
    }

    private static ResponseEntity<Map<String, Object>> build(
            HttpStatus status, String message, jakarta.servlet.http.HttpServletRequest req) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status.value());
        body.put("error", status.getReasonPhrase());
        body.put("message", message == null ? status.getReasonPhrase() : message);
        body.put("path", req == null ? null : req.getRequestURI());
        return ResponseEntity.status(status).body(body);
    }
}

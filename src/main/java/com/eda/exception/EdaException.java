package com.eda.exception;

/** 提取/集成业务异常 */
public class EdaException extends RuntimeException {
    public EdaException(String message) {
        super(message);
    }

    public EdaException(String message, Throwable cause) {
        super(message, cause);
    }
}

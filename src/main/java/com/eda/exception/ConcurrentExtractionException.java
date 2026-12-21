package com.eda.exception;

/** 同一 scope 已有运行中的提取（checkpoint 乐观锁拒绝） */
public class ConcurrentExtractionException extends EdaException {
    public ConcurrentExtractionException(String message) {
        super(message);
    }
}

package com.eda.store;

/** Snapshot 校验失败（SNAPSHOT_READY 门禁不过） */
public class SnapshotInvalidException extends RuntimeException {
    public SnapshotInvalidException(String message) {
        super(message);
    }

    public SnapshotInvalidException(String message, Throwable cause) {
        super(message, cause);
    }
}

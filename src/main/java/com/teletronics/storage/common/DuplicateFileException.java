package com.teletronics.storage.common;

public class DuplicateFileException extends RuntimeException {

    public enum Reason { FILENAME, CONTENT }

    private final Reason reason;

    public DuplicateFileException(Reason reason) {
        super(reason == Reason.FILENAME
                ? "File with the same name already exists"
                : "File with the same content already exists");
        this.reason = reason;
    }

    public Reason getReason() {
        return reason;
    }
}

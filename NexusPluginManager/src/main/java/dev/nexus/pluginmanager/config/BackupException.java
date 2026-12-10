package dev.nexus.pluginmanager.config;

/** A backup could not be created, read, verified or restored; the message says why in plain words. */
public final class BackupException extends Exception {

    public BackupException(String message) {
        super(message);
    }

    public BackupException(String message, Throwable cause) {
        super(message, cause);
    }
}

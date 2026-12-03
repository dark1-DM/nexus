package dev.nexus.core.util;

import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Wrapper around a plugin logger that adds a debug channel and masks secrets.
 * <p>
 * Every message passes through {@link #mask(String)} first, so passwords, tokens and API keys that end up in a log
 * line (for example inside a JDBC URL or an exception message) are written as {@code ****}.
 * Module loggers ({@code Nexus.api().logger(plugin)}) print debug lines while global debug mode is on or while debug
 * is switched on for that module only ({@code /nexus debug <module>}).
 */
public final class NexusLogger {

    /** key=value or key: value pairs whose value is secret. */
    private static final Pattern SECRET_PAIR = Pattern.compile(
            "(?i)((?:password|passwd|pwd|secret|token|api[-_]?key|auth|webhook)[\\w.-]*\\s*[=:]\\s*)(\"[^\"]*\"|'[^']*'|[^\\s&;,]+)");
    /** user:password@ in URLs. */
    private static final Pattern URL_CREDENTIALS = Pattern.compile("(://[^/\\s:@]+:)[^@\\s/]+@");
    /** Discord bot tokens. */
    private static final Pattern DISCORD_TOKEN = Pattern.compile("[MNO][A-Za-z\\d_-]{23,27}\\.[A-Za-z\\d_-]{6}\\.[A-Za-z\\d_-]{27,40}");
    /** Discord webhook URLs. */
    private static final Pattern DISCORD_WEBHOOK = Pattern.compile("(https://(?:\\w+\\.)?discord(?:app)?\\.com/api/webhooks/\\d+/)[\\w-]+");

    private final Logger logger;
    private final BooleanSupplier debugCheck;
    private volatile boolean debug;

    public NexusLogger(Logger logger, boolean debug) {
        this.logger = logger;
        this.debug = debug;
        this.debugCheck = null;
    }

    /** A logger whose debug output follows {@code debugCheck} (used for module loggers). */
    public NexusLogger(Logger logger, BooleanSupplier debugCheck) {
        this.logger = logger;
        this.debugCheck = debugCheck;
    }

    /** Replaces passwords, tokens and keys in {@code text} with {@code ****}. */
    public static String mask(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String out = DISCORD_WEBHOOK.matcher(text).replaceAll("$1****");
        out = DISCORD_TOKEN.matcher(out).replaceAll("****");
        out = URL_CREDENTIALS.matcher(out).replaceAll("$1****@");
        Matcher m = SECRET_PAIR.matcher(out);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1) + "****"));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    public void setDebug(boolean debug) {
        this.debug = debug;
    }

    public boolean isDebug() {
        return debugCheck != null ? debugCheck.getAsBoolean() : debug;
    }

    public void info(String message) {
        logger.info(mask(message));
    }

    public void warn(String message) {
        logger.warning(mask(message));
    }

    public void warn(String message, Throwable throwable) {
        logger.log(Level.WARNING, mask(message), wrap(throwable));
    }

    public void error(String message, Throwable throwable) {
        logger.log(Level.SEVERE, mask(message), wrap(throwable));
    }

    public void error(String message) {
        logger.severe(mask(message));
    }

    public void debug(String message) {
        if (isDebug()) {
            logger.info("[debug] " + mask(message));
        }
    }

    private static Throwable wrap(Throwable throwable) {
        return throwable == null ? null : new MaskedThrowable(throwable);
    }

    public Logger raw() {
        return logger;
    }

    /** Re-wraps a throwable so its message is masked while the stack trace stays intact. */
    static final class MaskedThrowable extends Throwable {
        MaskedThrowable(Throwable original) {
            super(original == null ? null : original.getClass().getName() + ": " + mask(original.getMessage()),
                    original == null ? null : maskCause(original.getCause()), false, true);
            if (original != null) {
                setStackTrace(original.getStackTrace());
            }
        }

        private static Throwable maskCause(Throwable cause) {
            return cause == null ? null : new MaskedThrowable(cause);
        }

        @Override
        public String toString() {
            return getMessage() == null ? "Throwable" : getMessage();
        }
    }
}

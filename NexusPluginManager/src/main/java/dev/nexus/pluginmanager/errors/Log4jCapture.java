package dev.nexus.pluginmanager.errors;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.Appender;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.Property;

/**
 * Feeds warnings and errors from the server's log4j logging into an {@link ErrorCollector}. It adds one appender to the
 * root logger and removes it again on {@link #close()}; it does not change any existing appender, level or log file.
 * Entries logged by NexusPluginManager itself are ignored so it can never feed on its own output.
 */
public final class Log4jCapture implements AutoCloseable {

    private static final java.util.concurrent.atomic.AtomicInteger COUNTER = new java.util.concurrent.atomic.AtomicInteger();

    private final ErrorCollector collector;
    private final String ownLogger;
    private final String appenderName = "NexusPluginManagerErrors-" + COUNTER.incrementAndGet();
    private final Appender appender;
    private final LoggerContext context;
    private boolean installed;

    /**
     * @param collector where entries go
     * @param ownLogger logger name to ignore (this plugin's own logger name)
     */
    public Log4jCapture(ErrorCollector collector, String ownLogger) {
        this.collector = collector;
        this.ownLogger = ownLogger;
        this.context = (LoggerContext) LogManager.getContext(false);
        this.appender = new AbstractAppender(appenderName, null, null, true, Property.EMPTY_ARRAY) {
            @Override
            public void append(LogEvent event) {
                handle(event);
            }
        };
    }

    /** Starts capturing WARN and more severe entries. */
    public synchronized void install() {
        if (installed) {
            return;
        }
        Configuration configuration = context.getConfiguration();
        appender.start();
        configuration.addAppender(appender);
        configuration.getRootLogger().addAppender(appender, Level.WARN, null);
        context.updateLoggers();
        installed = true;
    }

    void handle(LogEvent event) {
        try {
            if (!event.getLevel().isMoreSpecificThan(Level.WARN)) {
                return;
            }
            String logger = event.getLoggerName();
            if (logger != null && logger.equals(ownLogger)) {
                return;
            }
            String level = event.getLevel().isMoreSpecificThan(Level.ERROR) ? "ERROR" : "WARN";
            collector.record(level, logger, event.getMessage() == null ? "" : event.getMessage().getFormattedMessage(),
                    event.getThrown());
        } catch (RuntimeException e) {
            // Logging must never fail because of the monitor; this entry is dropped.
        }
    }

    /** Stops capturing and removes the appender. */
    @Override
    public synchronized void close() {
        if (!installed) {
            return;
        }
        Configuration configuration = context.getConfiguration();
        configuration.getRootLogger().removeAppender(appenderName);
        configuration.getAppenders().remove(appenderName);
        appender.stop();
        context.updateLoggers();
        installed = false;
    }

    /** True while the appender is attached. */
    public synchronized boolean installed() {
        return installed;
    }
}

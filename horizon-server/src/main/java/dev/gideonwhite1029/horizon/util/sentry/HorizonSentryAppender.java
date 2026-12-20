package dev.gideonwhite1029.horizon.util.sentry;

import com.google.common.reflect.TypeToken;
import com.google.gson.Gson;
import dev.gideonwhite1029.horizon.HorizonConfig;
import io.sentry.Breadcrumb;
import io.sentry.Sentry;
import io.sentry.SentryEvent;
import io.sentry.SentryLevel;
import io.sentry.protocol.Message;
import io.sentry.protocol.User;

import java.lang.reflect.Type;
import java.util.Map;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Marker;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.filter.AbstractFilter;

/**
 * Log4j appender forwarding log events and breadcrumbs to Sentry.
 */
public class HorizonSentryAppender extends AbstractAppender {

    private static final org.apache.logging.log4j.Logger LOGGER = LogManager.getLogger(HorizonSentryAppender.class.getSimpleName());
    private static final Gson GSON = new Gson();
    private static final Type EVENT_FIELDS_TYPE = new TypeToken<Map<String, String>>() {
    }.getType();
    private static final String CONTEXT_PLAYER_ID = "horizonsentry_playerid";
    private static final String CONTEXT_PLAYER_NAME = "horizonsentry_playername";
    private static final String CONTEXT_PLUGIN_NAME = "horizonsentry_pluginname";
    private static final String CONTEXT_PLUGIN_VERSION = "horizonsentry_pluginversion";
    private static final String CONTEXT_EVENT_DATA = "horizonsentry_eventdata";
    private static final String IGNORED_LOGGER_PREFIX = "dev.gideonwhite1029.horizon.sentry";

    private final Level logLevel;

    public HorizonSentryAppender(Level logLevel) {
        super("HorizonSentryAdapter", new SentryFilter(), null);
        this.logLevel = logLevel;
    }

    @Override
    public void append(LogEvent logEvent) {
        try {
            final boolean sendAsException = logEvent.getLevel().isMoreSpecificThan(logLevel)
                    && (logEvent.getThrown() != null || !HorizonConfig.onlyLogThrown);
            if (sendAsException) {
                logException(logEvent);
            } else {
                logBreadcrumb(logEvent);
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to log event with sentry", e);
        }
    }

    private void logException(LogEvent e) {
        SentryEvent event = new SentryEvent(e.getThrown());

        Message sentryMessage = new Message();
        sentryMessage.setMessage(formatMessage(e));
        event.setMessage(sentryMessage);

        event.setLevel(getLevel(e.getLevel()));
        event.setLogger(e.getLoggerName());
        event.setTransaction(e.getLoggerName());
        event.setExtra("thread_name", e.getThreadName());

        final String playerId = contextValue(e, CONTEXT_PLAYER_ID);
        if (playerId != null) {
            User user = new User();
            user.setId(playerId);
            user.setUsername(contextValue(e, CONTEXT_PLAYER_NAME));
            event.setUser(user);
        }

        final String pluginName = contextValue(e, CONTEXT_PLUGIN_NAME);
        if (pluginName != null) {
            event.setExtra("plugin.name", pluginName);
            event.setExtra("plugin.version", contextValue(e, CONTEXT_PLUGIN_VERSION));
            event.setTransaction(pluginName);
        }

        final String eventData = contextValue(e, CONTEXT_EVENT_DATA);
        if (eventData != null) {
            Map<String, String> eventFields = GSON.fromJson(eventData, EVENT_FIELDS_TYPE);
            if (eventFields != null) {
                event.setExtra("event", eventFields);
            }
        }

        Sentry.captureEvent(event);
    }

    private void logBreadcrumb(LogEvent e) {
        Breadcrumb breadcrumb = new Breadcrumb();

        breadcrumb.setLevel(getLevel(e.getLevel()));
        breadcrumb.setCategory(e.getLoggerName());
        breadcrumb.setType(e.getLoggerName());
        breadcrumb.setMessage(formatMessage(e));

        Sentry.addBreadcrumb(breadcrumb);
    }

    private static String formatMessage(LogEvent e) {
        return e.getMessage() != null ? e.getMessage().getFormattedMessage() : "";
    }

    private static String contextValue(LogEvent e, String key) {
        return e.getContextData() != null ? e.getContextData().getValue(key) : null;
    }

    private SentryLevel getLevel(Level level) {
        return switch (level.getStandardLevel()) {
            case TRACE, DEBUG -> SentryLevel.DEBUG;
            case WARN -> SentryLevel.WARNING;
            case ERROR -> SentryLevel.ERROR;
            case FATAL -> SentryLevel.FATAL;
            default -> SentryLevel.INFO;
        };
    }

    private static class SentryFilter extends AbstractFilter {

        @Override
        public Result filter(Logger logger, org.apache.logging.log4j.Level level, Marker marker, String msg,
                             Object... params) {
            return this.filter(logger.getName());
        }

        @Override
        public Result filter(Logger logger, org.apache.logging.log4j.Level level, Marker marker, Object msg, Throwable t) {
            return this.filter(logger.getName());
        }

        @Override
        public Result filter(LogEvent event) {
            return this.filter(event == null ? null : event.getLoggerName());
        }

        private Result filter(String loggerName) {
            return loggerName != null && loggerName.startsWith(IGNORED_LOGGER_PREFIX) ? Result.DENY
                    : Result.NEUTRAL;
        }
    }
}

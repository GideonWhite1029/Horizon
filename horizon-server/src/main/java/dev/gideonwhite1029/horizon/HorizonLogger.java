package dev.gideonwhite1029.horizon;

import org.bukkit.Bukkit;

import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Shared logger for Horizon, forwarding to the server logger configured by
 * Bukkit while retaining the Horizon logger name.
 */
public final class HorizonLogger extends Logger {
    public static final HorizonLogger LOGGER = new HorizonLogger();

    private HorizonLogger() {
        super("Horizon", null);
        setParent(Bukkit.getLogger());
        setLevel(Level.ALL);
    }

    public void severe(String msg, Throwable throwable) {
        this.log(Level.SEVERE, msg, throwable);
    }

    public void warning(String msg, Throwable throwable) {
        this.log(Level.WARNING, msg, throwable);
    }

}
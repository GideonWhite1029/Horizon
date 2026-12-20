package dev.gideonwhite1029.horizon.protocol.core;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Implemented by protocol modules discovered and registered by
 * {@link HorizonProtocolManager}.
 */
public interface HorizonProtocol {

    /** Returns whether this protocol should handle events and packets. */
    boolean isActive();

    /** Returns the ticker interval in server ticks for the given ticker id. */
    default int tickerInterval(String tickerID) {
        return 1;
    }

    /** Declares the namespace(s) handled by the annotated protocol class. */
    @Target(ElementType.TYPE)
    @Retention(RetentionPolicy.RUNTIME)
    @interface Register {
        String namespace();
    }
}

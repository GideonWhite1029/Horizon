package dev.gideonwhite1029.horizon.util;

import java.util.Iterator;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

import org.jetbrains.annotations.NotNull;

/**
 * Adapts either a reusable {@link Iterable} or a single-use {@link Iterator} to {@link Iterable}.
 */
public final class IterableWrapper<T> implements Iterable<T> {

    private final Iterable<T> iterable;

    /**
     * Creates a single-use iterable over the provided iterator. Requesting a second iterator throws.
     */
    public IterableWrapper(Iterator<T> iterator) {
        Objects.requireNonNull(iterator, "iterator");
        final AtomicBoolean iteratorRequested = new AtomicBoolean(false);
        this.iterable = () -> {
            if (!iteratorRequested.compareAndSet(false, true)) {
                throw new IllegalStateException("IterableWrapper backed by an Iterator can only be iterated once");
            }
            return iterator;
        };
    }

    /**
     * Creates a reusable iterable delegating to the provided source.
     */
    public IterableWrapper(Iterable<T> iterable) {
        this.iterable = Objects.requireNonNull(iterable, "iterable");
    }

    @NotNull
    @Override
    public Iterator<T> iterator() {
        return iterable.iterator();
    }

}

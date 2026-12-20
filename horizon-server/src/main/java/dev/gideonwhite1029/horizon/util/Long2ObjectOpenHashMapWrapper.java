package dev.gideonwhite1029.horizon.util;

import it.unimi.dsi.fastutil.longs.AbstractLong2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.objects.AbstractObjectSet;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.objects.ObjectSet;

import java.util.Iterator;
import java.util.Map;
import java.util.Objects;

/**
 * Long-keyed view backed by an existing {@link Map}, delegating all storage to it.
 */
public class Long2ObjectOpenHashMapWrapper<V> extends AbstractLong2ObjectMap<V> {

    private static final long serialVersionUID = 1L;

    private final Map<Long, V> backingMap;

    public Long2ObjectOpenHashMapWrapper(Map<Long, V> map) {
        this.backingMap = Objects.requireNonNull(map, "map");
    }

    @Override
    public V get(long key) {
        final V value = backingMap.get(key);
        return value != null || backingMap.containsKey(key) ? value : defRetValue;
    }

    @Override
    public boolean containsKey(long key) {
        return backingMap.containsKey(key);
    }

    @Override
    public V put(long key, V value) {
        final boolean existed = backingMap.containsKey(key);
        final V previous = backingMap.put(key, value);
        return existed ? previous : defRetValue;
    }

    @Override
    public V remove(long key) {
        if (!backingMap.containsKey(key)) {
            return defRetValue;
        }
        return backingMap.remove(key);
    }

    @Override
    public void clear() {
        backingMap.clear();
    }

    @Override
    public int size() {
        return backingMap.size();
    }

    @Override
    public boolean isEmpty() {
        return backingMap.isEmpty();
    }

    @Override
    public boolean containsValue(Object value) {
        return backingMap.containsValue(value);
    }

    @Override
    public void putAll(Map<? extends Long, ? extends V> map) {
        backingMap.putAll(map);
    }

    @Override
    public ObjectSet<Long2ObjectMap.Entry<V>> long2ObjectEntrySet() {
        return new EntrySet();
    }

    @Override
    public boolean equals(Object object) {
        if (this == object) {
            return true;
        }
        return backingMap.equals(object);
    }

    @Override
    public int hashCode() {
        return backingMap.hashCode();
    }

    @Override
    public String toString() {
        return backingMap.toString();
    }

    private final class EntrySet extends AbstractObjectSet<Long2ObjectMap.Entry<V>> implements Long2ObjectMap.FastEntrySet<V> {

        @Override
        public ObjectIterator<Long2ObjectMap.Entry<V>> iterator() {
            final Iterator<Map.Entry<Long, V>> iterator = backingMap.entrySet().iterator();
            return new ObjectIterator<>() {
                @Override
                public boolean hasNext() {
                    return iterator.hasNext();
                }

                @Override
                public Long2ObjectMap.Entry<V> next() {
                    return new MapEntry(iterator.next());
                }

                @Override
                public void remove() {
                    iterator.remove();
                }
            };
        }

        @Override
        public ObjectIterator<Long2ObjectMap.Entry<V>> fastIterator() {
            return iterator();
        }

        @Override
        public int size() {
            return backingMap.size();
        }

        @Override
        public void clear() {
            backingMap.clear();
        }

        @Override
        public boolean contains(Object object) {
            if (!(object instanceof Long2ObjectMap.Entry<?> entry)) {
                return false;
            }
            final Long key = entry.getLongKey();
            return backingMap.containsKey(key) && Objects.equals(backingMap.get(key), entry.getValue());
        }

        @Override
        public boolean remove(Object object) {
            if (!(object instanceof Long2ObjectMap.Entry<?> entry)) {
                return false;
            }
            final Long key = entry.getLongKey();
            if (!backingMap.containsKey(key) || !Objects.equals(backingMap.get(key), entry.getValue())) {
                return false;
            }
            backingMap.remove(key);
            return true;
        }
    }

    private final class MapEntry implements Long2ObjectMap.Entry<V> {

        private final Map.Entry<Long, V> delegate;

        private MapEntry(Map.Entry<Long, V> delegate) {
            this.delegate = delegate;
        }

        @Override
        public long getLongKey() {
            return delegate.getKey();
        }

        @Override
        public V getValue() {
            return delegate.getValue();
        }

        @Override
        public V setValue(V value) {
            return delegate.setValue(value);
        }

        @Override
        public boolean equals(Object object) {
            if (this == object) {
                return true;
            }
            if (!(object instanceof Map.Entry<?, ?> other)) {
                return false;
            }
            return Objects.equals(getLongKey(), other.getKey()) && Objects.equals(getValue(), other.getValue());
        }

        @Override
        public int hashCode() {
            return Long.hashCode(getLongKey()) ^ Objects.hashCode(getValue());
        }

        @Override
        public String toString() {
            return getLongKey() + "=" + getValue();
        }
    }
}

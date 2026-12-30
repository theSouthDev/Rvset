package com.rvset.hook;

import java.lang.ref.WeakReference;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Weak object registry: hook events and field reads return ref ids, and later
 * RPC calls can invoke methods / read fields on those objects.
 */
final class RefStore {

    private static final int MAX_REFS = 20000;

    private static final LinkedHashMap<Long, WeakReference<Object>> REFS =
            new LinkedHashMap<Long, WeakReference<Object>>(256, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Long, WeakReference<Object>> eldest) {
                    return size() > MAX_REFS;
                }
            };

    private static final AtomicLong NEXT = new AtomicLong(1);

    private RefStore() {
    }

    static synchronized long put(Object o) {
        long id = NEXT.getAndIncrement();
        REFS.put(id, new WeakReference<>(o));
        return id;
    }

    static synchronized Object get(long id) {
        WeakReference<Object> w = REFS.get(id);
        return w == null ? null : w.get();
    }

    static synchronized int size() {
        return REFS.size();
    }

    static synchronized void clear() {
        REFS.clear();
    }
}

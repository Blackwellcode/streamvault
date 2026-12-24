package android.util;

import java.util.TreeMap;

/** Working stand-in for the stub in android.jar, so that Media3's {@code Player.Commands} can be built in JVM tests. */
public class SparseBooleanArray {
    private final TreeMap<Integer, Boolean> values = new TreeMap<>();

    public void append(int key, boolean value) {
        values.put(key, value);
    }

    public void put(int key, boolean value) {
        values.put(key, value);
    }

    public void delete(int key) {
        values.remove(key);
    }

    public boolean get(int key) {
        return get(key, false);
    }

    public boolean get(int key, boolean fallback) {
        return values.getOrDefault(key, fallback);
    }

    public int size() {
        return values.size();
    }

    public int keyAt(int index) {
        return values.keySet().stream().skip(index).findFirst().orElseThrow(IndexOutOfBoundsException::new);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof SparseBooleanArray && values.equals(((SparseBooleanArray) other).values);
    }

    @Override
    public int hashCode() {
        return values.hashCode();
    }
}

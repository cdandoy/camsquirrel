package camsquirrel.store;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;

/** A remote place for the recordings. */
public interface SegmentStore {
    /** {@code size}: in bytes. */
    record Item(String key, long size) {
    }

    /** @param lockUntil nobody can delete the object before this time. Null: no lock. */
    void put(String key, byte[] content, @Nullable Instant lockUntil) throws IOException;

    byte[] read(String key) throws IOException;

    byte[] read(String key, long offset, int length) throws IOException;

    /** Also its old versions, if the store keeps them. */
    void delete(String key) throws IOException;

    /** Lists the objects in portions. If the store keeps old versions, also those that someone deleted: they are visible again after this. */
    void list(String prefix, Consumer<List<Item>> portion) throws IOException;
}

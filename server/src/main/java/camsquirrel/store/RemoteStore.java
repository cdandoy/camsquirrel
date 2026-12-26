package camsquirrel.store;

import java.util.concurrent.locks.Lock;

/** The remote store with its present settings, which can change at any time. */
public interface RemoteStore extends SegmentStore {
    /** New recordings go to the store. */
    boolean uploads();

    /** The store is known: it can have recordings, also when {@link #uploads()} is false. */
    boolean configured();

    /** The store refuses to delete new recordings before the end of their retention. */
    boolean locks();

    /** Hold this from the access to the store until the database knows the result. Otherwise the store can change in between. */
    Lock lock();
}

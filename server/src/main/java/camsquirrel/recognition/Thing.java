package camsquirrel.recognition;

import java.util.Set;

/** What the recognition looks for, with the class numbers of the COCO data set. */
public enum Thing {
    PERSON(0),
    /** A cat or a dog. */
    PET(15, 16),
    /** Also a bus or a truck: a van is often taken for one of them. */
    CAR(2, 5, 7);

    final Set<Integer> classes;

    Thing(Integer... classes) {
        this.classes = Set.of(classes);
    }
}

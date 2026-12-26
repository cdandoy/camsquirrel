package camsquirrel.auth;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Who can call an endpoint. Without this annotation: only administrators, and a change also needs the password
 * of the last {@link Sessions#UNLOCKED} minutes.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface Access {
    enum Level {
        /** Everybody, without a login. */
        PUBLIC,
        /** All users. The endpoint itself checks the camera, see {@link User#requireCamera}. */
        USER,
        /** All users, but only with the password of the last {@link Sessions#UNLOCKED} minutes. */
        USER_WITH_PASSWORD,
        /** Administrators, also for a change without the password again. */
        ADMIN
    }

    Level value();
}

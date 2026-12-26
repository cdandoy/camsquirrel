package camsquirrel.auth;

import camsquirrel.InputException;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;

/**
 * QR codes for a new user, for a new password of an existing one, or for another device of the same person. Only the first device that opens a code can use it.
 * A new user needs two things, in any order: a name and a password from the new device, and the permissions from the
 * administrator. In memory only: a restart of the server cancels them.
 */
@Singleton
class Invites {
    private static final long OPEN_MS = Duration.ofMinutes(10).toMillis();
    private static final long SCANNED_MS = Duration.ofMinutes(30).toMillis();

    /** The person has it on the screen and the phone in the hand. */
    private static final long DEVICE_MS = Duration.ofMinutes(2).toMillis();

    enum Kind {
        NEW_USER,
        NEW_PASSWORD,
        /** Signs the device in as the person who shows the code. The user and the password stay as they are. */
        DEVICE
    }

    enum State {
        /** Nobody has scanned the code. */
        OPEN,
        /** The new device shows the form for the name and the password. */
        SCANNED,
        /** The new device has sent its form, the permissions are missing. */
        NAMED,
        DONE
    }

    private static final class Invite {
        final String token = Tokens.random();
        final Kind kind;
        final long createdBy;
        /** The existing user, or null for a new one. */
        final @Nullable User user;
        long expiresAt;
        @Nullable String claim;
        @Nullable String name;
        @Nullable String passwordHash;
        @Nullable Permissions permissions;
        @Nullable User result;
        @Nullable String device;

        Invite(Kind kind, long createdBy, @Nullable User user, long expiresAt) {
            this.kind = kind;
            this.createdBy = createdBy;
            this.user = user;
            this.expiresAt = expiresAt;
        }

        State state() {
            return result != null ? State.DONE : claim == null ? State.OPEN : name == null ? State.SCANNED : State.NAMED;
        }
    }

    /** {@code token} is the secret of the QR code. */
    record Created(String id, String token, long expiresAt) {
    }

    /** {@code name}: of the new user when it is known, or of the existing user. */
    record Progress(State state, @Nullable String name, Kind kind, boolean permitted) {
    }

    /** {@code claim}: the secret of the device that scanned the code. */
    record Scan(String claim, Progress progress) {
    }

    private final UserRepository users;
    private final Clock clock;
    private final Map<String, Invite> invites = new HashMap<>();

    @jakarta.inject.Inject
    Invites(UserRepository users) {
        this(users, Clock.systemUTC());
    }

    Invites(UserRepository users, Clock clock) {
        this.users = users;
        this.clock = clock;
    }

    synchronized Created create(User admin, @Nullable Long userId) {
        removeOld();
        User user = userId == null ? null : users.find(userId).orElseThrow(() -> new InputException("This user does not exist any more."));
        return add(new Invite(user == null ? Kind.NEW_USER : Kind.NEW_PASSWORD, admin.id(), user, clock.millis() + OPEN_MS));
    }

    synchronized Created createForDevice(User user) {
        removeOld();
        cancelDevices(user.id()); // Only the last one is on a screen.
        return add(new Invite(Kind.DEVICE, user.id(), user, clock.millis() + DEVICE_MS));
    }

    private Created add(Invite invite) {
        String id = Tokens.random();
        invites.put(id, invite);
        return new Created(id, invite.token, invite.expiresAt);
    }

    synchronized Progress progress(String id) {
        return progress(byId(id));
    }

    /** The device that has used the code, or null. Only for the person who shows the code. */
    synchronized @Nullable String device(User user, String id) {
        Invite invite = byId(id);
        if (invite.kind != Kind.DEVICE || invite.createdBy != user.id()) throw ended();
        return invite.device;
    }

    synchronized void cancelDevice(User user, String id) {
        invites.computeIfPresent(id, (k, i) -> i.kind == Kind.DEVICE && i.createdBy == user.id() ? null : i);
    }

    /** With the other sessions of a user, their open codes must end too. */
    synchronized void cancelDevices(long userId) {
        invites.values().removeIf(i -> i.kind == Kind.DEVICE && i.createdBy == userId);
    }

    synchronized Progress permit(String id, Permissions permissions) {
        Invite invite = byId(id);
        if (invite.kind != Kind.NEW_USER || invite.result != null) throw new InputException("This code is not for a new user.");
        invite.permissions = permissions;
        finish(invite);
        return progress(invite);
    }

    synchronized void cancel(String id) {
        invites.remove(id);
    }

    /** A former administrator must not add anybody. */
    synchronized void cancelAll(long createdBy) {
        invites.values().removeIf(i -> i.createdBy == createdBy);
    }

    /** {@code device}: its name, for the person who shows the code. */
    synchronized Scan scan(@Nullable String token, @Nullable String device) {
        Invite invite = find(i -> token != null && Tokens.same(i.token, token));
        if (invite.claim != null) throw new InputException("Another device has used this QR code. Ask for a new one.");
        if (invite.kind == Kind.DEVICE) {
            invite.result = users.find(invite.createdBy).orElseThrow(Invites::ended);
            invite.device = deviceName(device);
        }
        invite.claim = Tokens.random();
        invite.expiresAt = clock.millis() + SCANNED_MS;
        return new Scan(invite.claim, progress(invite));
    }

    synchronized Progress complete(@Nullable String claim, @Nullable String name, @Nullable String password) {
        Invite invite = byClaim(claim);
        if (invite.state() != State.SCANNED) return progress(invite);
        String checked = invite.user != null ? invite.user.name() : UserRepository.checkedName(name);
        if (invite.user == null && users.find(checked).isPresent()) throw new InputException("Another user has this name.");
        invite.passwordHash = Passwords.hash(Passwords.checked(password));
        invite.name = checked;
        finish(invite);
        return progress(invite);
    }

    synchronized Progress claimed(@Nullable String claim) {
        return progress(byClaim(claim));
    }

    /** The user, one time, when everything is done. */
    synchronized @Nullable User take(@Nullable String claim) {
        Invite invite = byClaim(claim);
        if (invite.result == null) return null;
        invite.claim = "";
        return invite.result;
    }

    private static String deviceName(@Nullable String name) {
        String clean = name == null ? "" : name.replaceAll("\\p{C}", "").strip();
        return clean.isEmpty() ? "A device" : clean.length() > 60 ? clean.substring(0, 60) : clean;
    }

    private void finish(Invite invite) {
        if (invite.name == null || invite.passwordHash == null) return;
        if (invite.user != null) {
            if (users.find(invite.user.id()).isEmpty()) throw new InputException("This user does not exist any more.");
            users.setPassword(invite.user.id(), invite.passwordHash);
            invite.result = invite.user;
        } else if (invite.permissions != null) {
            try {
                invite.result = users.insert(invite.name, invite.passwordHash, invite.permissions);
            } catch (InputException e) {
                invite.name = null; // Taken in the meantime: the new device shows its form again.
                throw e;
            }
        }
    }

    private static Progress progress(Invite i) {
        return new Progress(i.state(), i.user != null ? i.user.name() : i.name, i.kind, i.permissions != null);
    }

    private Invite byId(String id) {
        removeOld();
        Invite invite = invites.get(id);
        if (invite == null) throw ended();
        return invite;
    }

    private Invite byClaim(@Nullable String claim) {
        return find(i -> claim != null && !claim.isEmpty() && i.claim != null && Tokens.same(i.claim, claim));
    }

    private Invite find(Predicate<Invite> condition) {
        removeOld();
        return invites.values().stream().filter(condition).findFirst().orElseThrow(Invites::ended);
    }

    private static InputException ended() {
        return new InputException("This QR code is not valid any more. Ask for a new one.");
    }

    private void removeOld() {
        invites.values().removeIf(i -> i.expiresAt < clock.millis());
    }
}

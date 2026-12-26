package camsquirrel.auth;

import io.micronaut.http.HttpMethod;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.RequestFilter;
import io.micronaut.http.annotation.ServerFilter;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.web.router.RouteAttributes;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Refuses each request that its endpoint does not allow, see {@link Access}. */
@ServerFilter(ServerFilter.MATCH_ALL_PATTERN)
class AuthFilter {
    private static final Set<HttpMethod> READ_ONLY = Set.of(HttpMethod.GET, HttpMethod.HEAD, HttpMethod.OPTIONS);
    private final Sessions sessions;

    AuthFilter(Sessions sessions) {
        this.sessions = sessions;
    }

    @RequestFilter
    @ExecuteOn(TaskExecutors.BLOCKING)
    @Nullable HttpResponse<?> check(HttpRequest<?> request) {
        if (!READ_ONLY.contains(request.getMethod()) && isForeign(request)) return refuse(HttpStatus.FORBIDDEN, "Another site sent this request.");
        if (request.getPath().startsWith("/internal") && !Client.isThisComputer(request)) return refuse(HttpStatus.NOT_FOUND, "Not found");
        Access.@Nullable Level level = RouteAttributes.getRouteMatch(request)
                .flatMap(r -> r.getAnnotationMetadata().enumValue(Access.class, Access.Level.class)).orElse(null);
        Optional<User> user = sessions.user(request);
        user.ifPresent(u -> request.setAttribute(User.ATTRIBUTE, u));
        if (level == Access.Level.PUBLIC) return null;
        if (user.isEmpty()) return refuse(HttpStatus.UNAUTHORIZED, "Sign in first.");
        if (level == Access.Level.USER) return null;
        if (level == Access.Level.USER_WITH_PASSWORD) return sessions.unlockedSeconds(request) > 0 ? null : askPassword();
        if (!user.get().admin()) return refuse(HttpStatus.FORBIDDEN, "Only an administrator can do this.");
        if (level == Access.Level.ADMIN || READ_ONLY.contains(request.getMethod()) || sessions.unlockedSeconds(request) > 0) return null;
        return askPassword();
    }

    /** The page asks for the password, and then sends the request again. */
    private static HttpResponse<?> askPassword() {
        return HttpResponse.status(HttpStatus.FORBIDDEN).body(Map.of("message", "Enter your password to change this.", "locked", true));
    }

    /** The cookie alone does not stop a page on another port of the same computer. */
    private static boolean isForeign(HttpRequest<?> request) {
        String origin = request.getHeaders().get("Origin");
        if (origin == null) return false; // Not a browser.
        try {
            return !request.getHeaders().get("Host", String.class, "").equalsIgnoreCase(URI.create(origin).getAuthority());
        } catch (IllegalArgumentException e) {
            return true;
        }
    }

    private static HttpResponse<?> refuse(HttpStatus status, String message) {
        return HttpResponse.status(status).body(Map.of("message", message));
    }
}

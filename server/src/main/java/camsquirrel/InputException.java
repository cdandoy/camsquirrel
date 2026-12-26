package camsquirrel;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.server.exceptions.ExceptionHandler;
import jakarta.inject.Singleton;

import java.util.Map;

/** The user can correct this. The message is for the page. */
public class InputException extends RuntimeException {
    public InputException(String message) {
        super(message);
    }

    @Singleton
    static class Handler implements ExceptionHandler<InputException, HttpResponse<?>> {
        @Override
        public HttpResponse<?> handle(HttpRequest request, InputException e) {
            return HttpResponse.badRequest(Map.of("message", e.getMessage()));
        }
    }
}

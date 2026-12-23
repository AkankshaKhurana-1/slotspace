package dev.slotspace.web.advice;

import dev.slotspace.support.AccessDeniedDomainException;
import dev.slotspace.support.NotFoundException;
import dev.slotspace.support.TooManyAttemptsException;
import dev.slotspace.support.ValidationException;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.BindException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.HttpMediaTypeException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.time.Instant;
import java.util.Map;

/**
 * One place for expected failures. API paths get JSON, pages get a rendered
 * error view. Error text says what went wrong and what to do, and never leaks
 * a stack trace or an internal identifier.
 */
@ControllerAdvice
public class WebExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(WebExceptionHandler.class);

    @ExceptionHandler(NotFoundException.class)
    public Object notFound(NotFoundException e, HttpServletRequest request) {
        return respond(request, HttpStatus.NOT_FOUND, e.getMessage(), "error/404");
    }

    /** An address nothing answers to is a 404, not a fault at our end. */
    @ExceptionHandler(NoResourceFoundException.class)
    public Object noSuchPage(NoResourceFoundException e, HttpServletRequest request) {
        return respond(request, HttpStatus.NOT_FOUND, "There is no page at this address.", "error/404");
    }

    @ExceptionHandler({MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class, BindException.class})
    public Object malformed(Exception e, HttpServletRequest request) {
        return respond(request, HttpStatus.BAD_REQUEST,
                "Part of that address or form was missing or not understood.", "error/400");
    }

    @ExceptionHandler(TooManyAttemptsException.class)
    public Object tooMany(TooManyAttemptsException e, HttpServletRequest request) {
        return respond(request, HttpStatus.TOO_MANY_REQUESTS, e.getMessage(), "error/429");
    }

    /** The wrong method or a kind of content nothing here reads: the caller's mistake, not a fault at our end. */
    @ExceptionHandler({HttpRequestMethodNotSupportedException.class, HttpMediaTypeException.class})
    public Object notLikeThat(Exception e, HttpServletRequest request) {
        HttpStatus status = HttpStatus.valueOf(((ErrorResponse) e).getStatusCode().value());
        return respond(request, status, "This address does not work that way.", "error/400");
    }

    @ExceptionHandler(ValidationException.class)
    public Object invalid(ValidationException e, HttpServletRequest request) {
        return respond(request, HttpStatus.BAD_REQUEST, e.getMessage(), "error/400");
    }

    @ExceptionHandler({AccessDeniedDomainException.class, AccessDeniedException.class})
    public Object denied(Exception e, HttpServletRequest request) {
        return respond(request, HttpStatus.FORBIDDEN,
                "You do not have access to that.", "error/403");
    }

    /** The visitor closed the page before it had all arrived. There is nobody left to answer. */
    @ExceptionHandler(AsyncRequestNotUsableException.class)
    public void gone() {
    }

    @ExceptionHandler(Exception.class)
    public Object unexpected(Exception e, HttpServletRequest request) {
        log.error("Unhandled failure on {} {}", request.getMethod(), request.getRequestURI(), e);
        return respond(request, HttpStatus.INTERNAL_SERVER_ERROR,
                "Something went wrong at our end. The problem has been logged.", "error/500");
    }

    private Object respond(HttpServletRequest request, HttpStatus status,
                           String message, String view) {
        if (isApi(request)) {
            return ResponseEntity.status(status).body(Map.of(
                    "status", status.value(),
                    "message", message,
                    "path", request.getRequestURI(),
                    "timestamp", Instant.now().toString()));
        }
        ModelAndView mav = new ModelAndView(view);
        mav.setStatus(status);
        mav.addObject("message", message);
        return mav;
    }

    private boolean isApi(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String accept = String.valueOf(request.getHeader("Accept"));
        return uri.startsWith("/api/")
                || accept.contains("application/json")
                || "XMLHttpRequest".equals(request.getHeader("X-Requested-With"));
    }
}

package dev.slotspace.web.controller;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * Renders the error views that Spring Security forwards to. Without these the
 * forward has no handler, and an access denial turns into a 500.
 */
@Controller
public class ErrorPageController {

    // Any method: Security forwards here preserving the original one, so a
    // denied POST must not turn into a 405 and then a 500.
    @RequestMapping("/error/403")
    public String forbidden(HttpServletResponse response) {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        return "error/403";
    }

    @RequestMapping("/error/404")
    public String notFound(HttpServletResponse response) {
        response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        return "error/404";
    }
}

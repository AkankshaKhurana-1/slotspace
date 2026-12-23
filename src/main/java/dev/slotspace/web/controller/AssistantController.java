package dev.slotspace.web.controller;

import dev.slotspace.security.AppUser;
import dev.slotspace.security.CurrentUser;
import dev.slotspace.service.assistant.AssistantService;
import dev.slotspace.service.assistant.Conversation;
import dev.slotspace.support.ValidationException;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.WebUtils;

/**
 * The storage assistant's page. A plain form that works without JavaScript;
 * with it, only the new answer is fetched.
 */
@Controller
@RequestMapping("/assistant")
public class AssistantController {

    private static final String KEY = "assistant.conversation";

    private final AssistantService assistant;

    public AssistantController(AssistantService assistant) {
        this.assistant = assistant;
    }

    @GetMapping
    public String page(@RequestParam(required = false) String about, HttpSession session, Model model) {
        synchronized (WebUtils.getSessionMutex(session)) {
            if (about != null) {
                assistant.listed(about).ifPresent(w -> session.setAttribute(KEY, current(session).about(w)));
            }
            Conversation c = current(session);
            model.addAttribute("turns", c.turns());
            model.addAttribute("subject", about == null || c.focus().size() != 1 ? null : c.focus().get(0));
        }
        model.addAttribute("live", assistant.isModelConnected());
        model.addAttribute("starters", AssistantService.starters());
        model.addAttribute("longest", AssistantService.LONGEST_QUESTION);
        return "customer/assistant";
    }

    @PostMapping
    public String ask(@RequestParam(defaultValue = "") String q,
                      @RequestHeader(value = "X-Requested-With", required = false) String via,
                      HttpSession session, HttpServletResponse response, Model model, RedirectAttributes redirect) {
        boolean fetched = "fetch".equals(via);
        AppUser me = CurrentUser.get().orElseThrow(() -> new ValidationException("Sign in to use the assistant."));
        String problem = q.isBlank() ? "Type a question first."
                : q.length() > AssistantService.LONGEST_QUESTION
                ? "Please keep a question under " + AssistantService.LONGEST_QUESTION + " characters."
                : assistant.mayAsk(me.getId()) ? null
                : "That is a lot of questions at once. Wait a minute, then ask again.";
        if (problem != null) {
            if (fetched) {
                response.setStatus(422);
                model.addAttribute("problem", problem);
                return "customer/assistant :: problem";
            }
            redirect.addFlashAttribute("flashError", problem);
            return "redirect:/assistant";
        }
        Conversation c;
        // One at a time per person, so a second question sees the first one's answer.
        synchronized (WebUtils.getSessionMutex(session)) {
            c = assistant.ask(current(session), q, me.getId(), me.getRole());
            session.setAttribute(KEY, c);
        }
        if (fetched) {
            model.addAttribute("t", c.turns().get(c.turns().size() - 1));
            return "customer/assistant :: turn";
        }
        return "redirect:/assistant#latest";
    }

    @PostMapping("/clear")
    public String clear(HttpSession session) {
        session.removeAttribute(KEY);
        return "redirect:/assistant";
    }

    private static Conversation current(HttpSession session) {
        return session.getAttribute(KEY) instanceof Conversation c ? c : Conversation.fresh();
    }
}

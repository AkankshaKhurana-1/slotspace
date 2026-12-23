package dev.slotspace.web.controller;

import dev.slotspace.security.AppUser;
import dev.slotspace.security.CurrentUser;
import dev.slotspace.service.feedback.ReviewService;
import dev.slotspace.support.AccessDeniedDomainException;
import dev.slotspace.support.ValidationException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Writing, answering, reporting and moderating reviews. */
@Controller
public class ReviewController {

    private final ReviewService reviews;

    public ReviewController(ReviewService reviews) {
        this.reviews = reviews;
    }

    @GetMapping("/bookings/{reference}/review")
    public String form(@PathVariable String reference, Model model, RedirectAttributes redirect) {
        try {
            model.addAttribute("s", reviews.subject(reference, me()));
            return "booking/review";
        } catch (ValidationException e) {
            redirect.addFlashAttribute("flashInfo", e.getMessage());
            return "redirect:/bookings/" + reference;
        }
    }

    @PostMapping("/bookings/{reference}/review")
    public String write(@PathVariable String reference, @RequestParam(defaultValue = "0") int rating,
                        @RequestParam(defaultValue = "") String title, @RequestParam(defaultValue = "") String body,
                        RedirectAttributes redirect) {
        try {
            reviews.write(reference, me(), rating, title, body);
            redirect.addFlashAttribute("flashOk", "Thank you. Your review is on the warehouse's page.");
            return "redirect:/bookings/" + reference;
        } catch (ValidationException e) {
            redirect.addFlashAttribute("flashError", e.getMessage());
            redirect.addFlashAttribute("rating", rating);
            redirect.addFlashAttribute("title", title);
            redirect.addFlashAttribute("body", body);
            return "redirect:/bookings/" + reference + "/review";
        }
    }

    @PostMapping("/bookings/{reference}/review/answer")
    public String answer(@PathVariable String reference, @RequestParam(defaultValue = "") String answer,
                         RedirectAttributes redirect) {
        return attempt(redirect, "Your answer is published under the review.", "/bookings/" + reference,
                () -> reviews.answer(reference, me(), answer));
    }

    @PostMapping("/bookings/{reference}/review/report")
    public String report(@PathVariable String reference, @RequestParam(defaultValue = "") String reason,
                         RedirectAttributes redirect) {
        return attempt(redirect, "Reported. The review stays up until an administrator has looked at it.",
                "/bookings/" + reference, () -> reviews.report(reference, me(), reason));
    }

    @GetMapping("/admin/reviews")
    public String moderation(@RequestParam(defaultValue = "false") boolean hidden, Model model) {
        model.addAttribute("reviews", reviews.forModeration(hidden));
        model.addAttribute("hidden", hidden);
        return "admin/reviews";
    }

    @PostMapping("/admin/reviews/{reviewId}")
    public String moderate(@PathVariable Long reviewId, @RequestParam boolean keep,
                           @RequestParam(defaultValue = "") String note, RedirectAttributes redirect) {
        return attempt(redirect, keep ? "The review stays up." : "The review was taken down.", "/admin/reviews",
                () -> reviews.moderate(reviewId, keep, note, me()));
    }

    private static String attempt(RedirectAttributes redirect, String done, String next, Runnable action) {
        try {
            action.run();
            redirect.addFlashAttribute("flashOk", done);
        } catch (ValidationException e) {
            redirect.addFlashAttribute("flashError", e.getMessage());
        }
        return "redirect:" + next;
    }

    private static Long me() {
        return CurrentUser.get().map(AppUser::getId).orElseThrow(
                () -> new AccessDeniedDomainException("Please sign in."));
    }
}

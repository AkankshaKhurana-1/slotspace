package dev.slotspace.web.controller;

import dev.slotspace.domain.enums.WarehouseStatus;
import dev.slotspace.security.AppUser;
import dev.slotspace.security.CurrentUser;
import dev.slotspace.service.review.ListingReviewService;
import dev.slotspace.service.review.ReviewDecision;
import dev.slotspace.support.AccessDeniedDomainException;
import dev.slotspace.support.ValidationException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** The verification queue and the page a listing is decided on. */
@Controller
@RequestMapping("/admin")
public class AdminReviewController {

    private final ListingReviewService reviews;

    public AdminReviewController(ListingReviewService reviews) {
        this.reviews = reviews;
    }

    /** The queue is the only administrator screen so far, so it is also the front door. */
    @GetMapping
    public String home() {
        return "redirect:/admin/verification";
    }

    @GetMapping("/verification")
    public String queue(@RequestParam(defaultValue = "PENDING_VERIFICATION") WarehouseStatus status,
                        @RequestParam(defaultValue = "0") int page, Model model) {
        model.addAttribute("q", reviews.queue(status, page));
        model.addAttribute("status", status.name());
        return "admin/verification";
    }

    @GetMapping("/verification/{warehouseId}")
    public String review(@PathVariable Long warehouseId, Model model) {
        model.addAttribute("r", reviews.review(warehouseId));
        return "admin/review";
    }

    @PostMapping("/verification/{warehouseId}/decision")
    public String decide(@PathVariable Long warehouseId,
                         @RequestParam ReviewDecision decision,
                         @RequestParam(defaultValue = "") String note,
                         @RequestParam(defaultValue = "false") boolean confirmLocation,
                         @RequestParam String fingerprint,
                         RedirectAttributes redirect) {
        AppUser me = CurrentUser.get().orElseThrow(
                () -> new AccessDeniedDomainException("Sign in as an administrator."));
        try {
            reviews.decide(warehouseId, decision, note, confirmLocation, fingerprint, me.getId());
        } catch (ValidationException e) {
            // Back to the same page with the note intact: nobody retypes a paragraph.
            redirect.addFlashAttribute("flashError", e.getMessage());
            redirect.addFlashAttribute("draftNote", note);
            return "redirect:/admin/verification/" + warehouseId;
        }
        redirect.addFlashAttribute("flashOk", decision.label() + ": done. The owner has been notified in the app.");
        return "redirect:/admin/verification/" + warehouseId;
    }
}

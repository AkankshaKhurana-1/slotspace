package dev.slotspace.web.controller;

import dev.slotspace.domain.enums.DocumentReviewStatus;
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
                        @RequestParam(defaultValue = "false") boolean newPhotos,
                        @RequestParam(defaultValue = "0") int page, Model model) {
        model.addAttribute("q", reviews.queue(status, newPhotos, page));
        model.addAttribute("newPhotos", newPhotos);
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
        try {
            reviews.decide(warehouseId, decision, note, confirmLocation, fingerprint, me());
        } catch (ValidationException e) {
            // Back to the same page with the note intact: nobody retypes a paragraph.
            redirect.addFlashAttribute("flashError", e.getMessage());
            redirect.addFlashAttribute("draftNote", note);
            return "redirect:/admin/verification/" + warehouseId;
        }
        redirect.addFlashAttribute("flashOk", decision.label() + ": done. The owner has been notified in the app.");
        return "redirect:/admin/verification/" + warehouseId;
    }

    @PostMapping("/verification/{warehouseId}/photos/{photoId}/publish")
    public String publishPhoto(@PathVariable Long warehouseId, @PathVariable Long photoId,
                               RedirectAttributes redirect) {
        return attempt(warehouseId, redirect, "Photo published.",
                () -> reviews.publishPhoto(warehouseId, photoId, me()));
    }

    @PostMapping("/verification/{warehouseId}/photos/{photoId}/remove")
    public String removePhoto(@PathVariable Long warehouseId, @PathVariable Long photoId,
                              @RequestParam(defaultValue = "") String reason, RedirectAttributes redirect) {
        return attempt(warehouseId, redirect, "Photo removed. The owner has been told why.",
                () -> reviews.removePhoto(warehouseId, photoId, reason, me()));
    }

    @PostMapping("/verification/{warehouseId}/documents/{documentId}")
    public String markDocument(@PathVariable Long warehouseId, @PathVariable Long documentId,
                               @RequestParam DocumentReviewStatus status,
                               @RequestParam(defaultValue = "") String note, RedirectAttributes redirect) {
        return attempt(warehouseId, redirect, "Document marked.",
                () -> reviews.markDocument(warehouseId, documentId, status, note, me()));
    }

    private String attempt(Long warehouseId, RedirectAttributes redirect, String done, Runnable action) {
        try {
            action.run();
            redirect.addFlashAttribute("flashOk", done);
        } catch (ValidationException e) {
            redirect.addFlashAttribute("flashError", e.getMessage());
        }
        return "redirect:/admin/verification/" + warehouseId;
    }

    private static Long me() {
        return CurrentUser.get().map(AppUser::getId).orElseThrow(
                () -> new AccessDeniedDomainException("Sign in as an administrator."));
    }
}

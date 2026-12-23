package dev.slotspace.web.controller;

import dev.slotspace.domain.enums.DisputeStatus;
import dev.slotspace.domain.enums.DisputeType;
import dev.slotspace.security.AppUser;
import dev.slotspace.security.CurrentUser;
import dev.slotspace.service.feedback.DisputeService;
import dev.slotspace.service.media.WarehouseFileService;
import dev.slotspace.support.AccessDeniedDomainException;
import dev.slotspace.support.ValidationException;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.math.BigDecimal;

/** Raising, arguing and deciding a dispute. Both sides and administrators share one page. */
@Controller
public class DisputeController {

    private final DisputeService disputes;

    public DisputeController(DisputeService disputes) {
        this.disputes = disputes;
    }

    @GetMapping("/disputes")
    public String mine(Model model) {
        model.addAttribute("rows", disputes.involving(me().getId()));
        return "dispute/list";
    }

    @GetMapping("/bookings/{reference}/dispute")
    public String form(@PathVariable String reference, Model model, RedirectAttributes redirect) {
        try {
            model.addAttribute("s", disputes.subject(reference, me().getId()));
            model.addAttribute("types", DisputeType.values());
            return "dispute/new";
        } catch (ValidationException e) {
            redirect.addFlashAttribute("flashInfo", e.getMessage());
            return "redirect:/bookings/" + reference;
        }
    }

    @PostMapping("/bookings/{reference}/dispute")
    public String open(@PathVariable String reference, @RequestParam DisputeType type,
                       @RequestParam(defaultValue = "") String description,
                       @RequestParam(required = false) MultipartFile file,
                       RedirectAttributes redirect) throws IOException {
        try {
            Long id = disputes.open(reference, me().getId(), type, description, upload(file));
            redirect.addFlashAttribute("flashOk", "Reported. The other side and SlotSpace have been told.");
            return "redirect:/disputes/" + id;
        } catch (ValidationException e) {
            redirect.addFlashAttribute("flashError", e.getMessage());
            redirect.addFlashAttribute("type", type.name());
            redirect.addFlashAttribute("description", description);
            return "redirect:/bookings/" + reference + "/dispute";
        }
    }

    @GetMapping("/disputes/{disputeId}")
    public String page(@PathVariable Long disputeId, Model model) {
        model.addAttribute("d", disputes.view(disputeId, me()));
        return "dispute/view";
    }

    @GetMapping("/disputes/{disputeId}/files/{messageId}")
    public ResponseEntity<InputStreamResource> file(@PathVariable Long disputeId, @PathVariable Long messageId) {
        return FileController.attachment(disputes.file(disputeId, messageId, me()));
    }

    @PostMapping("/disputes/{disputeId}/messages")
    public String reply(@PathVariable Long disputeId, @RequestParam(defaultValue = "") String body,
                        @RequestParam(defaultValue = "false") boolean internal,
                        @RequestParam(required = false) MultipartFile file,
                        RedirectAttributes redirect) throws IOException {
        WarehouseFileService.Upload upload = upload(file);
        return attempt(redirect, internal ? "Note saved. Only administrators see it." : "Sent.", disputeId, body,
                () -> disputes.reply(disputeId, me(), body, internal, upload));
    }

    @PostMapping("/disputes/{disputeId}/withdraw")
    public String withdraw(@PathVariable Long disputeId, RedirectAttributes redirect) {
        return attempt(redirect, "Withdrawn.", disputeId, null, () -> disputes.withdraw(disputeId, me()));
    }

    // ---- administrators ---------------------------------------------------------

    @GetMapping("/admin/disputes")
    public String queue(@RequestParam(defaultValue = "OPEN") DisputeStatus status,
                        @RequestParam(defaultValue = "0") int page, Model model) {
        model.addAttribute("q", disputes.queue(status, page));
        model.addAttribute("status", status.name());
        return "admin/disputes";
    }

    @PostMapping("/admin/disputes/{disputeId}/take")
    public String take(@PathVariable Long disputeId, RedirectAttributes redirect) {
        return attempt(redirect, "Both sides know you are looking into it.", disputeId, null,
                () -> disputes.take(disputeId, me()));
    }

    @PostMapping("/admin/disputes/{disputeId}/decide")
    public String decide(@PathVariable Long disputeId, @RequestParam boolean uphold,
                         @RequestParam(defaultValue = "") String resolution,
                         @RequestParam(required = false) BigDecimal refund, RedirectAttributes redirect) {
        redirect.addFlashAttribute("draftResolution", resolution);
        return attempt(redirect, "Decided. Both sides have been told.", disputeId, null,
                () -> disputes.decide(disputeId, uphold, resolution, refund, me()));
    }

    // ---- shared ------------------------------------------------------------------

    private static String attempt(RedirectAttributes redirect, String done, Long disputeId, String draft,
                                  Runnable action) {
        try {
            action.run();
            redirect.addFlashAttribute("flashOk", done);
        } catch (ValidationException e) {
            redirect.addFlashAttribute("flashError", e.getMessage());
            redirect.addFlashAttribute("draft", draft);
        }
        return "redirect:/disputes/" + disputeId;
    }

    private static WarehouseFileService.Upload upload(MultipartFile file) throws IOException {
        return file == null || file.isEmpty() ? null
                : new WarehouseFileService.Upload(file.getOriginalFilename(), file.getBytes());
    }

    private static AppUser me() {
        return CurrentUser.get().orElseThrow(() -> new AccessDeniedDomainException("Please sign in."));
    }
}

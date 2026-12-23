package dev.slotspace.web.controller;

import dev.slotspace.domain.enums.DocumentType;
import dev.slotspace.security.AppUser;
import dev.slotspace.security.CurrentUser;
import dev.slotspace.service.media.WarehouseFileService;
import dev.slotspace.support.AccessDeniedDomainException;
import dev.slotspace.support.ValidationException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** An owner's photographs and verification documents for one warehouse. */
@Controller
@RequestMapping("/owner/warehouses/{warehouseId}/files")
public class OwnerFilesController {

    private final WarehouseFileService files;

    public OwnerFilesController(WarehouseFileService files) {
        this.files = files;
    }

    @GetMapping
    public String page(@PathVariable Long warehouseId, Model model) {
        model.addAttribute("f", files.files(warehouseId, me()));
        model.addAttribute("documentTypes", DocumentType.values());
        model.addAttribute("maxPhotos", WarehouseFileService.MAX_PHOTOS);
        return "owner/files";
    }

    @PostMapping("/photos")
    public String addPhotos(@PathVariable Long warehouseId, @RequestParam List<MultipartFile> photos,
                            @RequestParam(required = false) String caption,
                            RedirectAttributes redirect) throws IOException {
        List<WarehouseFileService.Upload> uploads = new ArrayList<>();
        for (MultipartFile p : photos) {
            if (!p.isEmpty()) {
                uploads.add(new WarehouseFileService.Upload(p.getOriginalFilename(), p.getBytes()));
            }
        }
        if (uploads.isEmpty()) {
            redirect.addFlashAttribute("flashError", "Choose at least one photo first.");
            return back(warehouseId);
        }
        WarehouseFileService.Outcome done = files.addPhotos(warehouseId, me(), uploads, caption);
        if (done.added() > 0) {
            redirect.addFlashAttribute("flashOk",
                    done.added() == 1 ? "1 photo added." : done.added() + " photos added.");
        }
        if (!done.problems().isEmpty()) {
            redirect.addFlashAttribute("flashError", String.join(" ", done.problems()));
        }
        return back(warehouseId);
    }

    @PostMapping("/photos/{photoId}/main")
    public String makeMain(@PathVariable Long warehouseId, @PathVariable Long photoId) {
        files.makeMain(warehouseId, photoId, me());
        return back(warehouseId);
    }

    @PostMapping("/photos/{photoId}/remove")
    public String removePhoto(@PathVariable Long warehouseId, @PathVariable Long photoId,
                              RedirectAttributes redirect) {
        files.removePhoto(warehouseId, photoId, me());
        redirect.addFlashAttribute("flashOk", "Photo removed.");
        return back(warehouseId);
    }

    @PostMapping("/documents")
    public String addDocument(@PathVariable Long warehouseId, @RequestParam DocumentType type,
                              @RequestParam MultipartFile document,
                              RedirectAttributes redirect) throws IOException {
        if (document.isEmpty()) {
            redirect.addFlashAttribute("flashError", "Choose a document first.");
            return back(warehouseId);
        }
        try {
            files.addDocument(warehouseId, me(), type, new WarehouseFileService.Upload(
                    document.getOriginalFilename(), document.getBytes()));
            redirect.addFlashAttribute("flashOk", "Document added.");
        } catch (ValidationException e) {
            redirect.addFlashAttribute("flashError", e.getMessage());
        }
        return back(warehouseId);
    }

    @PostMapping("/documents/{documentId}/remove")
    public String removeDocument(@PathVariable Long warehouseId, @PathVariable Long documentId,
                                 RedirectAttributes redirect) {
        try {
            files.removeDocument(warehouseId, documentId, me());
            redirect.addFlashAttribute("flashOk", "Document removed.");
        } catch (ValidationException e) {
            redirect.addFlashAttribute("flashError", e.getMessage());
        }
        return back(warehouseId);
    }

    private static String back(Long warehouseId) {
        return "redirect:/owner/warehouses/" + warehouseId + "/files";
    }

    private static Long me() {
        return CurrentUser.get().map(AppUser::getId).orElseThrow(
                () -> new AccessDeniedDomainException("Sign in to manage your warehouses."));
    }
}

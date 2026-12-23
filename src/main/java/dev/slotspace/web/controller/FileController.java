package dev.slotspace.web.controller;

import dev.slotspace.security.CurrentUser;
import dev.slotspace.service.media.WarehouseFileService;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

/** The only way an uploaded file leaves the platform. */
@Controller
public class FileController {

    private final WarehouseFileService files;

    public FileController(WarehouseFileService files) {
        this.files = files;
    }

    @GetMapping("/media/photos/{file:[0-9a-f-]{36}(?:-s)?\\.jpg}")
    public ResponseEntity<InputStreamResource> photo(@PathVariable String file) {
        WarehouseFileService.Download d = files.photo("photos/" + file, CurrentUser.get().orElse(null));
        // A key's bytes never change, so a public photo can be kept for good.
        CacheControl cache = d.cacheable()
                ? CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable()
                : CacheControl.noStore();
        return ResponseEntity.ok().cacheControl(cache).contentType(MediaType.IMAGE_JPEG)
                .body(new InputStreamResource(d.content()));
    }

    /** Always a download: an owner's file is never rendered inside this site. */
    @GetMapping("/documents/{documentId}")
    public ResponseEntity<InputStreamResource> document(@PathVariable Long documentId) {
        return attachment(files.document(documentId, CurrentUser.get().orElse(null)));
    }

    static ResponseEntity<InputStreamResource> attachment(WarehouseFileService.Download d) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(d.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(d.name(), StandardCharsets.UTF_8).build().toString())
                .body(new InputStreamResource(d.content()));
    }
}

package dev.slotspace.service.media;

import dev.slotspace.domain.Warehouse;
import dev.slotspace.domain.WarehouseDocument;
import dev.slotspace.domain.WarehouseMedia;
import dev.slotspace.domain.enums.DocumentReviewStatus;
import dev.slotspace.domain.enums.DocumentType;
import dev.slotspace.domain.enums.NotificationType;
import dev.slotspace.domain.enums.WarehouseStatus;
import dev.slotspace.repository.WarehouseDocumentRepository;
import dev.slotspace.repository.WarehouseMediaRepository;
import dev.slotspace.repository.WarehouseRepository;
import dev.slotspace.security.AppUser;
import dev.slotspace.service.AuditService;
import dev.slotspace.service.NotificationService;
import dev.slotspace.service.storage.FileStore;
import dev.slotspace.support.Hashes;
import dev.slotspace.support.NotFoundException;
import dev.slotspace.support.ValidationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * An owner's photographs and documents, and who may read each of them.
 *
 * <p>Bytes are written before the row that points at them and removed after it,
 * so a failure part-way leaves at worst an unreferenced file, never a listing
 * with a broken picture. No transaction is held open while a file travels.
 */
@Service
public class WarehouseFileService {

    private static final Logger log = LoggerFactory.getLogger(WarehouseFileService.class);

    public static final int MAX_BYTES = 10 * 1024 * 1024;
    public static final int MAX_PHOTOS = 12;
    public static final int MAX_DOCUMENTS = 10;

    /** One file as it arrived. */
    public record Upload(String name, byte[] content) {}

    /** What happened to a batch: a bad file does not lose the good ones. */
    public record Outcome(int added, List<String> problems) {}

    public record Photo(Long id, String url, String thumbUrl, String caption, boolean main,
                        boolean approved, Instant takenAt, boolean located) {}

    public record Document(Long id, String type, String name, long kilobytes, Instant addedAt,
                           String status, String tone, String note, boolean removable) {}

    public record Files(Long warehouseId, String name, boolean live,
                        List<Photo> photos, List<Document> documents) {}

    public record Download(String name, String contentType, boolean cacheable, InputStream content) {}

    private final WarehouseRepository warehouses;
    private final WarehouseMediaRepository media;
    private final WarehouseDocumentRepository documents;
    private final PhotoProcessor processor;
    private final FileStore store;
    private final AuditService audit;
    private final NotificationService notifications;
    private final TransactionTemplate tx;

    public WarehouseFileService(WarehouseRepository warehouses, WarehouseMediaRepository media,
                                WarehouseDocumentRepository documents, PhotoProcessor processor,
                                FileStore store, AuditService audit, NotificationService notifications,
                                PlatformTransactionManager transactions) {
        this.warehouses = warehouses;
        this.media = media;
        this.documents = documents;
        this.processor = processor;
        this.store = store;
        this.audit = audit;
        this.notifications = notifications;
        this.tx = new TransactionTemplate(transactions);
    }

    // ---- the owner's page -------------------------------------------------

    @Transactional(readOnly = true)
    public Files files(Long warehouseId, Long ownerId) {
        Warehouse w = warehouses.findById(warehouseId)
                .filter(x -> x.getOwner().getId().equals(ownerId))
                .orElseThrow(() -> new NotFoundException("Warehouse", warehouseId));
        return new Files(w.getId(), w.getName(), w.getStatus() == WarehouseStatus.VERIFIED,
                media.findAllFor(warehouseId).stream().map(m -> new Photo(m.getId(), m.getPublicUrl(),
                        m.getThumbUrl(), m.getCaption(), m.isPrimaryImage(), m.isApproved(),
                        m.getCapturedAt(), m.getCapturedLat() != null)).toList(),
                documents.findByWarehouseIdOrderByIdAsc(warehouseId).stream()
                        .map(WarehouseFileService::forOwner).toList());
    }

    // ---- photographs -------------------------------------------------------

    public Outcome addPhotos(Long warehouseId, Long ownerId, List<Upload> uploads, String caption) {
        files(warehouseId, ownerId);   // refuse before doing any work for a stranger
        int added = 0;
        List<String> problems = new ArrayList<>();
        for (Upload u : uploads) {
            try {
                addPhoto(warehouseId, ownerId, u, blank(caption));
                added++;
            } catch (ValidationException e) {
                problems.add(clean(u.name()) + " " + e.getMessage() + ".");
            }
        }
        if (added > 0) {
            int count = added;
            tx.executeWithoutResult(s -> warehouses.findById(warehouseId)
                    .filter(w -> w.getStatus() == WarehouseStatus.VERIFIED)
                    .ifPresent(w -> notifications.notifyAdmins(NotificationType.WAREHOUSE_SUBMITTED,
                            "New photos on a live listing",
                            w.getName() + " has " + count + (count == 1 ? " new photo" : " new photos")
                                    + " waiting to be shown.", "/admin/verification/" + warehouseId)));
        }
        return new Outcome(added, problems);
    }

    private void addPhoto(Long warehouseId, Long ownerId, Upload upload, String caption) {
        checkSize(upload);
        PhotoProcessor.Photo photo = processor.process(upload.content());
        String id = UUID.randomUUID().toString();
        String large = "photos/" + id + ".jpg";
        String small = "photos/" + id + "-s.jpg";

        storing(List.of(large, small), () -> {
            store.put(large, photo.large(), "image/jpeg");
            store.put(small, photo.small(), "image/jpeg");
            return tx.execute(s -> {
                Warehouse w = lockOwned(warehouseId, ownerId);
                List<WarehouseMedia> existing = media.findAllFor(warehouseId);
                if (existing.size() >= MAX_PHOTOS) {
                    throw new ValidationException("was not added: a listing holds " + MAX_PHOTOS + " photos");
                }
                String hash = Hashes.sha256(upload.content());
                if (existing.stream().anyMatch(m -> hash.equals(m.getContentHash()))) {
                    throw new ValidationException("is already on this listing");
                }
                WarehouseMedia m = new WarehouseMedia();
                m.setWarehouse(w);
                m.setStorageKey(large);
                m.setPublicUrl("/media/" + large);
                m.setCaption(caption);
                m.setContentHash(hash);
                m.setPrimaryImage(existing.isEmpty());
                m.setSortOrder(existing.stream().mapToInt(WarehouseMedia::getSortOrder).max().orElse(0) + 1);
                if (photo.location() != null) {
                    m.setCapturedLat(BigDecimal.valueOf(photo.location().getLatitude()));
                    m.setCapturedLng(BigDecimal.valueOf(photo.location().getLongitude()));
                }
                m.setCapturedAt(photo.takenAt());
                return media.save(m);
            });
        });
    }

    @Transactional
    public void makeMain(Long warehouseId, Long photoId, Long ownerId) {
        lockOwned(warehouseId, ownerId);
        List<WarehouseMedia> all = media.findAllFor(warehouseId);
        if (all.stream().noneMatch(m -> m.getId().equals(photoId))) {
            throw new NotFoundException("Photo", photoId);
        }
        all.forEach(m -> m.setPrimaryImage(m.getId().equals(photoId)));
    }

    public void removePhoto(Long warehouseId, Long photoId, Long ownerId) {
        String key = tx.execute(s -> {
            lockOwned(warehouseId, ownerId);
            return detachPhoto(warehouseId, photoId);
        });
        discardPhoto(key);
    }

    /** Removes the row, inside the caller's transaction, and returns the key to discard after it. */
    public String detachPhoto(Long warehouseId, Long photoId) {
        List<WarehouseMedia> all = new ArrayList<>(media.findAllFor(warehouseId));
        WarehouseMedia gone = all.stream().filter(m -> m.getId().equals(photoId)).findFirst()
                .orElseThrow(() -> new NotFoundException("Photo", photoId));
        all.remove(gone);
        media.delete(gone);
        if (gone.isPrimaryImage() && !all.isEmpty()) {
            all.get(0).setPrimaryImage(true);
        }
        return gone.getStorageKey();
    }

    public void discardPhoto(String key) {
        discard(key);
        discard(key.replaceFirst("\\.jpg$", "-s.jpg"));
    }

    /** After a whole listing has been deleted. */
    public void discardAll(List<String> photos, List<String> documents) {
        photos.forEach(this::discardPhoto);
        documents.forEach(this::discard);
    }

    // ---- documents ----------------------------------------------------------

    public void addDocument(Long warehouseId, Long ownerId, DocumentType type, Upload upload) {
        files(warehouseId, ownerId);
        String name = clean(upload.name());
        try {
            checkSize(upload);
            FileKind kind = FileKind.of(upload.content()).orElseThrow(
                    () -> new ValidationException("is not a PDF, JPEG or PNG file"));
            String key = "documents/" + UUID.randomUUID() + "." + kind.extension();
            storing(List.of(key), () -> {
                // Kept exactly as sent: altering evidence would spoil it.
                store.put(key, upload.content(), kind.contentType());
                return tx.execute(s -> {
                    Warehouse w = lockOwned(warehouseId, ownerId);
                    List<WarehouseDocument> existing = documents.findByWarehouseIdOrderByIdAsc(warehouseId);
                    if (existing.size() >= MAX_DOCUMENTS) {
                        throw new ValidationException("was not added: a listing holds "
                                + MAX_DOCUMENTS + " documents");
                    }
                    String hash = Hashes.sha256(upload.content());
                    if (existing.stream().anyMatch(d -> hash.equals(d.getContentHash()))) {
                        throw new ValidationException("is already on this listing");
                    }
                    WarehouseDocument d = new WarehouseDocument();
                    d.setWarehouse(w);
                    d.setDocumentType(type);
                    d.setStorageKey(key);
                    d.setOriginalName(name);
                    d.setContentType(kind.contentType());
                    d.setSizeBytes((long) upload.content().length);
                    d.setContentHash(hash);
                    return documents.save(d);
                });
            });
        } catch (ValidationException e) {
            throw new ValidationException(name + " " + e.getMessage() + ".");
        }
    }

    public void removeDocument(Long warehouseId, Long documentId, Long ownerId) {
        String key = tx.execute(s -> {
            lockOwned(warehouseId, ownerId);
            WarehouseDocument d = documents.findById(documentId)
                    .filter(x -> x.getWarehouse().getId().equals(warehouseId))
                    .orElseThrow(() -> new NotFoundException("Document", documentId));
            if (!removable(d)) {
                throw new ValidationException("An administrator is relying on this document, "
                        + "so it cannot be removed. Contact us if it was sent by mistake.");
            }
            documents.delete(d);
            return d.getStorageKey();
        });
        audit.record(ownerId, "DOCUMENT_REMOVED", "Warehouse", warehouseId);
        discard(key);
    }

    // ---- reading ---------------------------------------------------------------

    /** A photo customers may see is open to all; any other only to its owner and administrators. */
    @Transactional(readOnly = true)
    public Download photo(String key, AppUser viewer) {
        WarehouseMedia m = media.findByStorageKey(key.replaceFirst("-s\\.jpg$", ".jpg"))
                .filter(x -> x.isApproved() || mayInspect(x.getWarehouse(), viewer))
                .orElseThrow(() -> new NotFoundException("Photo", key));
        return new Download(null, "image/jpeg", m.isApproved(), open(key));
    }

    /** Never public. Anyone else is told it does not exist. */
    @Transactional(readOnly = true)
    public Download document(Long documentId, AppUser viewer) {
        WarehouseDocument d = documents.findById(documentId)
                .filter(x -> mayInspect(x.getWarehouse(), viewer))
                .orElseThrow(() -> new NotFoundException("Document", documentId));
        if (viewer.isAdmin()) {
            // The long form writes in its own transaction; this one is read-only.
            audit.record(viewer.getId(), "DOCUMENT_OPENED", "WarehouseDocument", documentId, null, null);
        }
        return new Download(d.getOriginalName(), d.getContentType(), false, open(d.getStorageKey()));
    }

    private static boolean mayInspect(Warehouse w, AppUser viewer) {
        return viewer != null && (viewer.isAdmin() || w.getOwner().getId().equals(viewer.getId()));
    }

    private InputStream open(String key) {
        try {
            return store.open(key);
        } catch (FileNotFoundException e) {
            log.error("A listing refers to {} but nothing is stored there", key);
            throw new NotFoundException("File", key);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ---- shared ------------------------------------------------------------------

    private Warehouse lockOwned(Long warehouseId, Long ownerId) {
        return warehouses.lockById(warehouseId)
                .filter(w -> w.getOwner().getId().equals(ownerId))
                .orElseThrow(() -> new NotFoundException("Warehouse", warehouseId));
    }

    private void storing(List<String> keys, Supplier<?> work) {
        try {
            work.get();
        } catch (RuntimeException e) {
            keys.forEach(this::discard);
            throw e;
        }
    }

    /** The row is already gone, so a file that will not delete is only wasted space. */
    private void discard(String key) {
        try {
            store.delete(key);
        } catch (RuntimeException e) {
            log.warn("Could not delete unreferenced file {}", key, e);
        }
    }

    private static void checkSize(Upload u) {
        if (u.content().length > MAX_BYTES) {
            throw new ValidationException("is larger than 10 MB");
        }
    }

    private static boolean removable(WarehouseDocument d) {
        return d.getReviewStatus() == DocumentReviewStatus.PENDING
                || d.getReviewStatus() == DocumentReviewStatus.REJECTED;
    }

    private static Document forOwner(WarehouseDocument d) {
        // A flag is the administrators' own suspicion. The owner sees no verdict yet.
        String status = switch (d.getReviewStatus()) {
            case PENDING, FLAGGED -> "Waiting for review";
            case ACCEPTED -> "Accepted";
            case REJECTED -> "Not accepted";
        };
        String tone = switch (d.getReviewStatus()) {
            case PENDING, FLAGGED -> "pending";
            case ACCEPTED -> "ok";
            case REJECTED -> "off";
        };
        String note = d.getReviewStatus() == DocumentReviewStatus.REJECTED ? d.getReviewNotes() : null;
        return new Document(d.getId(), d.getDocumentType().label(), d.getOriginalName(),
                Math.max(1, d.getSizeBytes() / 1024), d.getCreatedAt(), status, tone, note, removable(d));
    }

    /** A name to show, not a path to use. */
    public static String clean(String name) {
        String n = name == null ? "" : name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1)
                .replaceAll("\\p{C}", "").trim();
        if (n.isEmpty()) {
            return "file";
        }
        return n.length() <= 120 ? n : n.substring(0, 60) + "…" + n.substring(n.length() - 50);
    }

    private static String blank(String v) {
        if (v == null || v.isBlank()) {
            return null;
        }
        String t = v.trim();
        return t.length() <= 200 ? t : t.substring(0, 200);
    }
}

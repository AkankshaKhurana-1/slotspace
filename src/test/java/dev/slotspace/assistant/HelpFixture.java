package dev.slotspace.assistant;

import dev.slotspace.config.SlotSpaceProperties;
import dev.slotspace.service.assistant.HelpLibrary;
import dev.slotspace.service.assistant.Plan.Listed;
import dev.slotspace.service.payment.PaymentMode;

import java.util.List;

final class HelpFixture {

    static final Listed FOCAL = new Listed(1L, "focal", "Focal Point Industrial Store", "Ludhiana", "Focal Point");
    static final Listed CHAKAN = new Listed(2L, "chakan", "Chakan Cold & Ambient Hub", "Pune", "Chakan MIDC");
    static final Listed PEELAMEDU = new Listed(3L, "peelamedu", "Peelamedu Engineering Store", "Coimbatore", "Peelamedu");
    static final List<Listed> ALL = List.of(CHAKAN, FOCAL, PEELAMEDU);

    static HelpLibrary library() {
        SlotSpaceProperties p = new SlotSpaceProperties();
        return new HelpLibrary(dev.slotspace.service.PlatformSettings.of(p), new PaymentMode(p));
    }

    private HelpFixture() {}
}

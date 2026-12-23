package dev.slotspace.domain.enums;

/** Evidence about a building. Personal identity documents are deliberately not collected. */
public enum DocumentType {
    OWNERSHIP_OR_LEASE("Ownership deed or lease"),
    PROPERTY_TAX_OR_UTILITY("Property tax receipt or utility bill"),
    GST_CERTIFICATE("GST registration certificate"),
    FIRE_SAFETY("Fire safety certificate"),
    HAZARDOUS_GOODS_LICENCE("Hazardous goods licence"),
    OTHER("Something else about the building");

    private final String label;

    DocumentType(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}

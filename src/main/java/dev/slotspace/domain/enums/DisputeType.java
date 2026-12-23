package dev.slotspace.domain.enums;

public enum DisputeType {
    NOT_AS_DESCRIBED("The space is not as described"),
    ACCESS_REFUSED("Access was refused or cut short"),
    DAMAGE_OR_LOSS("Goods or property were damaged or lost"),
    MONEY("A payment or refund is wrong"),
    GOODS_NOT_AS_DECLARED("The goods are not what was declared"),
    OVERSTAY("Extra space or time was taken"),
    OTHER("Something else");

    private final String label;

    DisputeType(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}

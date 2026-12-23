package dev.slotspace.domain.enums;

/**
 * Whether the stored coordinates are an unverified owner claim or were
 * confirmed by an administrator during verification. Never presented as
 * proof of property identity.
 */
public enum LocationPrecision { APPROXIMATE, VERIFIED }
